package dev.kindly.assistant.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The promises in docs/security-design.md that live in the manifest and the network config rather
 * than in code: nothing in Kotlin can break them, only an edit to these files can, so they are read
 * and checked as they are.
 */
class ManifestPromisesTest {
    private fun file(path: String): File = listOf(File(path), File("app/$path")).first { it.exists() }

    private val ns = "http://schemas.android.com/apk/res/android"

    private val manifest by lazy {
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file("src/main/AndroidManifest.xml")).documentElement
    }

    private fun components(tag: String): List<Element> =
        manifest.getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

    private fun named(tag: String, name: String): Element =
        components(tag).first { it.getAttributeNS(ns, "name").endsWith(name) }

    private fun attr(e: Element, name: String): String = e.getAttributeNS(ns, name)

    @Test
    fun `the notification listener is declared switched off and bound only by the system`() {
        val service = named("service", ".device.NotificationReader")
        assertEquals("false", attr(service, "enabled"))
        assertEquals("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", attr(service, "permission"))
    }

    @Test
    fun `the alarm and notification button receiver is closed to other apps`() {
        assertEquals("false", attr(named("receiver", ".device.ReminderReceiver"), "exported"))
        assertEquals("false", attr(named("receiver", ".device.RoutineReceiver"), "exported"))
    }

    @Test
    fun `the open receivers answer only to the system's own broadcasts`() {
        val allowed = setOf(
            "android.intent.action.TIME_SET", "android.intent.action.TIMEZONE_CHANGED",
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED", "android.intent.action.BOOT_COMPLETED",
        )
        components("receiver").filter { attr(it, "exported") == "true" }.forEach { receiver ->
            val actions = receiver.getElementsByTagName("action").let { l -> (0 until l.length).map { (l.item(it) as Element).getAttributeNS(ns, "name") } }
            assertTrue("${attr(receiver, "name")} listens for $actions", actions.isNotEmpty() && actions.all { it in allowed })
        }
    }

    @Test
    fun `plain http is forbidden for the normal web stack`() {
        val application = components("application").single()
        assertEquals("@xml/network_security_config", attr(application, "networkSecurityConfig"))
        assertTrue(attr(application, "usesCleartextTraffic") != "true")
        val config = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file("src/main/res/xml/network_security_config.xml")).documentElement
        val base = config.getElementsByTagName("base-config").item(0) as Element
        assertEquals("false", base.getAttribute("cleartextTrafficPermitted"))
        // No site is let off: a domain-config could permit plain http for one name.
        assertEquals(0, config.getElementsByTagName("domain-config").length)
        assertEquals(0, config.getElementsByTagName("debug-overrides").length)
    }

    @Test
    fun `the permissions the documents name for reminders and notifications are declared`() {
        val declared = components("uses-permission").map { attr(it, "name") }
        assertTrue("android.permission.POST_NOTIFICATIONS" in declared)
        assertTrue("android.permission.SCHEDULE_EXACT_ALARM" in declared)
        assertTrue("android.permission.RECEIVE_BOOT_COMPLETED" in declared)
    }

    @Test
    fun `nothing is declared that reads notifications without the owner's switch`() {
        // Only one service may be a notification listener, and it is the switched-off one.
        val listeners = components("service").filter { s ->
            s.getElementsByTagName("action").let { l -> (0 until l.length).any { (l.item(it) as Element).getAttributeNS(ns, "name") == "android.service.notification.NotificationListenerService" } }
        }
        assertEquals(1, listeners.size)
        assertEquals("false", attr(listeners.single(), "enabled"))
    }
}
