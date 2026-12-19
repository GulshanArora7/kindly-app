package dev.kindly.assistant.core

/** When listening for the name pauses to spare the battery. The button and the tile always work. */
object BatteryRule {
    const val LOW_PERCENT = 20
    const val SAVER = "Paused while battery saver is on. Tap the button to talk."
    const val LOW = "Paused while the battery is under $LOW_PERCENT percent. Tap the button to talk, or plug the phone in."

    /** Why listening is paused, or null when it may go on. A level the phone could not read never pauses it. */
    fun pausedWhy(saver: Boolean, percent: Int, charging: Boolean): String? = when {
        saver -> SAVER
        !charging && percent in 0 until LOW_PERCENT -> LOW
        else -> null
    }
}
