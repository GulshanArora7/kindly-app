package dev.kindly.assistant.ui

import android.app.Application
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import dev.kindly.assistant.core.AppPolicy
import dev.kindly.assistant.core.Reach
import dev.kindly.assistant.data.Settings
import dev.kindly.assistant.device.NotificationReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Switching tools and triggers on needs the screen lock; turning them down never does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ToolSettingsViewModelTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun fresh() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
    }

    private fun model(secure: Boolean = true): MainViewModel {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(secure)
        return MainViewModel(app).also { it.refresh() }
    }

    private val reader get() = app.packageManager.getComponentEnabledSetting(ComponentName(app, NotificationReader::class.java))

    @Test
    fun `raising a tool waits for the screen lock, and only then takes effect`() {
        val vm = model()
        vm.updateTool("reminders", Reach.ACT)
        assertNotNull(vm.pendingAuth)
        assertTrue(vm.tools.isEmpty())
        assertEquals(Reach.OFF, Settings(app).toolReach("reminders"))
        vm.authSucceeded()
        assertEquals(Reach.ACT, vm.tools["reminders"])
        assertEquals(Reach.ACT, Settings(app).toolReach("reminders"))
        assertNull(vm.pendingAuth)
    }

    @Test
    fun `a lock that is cancelled leaves the tool off`() {
        val vm = model()
        vm.updateTool("answers", Reach.LOOK)
        vm.authCancelled()
        assertTrue(vm.tools.isEmpty())
        assertNull(vm.pendingAuth)
    }

    @Test
    fun `going from look only to look and act is a raise and asks`() {
        Settings(app).setToolReach("reminders", Reach.LOOK)
        val vm = model()
        vm.updateTool("reminders", Reach.ACT)
        assertNotNull(vm.pendingAuth)
        assertEquals(Reach.LOOK, vm.tools["reminders"])
    }

    @Test
    fun `lowering or switching off never asks`() {
        Settings(app).setToolReach("reminders", Reach.ACT)
        Settings(app).setToolReach("answers", Reach.LOOK)
        val vm = model()
        vm.updateTool("reminders", Reach.LOOK)
        assertNull(vm.pendingAuth)
        assertEquals(Reach.LOOK, vm.tools["reminders"])
        vm.updateTool("reminders", Reach.OFF)
        vm.updateTool("answers", Reach.OFF)
        assertNull(vm.pendingAuth)
        assertTrue(vm.tools.isEmpty())
    }

    @Test
    fun `on a phone with no screen lock there is nothing to ask`() {
        val vm = model(secure = false)
        vm.updateTool("reminders", Reach.ACT)
        assertNull(vm.pendingAuth)
        assertEquals(Reach.ACT, vm.tools["reminders"])
    }

    @Test
    fun `the notification listener is enabled only once the lock is passed, and disabled when the tool goes off`() {
        val vm = model()
        assertNotEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, reader)
        vm.updateTool(NotificationReader.ID, Reach.LOOK)
        assertNotEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, reader)
        vm.authSucceeded()
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, reader)
        vm.updateTool(NotificationReader.ID, Reach.OFF)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, reader)
    }

    private fun assertNotEquals(a: Int, b: Int) = assertFalse("$a == $b", a == b)

    // ---- Triggers ----

    private val chat = AppPolicy("com.chat", "Chat", canRead = true, canTap = true, canType = true)
    private val bank = AppPolicy("com.examplebank.mobile", "Bank", canRead = true)

    private fun modelWithApps(): MainViewModel {
        val vm = model(secure = false)
        vm.addApp(chat)
        vm.addApp(bank)
        return vm
    }

    @Test
    fun `a trigger cannot be made for a banking app, or with nothing to do or an empty-looking sender`() {
        val vm = modelWithApps()
        vm.addTrigger(bank, "", "Read me the message")
        vm.addTrigger(chat, "", "   ")
        vm.addTrigger(chat, "🙂🙂", "Read me the message")
        assertTrue(vm.triggers.isEmpty())
    }

    @Test
    fun `making a trigger and switching one back on need the screen lock, and turning one off or deleting does not`() {
        val vm = modelWithApps()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        vm.refresh()
        vm.addTrigger(chat, "Mum", "Read me the message")
        assertNotNull(vm.pendingAuth)
        assertTrue(vm.triggers.isEmpty())
        vm.authSucceeded()
        val made = vm.triggers.single()
        assertEquals("Mum", made.sender)

        // The unlock is still open here, so use a new model to see what asks from cold.
        val cold = model()
        val trigger = cold.triggers.single()
        cold.setTriggerEnabled(trigger, false)
        assertNull(cold.pendingAuth)
        assertFalse(cold.triggers.single().enabled)
        cold.setTriggerEnabled(cold.triggers.single(), true)
        assertNotNull(cold.pendingAuth)
        assertFalse(cold.triggers.single().enabled)
        cold.authCancelled()
        cold.setTriggerAskFirst(cold.triggers.single(), false)
        assertNotNull(cold.pendingAuth)
        assertTrue(cold.triggers.single().askFirst)
        cold.authCancelled()
        cold.removeTrigger(cold.triggers.single())
        assertTrue(cold.triggers.isEmpty())
        assertTrue(Settings(app).triggers().isEmpty())
    }
}
