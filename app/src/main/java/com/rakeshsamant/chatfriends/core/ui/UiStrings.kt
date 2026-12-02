package com.rakeshsamant.chatfriends.core.ui

import androidx.annotation.StringRes

/**
 * String lookup for user-visible text produced outside Compose (ViewModels, repositories), where
 * `stringResource` is not available. Installed once by the Application with the app Context, so the
 * text follows the app's locale. Before installation (JVM unit tests) it returns a stable
 * `string#<id>` placeholder, so tests can compare against `UiStrings.get(R.string.x)` without Android.
 */
object UiStrings {
    private val placeholder: (Int, Array<out Any>) -> String = { id, args ->
        "string#$id" + if (args.isEmpty()) "" else args.joinToString(prefix = "(", postfix = ")")
    }

    @Volatile
    private var resolver: (Int, Array<out Any>) -> String = placeholder

    /** Back to the placeholder (tests that installed real resources call this when done). */
    fun reset() {
        resolver = placeholder
    }

    fun install(resolver: (Int, Array<out Any>) -> String) {
        this.resolver = resolver
    }

    fun get(@StringRes id: Int, vararg args: Any): String = resolver(id, args)
}
