package app.gamenative.wow.input

import android.content.Context

/**
 * Settings, Physical keyboard (#101): send a Bluetooth or USB keyboard's keys through the Android keyboard app, so
 * Korean, Japanese and Chinese can be typed on it. Off by default: in those languages the keyboard app turns letter
 * keys into text, so movement keys only work while it's set to English.
 */
object KeyboardAppTyping {
    private const val PREFS = "wow_settings"
    private const val KEY = "physical_keyboard_through_ime"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply()
    }
}
