package uk.jnna.chat.ui.settings

/**
 * This fork's own addresses, collected in one place so the "About" page and the per-settings
 * "read the docs" button cannot drift apart.
 *
 * These are the links the fork owner is responsible for keeping alive: a dead address here means
 * the GPL source offer is unreachable from inside the app, which is exactly what the licence asks
 * a distributor not to do.
 *
 * Upstream attribution (the original author and repository) deliberately stays out of this object:
 * it lives next to the credits block in [SettingsAboutPage] and must never point at this fork.
 */
internal object ProjectLinks {
    /** Source of this fork. The GPL offer resolves here. */
    const val GITHUB = "https://github.com/jiannan614/Jnna-Chat"

    /** Project home. */
    const val WEBSITE = "https://www.jnna.uk"

    /** Manual entry point. The settings pages all open this one page. */
    const val DOCS = "https://www.jnna.uk/docs/intro"

    /** Contact route; also quoted inside `about_help_hint` in every locale. */
    const val CONTACT_EMAIL = "jnna.uk@outlook.com"
}
