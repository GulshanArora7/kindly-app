package dev.kindly.assistant.device.connections

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.core.CallDetail
import dev.kindly.assistant.core.Connection
import dev.kindly.assistant.core.Contact
import dev.kindly.assistant.core.Names
import dev.kindly.assistant.web.SearchChoice
import dev.kindly.assistant.web.WebAnswers

/**
 * One connection's code on the phone. Each lives in its own file in this folder and does three
 * things: says which connection it is, recognises the installed apps it can stand in for, and
 * carries out its actions.
 *
 * To add a connection: describe it in the core Catalog, write a file like the others here, and
 * add it to the list in [PhoneConnections].
 */
internal interface PhoneConnection {
    /** Its description in the catalogue: name, actions and what each needs. */
    val info: Connection

    /** True when the installed app [pkg] is the kind of app this connection can work directly. */
    fun offeredBy(phone: Phone, pkg: String): Boolean

    /** What a call would touch, for the question the owner is asked first. Null when there is nothing to say. */
    fun describe(phone: Phone, action: String, args: Map<String, String>): CallDetail? = null

    /** Carries out [action] for the allowed app [app]. Returns "ok, …" or "failed: …" for the planner. */
    fun run(phone: Phone, action: String, args: Map<String, String>, app: String): String
}

/**
 * A connection that waits on the network. [PhoneConnections] calls this one instead of [run], from
 * a coroutine, so the work can move off the main thread. Existing connections stay as they are.
 */
internal interface SuspendingPhoneConnection : PhoneConnection {
    suspend fun runSuspending(phone: Phone, action: String, args: Map<String, String>, app: String): String

    override fun run(phone: Phone, action: String, args: Map<String, String>, app: String): String =
        error("${info.id} must be run from a coroutine")
}

/** What every connection needs from the phone: permissions, contacts, and handing a job to an app. */
internal open class Phone(
    val context: Context,
    private val people: (String) -> List<Contact>,
    /** The owner's allowed apps as they are now, for a tool that must stay inside them. */
    val allowed: () -> List<AppPolicy> = { emptyList() },
    /** The web answers tool, built when it is first used. Which search service it uses is read each time, so a change in Settings applies at once. */
    private val searchChoice: () -> SearchChoice = { SearchChoice() },
) {
    private val webAnswers by lazy { WebAnswers.live(searchChoice) }

    fun answers(): WebAnswers = webAnswers

    open fun may(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun contacts(name: String): List<Contact> = people(name)

    /** True when [pkg] declares that it handles [intent]. This is how Android says what kind of app it is. */
    fun handles(pkg: String, intent: Intent): Boolean =
        runCatching { context.packageManager.queryIntentActivities(intent.setPackage(pkg), 0).isNotEmpty() }.getOrDefault(false)

    fun isA(pkg: String, category: String) = handles(pkg, Intent(Intent.ACTION_MAIN).addCategory(category))

    fun views(pkg: String, uri: String) = handles(pkg, Intent(Intent.ACTION_VIEW, Uri.parse(uri)))

    /** Starts [intent] if something on the phone accepts it. */
    open fun send(intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(context.packageManager) == null) return false
        context.startActivity(intent)
        return true
    }

    /** Hands a finished job to the allowed app and to no other. */
    fun handTo(app: String, intent: Intent, done: String): String {
        if (app.isBlank()) return "failed: no allowed app is set to work this way"
        return if (send(intent.setPackage(app))) "ok, $done" else "failed: that app did not accept it. Do it on the app's screen instead."
    }

    /** The result of turning "a contact's name or a number" into a number: the number, or why not. */
    class Who(val number: String?, val problem: String)

    /**
     * The exact name wins over longer ones that merely start with it. When it cannot be sure who
     * is meant, it says so instead of guessing.
     */
    fun who(to: String?): Who {
        val wanted = to?.trim().orEmpty()
        if (wanted.isEmpty()) return Who(null, "failed: say who it is for")
        if (wanted.count { it.isDigit() } >= 5 && wanted.all { it.isDigit() || it in "+ -()" }) return Who(wanted.filter { it.isDigit() || it == '+' }, "")
        if (!may(android.Manifest.permission.READ_CONTACTS)) return Who(null, NO_CONTACTS)
        val found = Names.narrow(wanted, contacts(wanted)) { it.name }
        return when (found.size) {
            // Contacts are saved with spaces, dashes and brackets; a link needs the bare number.
            1 -> found.single().number.filter { it.isDigit() || it == '+' }.let { bare ->
                if (bare.count { it.isDigit() } >= 5) Who(bare, "") else Who(null, "failed: ${found.single().name} has no usable number saved")
            }
            0 -> Who(null, "failed: nobody called \"$wanted\" is in the contacts. Find them on the app's screen instead.")
            else -> Who(null, "failed: several contacts match \"$wanted\": ${found.joinToString(", ") { it.name }}. Ask the owner which one.")
        }
    }

    companion object {
        const val NO_CONTACTS = "failed: Kindly has not been given contacts permission. The owner can grant it in Kindly's Apps tab."
    }
}
