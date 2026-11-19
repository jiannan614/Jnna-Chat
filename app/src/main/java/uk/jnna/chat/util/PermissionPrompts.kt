package uk.jnna.chat.util

import android.content.Context

/**
 * Remembers that a runtime permission prompt has already been shown.
 *
 * The notification prompt used to be re-launched on every start while the permission stayed
 * denied. Each launch put a system dialog in front of the app, which took window focus, closed the
 * keyboard if it had opened and left the app one focus change behind — the "keyboard pops up,
 * disappears, comes back" pattern. Asking once is also the platform's own guidance.
 */
internal object PermissionPrompts {

    private const val PREFS = "permission_prompts"
    private const val KEY_NOTIFICATIONS_ASKED = "post_notifications_asked"

    fun shouldAskForNotifications(context: Context): Boolean = runCatching {
        !context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_NOTIFICATIONS_ASKED, false)
    }.getOrDefault(false)

    fun markNotificationsAsked(context: Context) {
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_NOTIFICATIONS_ASKED, true)
                .apply()
        }
    }
}
