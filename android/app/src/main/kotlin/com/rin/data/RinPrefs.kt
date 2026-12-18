package com.rin.data

import android.content.Context

object RinPrefs {
    private const val NAME = "rin_prefs"
    private const val KEY_USERNAME = "username"
    private const val KEY_SHELL = "default_shell"

    private fun prefs(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun username(context: Context): String? = prefs(context).getString(KEY_USERNAME, null)

    fun saveUsername(context: Context, username: String) {
        prefs(context).edit().putString(KEY_USERNAME, username).apply()
    }

    fun defaultShell(context: Context): String = prefs(context).getString(KEY_SHELL, "fish") ?: "fish"

    fun setDefaultShell(context: Context, shell: String) {
        prefs(context).edit().putString(KEY_SHELL, shell).apply()
    }
}
