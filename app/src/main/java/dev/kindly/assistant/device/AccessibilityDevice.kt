package dev.kindly.assistant.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.media.AudioManager
import android.net.Uri
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.core.Command
import dev.kindly.assistant.core.Contact
import dev.kindly.assistant.core.Device
import dev.kindly.assistant.core.Direction
import dev.kindly.assistant.core.Names
import dev.kindly.assistant.core.Screen
import dev.kindly.assistant.core.UiElement
import dev.kindly.assistant.core.resolveApp
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * The [Device] port on a real phone: reads the screen and acts through Android's accessibility
 * service. It does what it is told; permission checks happen before it, in the safety gate.
 */
class AccessibilityDevice(
    private val service: AccessibilityService,
    private val policies: () -> List<AppPolicy>,
) : Device {

    // The live nodes behind the most recent Screen, in the same order as its elements.
    private var lastScreen: Screen? = null
    private var lastNodes: List<AccessibilityNodeInfo> = emptyList()

    /**
     * The app the user is actually in. Android's "active window" is whichever window was touched
     * last, which becomes Kindly's own prompt the moment Allow or Stop is tapped; so this looks at
     * application windows only and ignores overlays and the keyboard.
     */
    fun frontRoot(): AccessibilityNodeInfo? {
        val apps = runCatching { service.windows }.getOrDefault(emptyList())
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val window = apps.firstOrNull { it.isFocused } ?: apps.firstOrNull { it.isActive } ?: apps.maxByOrNull { it.layer }
        return window?.root ?: service.rootInActiveWindow
    }

    fun frontPackage(): String? = frontRoot()?.packageName?.toString()

    /**
     * Phones with "dual apps" ask which copy to open. That question lists the same app name
     * twice. When it is on screen, the entry named exactly [label] is tapped (the first one, which
     * is the original). Nothing is tapped unless the name really appears at least twice.
     */
    override suspend fun chooseCopy(label: String): Boolean {
        val root = frontRoot() ?: return false
        if (root.packageName?.toString() == service.packageName) return false
        val wanted = label.trim()
        val named = ArrayList<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 30 || named.size > 8) return
            val text = node.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty() && (text.equals(wanted, ignoreCase = true) || text.startsWith("$wanted ", ignoreCase = true) || text.startsWith("$wanted(", ignoreCase = true))) named += node
            for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        if (named.size < 2) return false
        val pick = named.firstOrNull { it.text.toString().trim().equals(wanted, ignoreCase = true) } ?: named.first()
        // The name itself is rarely the tappable part; its row is.
        var target: AccessibilityNodeInfo? = pick
        while (target != null && !target.isClickable) target = target.parent
        return (target ?: pick).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    override fun observe(): Screen {
        val root = frontRoot()
        val elements = ArrayList<UiElement>()
        val nodes = ArrayList<AccessibilityNodeInfo>()
        if (root != null) collect(root, 0, elements, nodes)
        return Screen(root?.packageName?.toString().orEmpty(), elements).also {
            lastScreen = it
            lastNodes = nodes
        }
    }

    private fun collect(node: AccessibilityNodeInfo, depth: Int, out: MutableList<UiElement>, nodes: MutableList<AccessibilityNodeInfo>) {
        if (out.size >= MAX_ELEMENTS || depth > MAX_DEPTH) return
        if (node.isVisibleToUser) {
            // A password field's contents are never read, whatever the app exposes.
            val text = if (node.isPassword) "" else node.text?.toString().orEmpty()
            val description = node.contentDescription?.toString().orEmpty()
            val shown = listOf(text, description).filter { it.isNotBlank() }.distinct().joinToString(" / ").clip()
            val interactive = node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable || node.isCheckable
            if (interactive || shown.isNotBlank()) {
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                val width = service.resources.displayMetrics.widthPixels.coerceAtLeast(1)
                val height = service.resources.displayMetrics.heightPixels.coerceAtLeast(1)
                out += UiElement(
                    index = out.size,
                    role = node.className?.toString()?.substringAfterLast('.').orEmpty().ifBlank { "View" },
                    text = shown,
                    hint = node.hintText?.toString().orEmpty().clip(),
                    id = node.viewIdResourceName?.substringAfterLast('/').orEmpty(),
                    clickable = node.isClickable,
                    longClickable = node.isLongClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    checkable = node.isCheckable,
                    checked = node.isChecked,
                    password = node.isPassword,
                    focused = node.isFocused,
                    left = bounds.left * 1000 / width,
                    top = bounds.top * 1000 / height,
                    right = bounds.right * 1000 / width,
                    bottom = bounds.bottom * 1000 / height,
                )
                nodes += node
            }
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collect(it, depth + 1, out, nodes) }
        }
    }

    /** Looks a name up in the phone's own contacts. Nothing here leaves the phone. */
    override fun contacts(name: String): List<Contact> {
        if (service.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val found = LinkedHashMap<String, Contact>()
        runCatching {
            service.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%${name.trim()}%"),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            )?.use { rows ->
                while (rows.moveToNext() && found.size < 6) {
                    val display = rows.getString(0) ?: continue
                    val number = rows.getString(1)?.filter { it.isDigit() || it == '+' } ?: continue
                    if (number.length >= 5) found.putIfAbsent(display.lowercase(), Contact(display, number))
                }
            }
        }
        // An exact name beats partial matches: the name said means the contact called exactly that, not a longer one.
        return Names.narrow(name, found.values.toList()) { it.name }
    }

    override suspend fun placeCall(number: String): String {
        if (service.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            return "failed: the Phone permission has not been given"
        }
        val call = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { service.startActivity(call) }.isSuccess) "ok" else "failed: the phone could not start the call"
    }

    /** A reduced JPEG of the screen, small enough to send cheaply and large enough to read. */
    override suspend fun picture(): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            val callback = object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val jpeg = runCatching {
                        val buffer = result.hardwareBuffer
                        val full = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        buffer.close()
                        full?.let {
                            val scale = (PICTURE_LONG_EDGE.toFloat() / maxOf(it.width, it.height)).coerceAtMost(1f)
                            val small = Bitmap.createScaledBitmap(it, (it.width * scale).toInt(), (it.height * scale).toInt(), true)
                            ByteArrayOutputStream().also { out -> small.compress(Bitmap.CompressFormat.JPEG, 70, out) }.toByteArray()
                        }
                    }.getOrNull()
                    if (cont.isActive) cont.resume(jpeg)
                }

                override fun onFailure(errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }
            }
            runCatching { service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, callback) }
                .onFailure { if (cont.isActive) cont.resume(null) }
        }
    }

    override fun appVersion(pkg: String): Long = runCatching {
        val info = service.packageManager.getPackageInfo(pkg, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrDefault(0L)

    override fun inCall(): Boolean {
        val mode = (service.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE
    }

    override fun isLocked(): Boolean =
        (service.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    override suspend fun execute(command: Command, screen: Screen): String {
        fun node(index: Int): AccessibilityNodeInfo? = if (screen === lastScreen) lastNodes.getOrNull(index) else null

        val ok = when (command) {
            is Command.Tap -> node(command.target)?.let { tap(it, longPress = false) }
            is Command.LongPress -> node(command.target)?.let { tap(it, longPress = true) }
            is Command.TapAt -> {
                val metrics = service.resources.displayMetrics
                val spot = Path().apply { moveTo(command.x * metrics.widthPixels / 1000f, command.y * metrics.heightPixels / 1000f) }
                gesture(spot, 60)
            }
            is Command.Type -> node(command.target)?.let { type(it, command.text) }
            is Command.PressEnter -> pressEnter()
            is Command.Scroll -> scroll(command.direction, command.target?.let { node(it) })
            is Command.OpenApp -> openApp(command.app)
            Command.Back -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            Command.Home -> service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            Command.Wait -> { delay(1500); true }
            is Command.AskUser, is Command.Done, is Command.Remember, is Command.Lookup, is Command.Note, is Command.Call, is Command.Use -> true
        }
        return when (ok) {
            true -> "ok"
            // Enter cannot be pressed in every box. Said plainly, so the planner goes for what is on screen instead of trying again.
            false -> if (command is Command.PressEnter) "failed: Enter could not be pressed in this box. Do not try Enter again here: " +
                "tap the search button or one of the suggestions on screen instead"
            else "failed: the phone did not accept this step"
            null -> "failed: that item is no longer on screen"
        }
    }

    private suspend fun tap(node: AccessibilityNodeInfo, longPress: Boolean): Boolean {
        val action = if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        // Prefer the app's own click handler, on the item or the nearest tappable parent.
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 6) {
            val accepts = if (longPress) current.isLongClickable else current.isClickable
            if (accepts && current.performAction(action)) return true
            current = current.parent
            hops++
        }
        // Otherwise touch the screen at the item's centre.
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        if (bounds.isEmpty) return false
        val path = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
        return gesture(path, if (longPress) 700 else 60)
    }

    private suspend fun type(node: AccessibilityNodeInfo, text: String): Boolean {
        var field: AccessibilityNodeInfo? = node
        if (!node.isEditable) {
            // The item was a label or a search bar wrapper: tap it, then use whatever field took focus.
            tap(node, longPress = false)
            delay(400)
            field = frontRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        }
        // Checked again here, as the field that took focus may not be the one the gate looked at.
        val first = field
        if (first == null || !first.isEditable || first.isPassword) return false
        // Text put into a box that never took focus is not really "typed": many search boxes ignore it,
        // and Enter afterwards has nowhere to go. So the box is given focus first, as a finger would.
        var box: AccessibilityNodeInfo = first
        if (!first.isFocused) {
            if (!first.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) first.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            delay(250)
            // A tap on a search bar often swaps it for the real box; use that one if it is there.
            val now = frontRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (now != null && now.isEditable && !now.isPassword) box = now
        }
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        val typed = box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (typed) lastTyped = box
        return typed
    }

    /** The box last typed into, for an Enter that follows when the phone reports nothing in focus. */
    private var lastTyped: AccessibilityNodeInfo? = null

    /**
     * Presses the keyboard's own Search, Go or Enter key, the way a finger would, through the same
     * connection the keyboard uses (Android 13 and later). Asking the box to "press Enter" directly is
     * accepted by some apps and then ignored, which leaves the search unsent.
     */
    private fun pressKeyboardEnter(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return runCatching {
            val keyboard = service.inputMethod ?: return false
            if (!keyboard.currentInputStarted) return false
            val line = keyboard.currentInputConnection ?: return false
            val action = (keyboard.currentInputEditorInfo?.imeOptions ?: 0) and android.view.inputmethod.EditorInfo.IME_MASK_ACTION
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_NONE && action != android.view.inputmethod.EditorInfo.IME_ACTION_UNSPECIFIED) {
                line.performEditorAction(action)
            } else {
                line.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER))
                line.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER))
            }
            true
        }.getOrDefault(false)
    }

    private fun pressEnter(): Boolean {
        if (pressKeyboardEnter()) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val enter = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
        val focused = frontRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.performAction(enter)) return true
        // Nothing in focus, or it would not take Enter: try the box that was just typed into, if it is still there.
        val last = lastTyped?.takeIf { it.refresh() && it.isEditable && !it.isPassword } ?: return false
        return last.performAction(enter)
    }

    private suspend fun scroll(direction: Direction, node: AccessibilityNodeInfo?): Boolean {
        if (node != null && node.isScrollable) {
            val forward = direction == Direction.DOWN || direction == Direction.RIGHT
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (node.performAction(action)) return true
        }
        // Swipe the opposite way to the scroll: scrolling down drags the content up.
        val metrics = service.resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val path = Path()
        when (direction) {
            Direction.DOWN -> { path.moveTo(w / 2, h * 0.70f); path.lineTo(w / 2, h * 0.30f) }
            Direction.UP -> { path.moveTo(w / 2, h * 0.30f); path.lineTo(w / 2, h * 0.70f) }
            Direction.RIGHT -> { path.moveTo(w * 0.80f, h / 2); path.lineTo(w * 0.20f, h / 2) }
            Direction.LEFT -> { path.moveTo(w * 0.20f, h / 2); path.lineTo(w * 0.80f, h / 2) }
        }
        return gesture(path, 300)
    }

    private fun openApp(name: String): Boolean {
        // Resolved against the allowed list again, so only an allowed app can ever be launched from here.
        val policy = resolveApp(name, policies()) ?: return false
        val intent = service.packageManager.getLaunchIntentForPackage(policy.pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { service.startActivity(intent) }.isSuccess
    }

    private suspend fun gesture(path: Path, durationMillis: Long): Boolean = suspendCancellableCoroutine { cont ->
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMillis))
            .build()
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(false)
            }
        }
        if (!service.dispatchGesture(description, callback, null) && cont.isActive) cont.resume(false)
    }

    private fun String.clip(): String = if (length > MAX_TEXT) take(MAX_TEXT) + "…" else this

    private companion object {
        const val MAX_ELEMENTS = 200
        const val MAX_DEPTH = 60
        const val MAX_TEXT = 100
        const val PICTURE_LONG_EDGE = 1024
    }
}
