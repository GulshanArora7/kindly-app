package dev.kindly.assistant.device

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.SystemClock
import android.view.KeyEvent
import dev.kindly.assistant.core.Instant

/** The phone's own switches that an instant request may use: torch, volume, battery level and the media keys. None of them touches an app's content. */
class InstantPhone(private val context: Context) {
    private val audio get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Returns what to tell the owner. */
    fun torch(on: Boolean): String {
        val cameras = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = runCatching {
            cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        }.getOrNull() ?: return "This phone has no torch."
        return if (runCatching { cameras.setTorchMode(id, on) }.isSuccess) (if (on) "Torch on." else "Torch off.") else "The torch could not be switched just now."
    }

    fun volume(up: Boolean): String {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        return if (up) "Volume up." else "Volume down."
    }

    fun battery(): String {
        val level = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return if (level in 0..100) "The battery is at $level percent." else "I could not read the battery level."
    }

    fun media(key: Instant.Media.Key): String {
        val code = when (key) {
            Instant.Media.Key.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            Instant.Media.Key.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            Instant.Media.Key.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            Instant.Media.Key.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        val at = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(at, at, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(at, at, KeyEvent.ACTION_UP, code, 0))
        return when (key) {
            Instant.Media.Key.PLAY -> "Playing."
            Instant.Media.Key.PAUSE -> "Paused."
            Instant.Media.Key.NEXT -> "Next."
            Instant.Media.Key.PREVIOUS -> "Previous."
        }
    }
}
