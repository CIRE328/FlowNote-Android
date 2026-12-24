package com.flownote.learning.model

object ThemeModeService {
    const val SYSTEM: String = "system"
    const val LIGHT: String = "light"
    const val DARK: String = "dark"

    fun parse(mode: String): String = if (mode == LIGHT || mode == DARK) mode else SYSTEM

    suspend fun load(): String {
        val saved = StorageService.getString(KEY_THEME_MODE, SYSTEM)
        return parse(saved)
    }

    suspend fun save(mode: String): Boolean {
        return StorageService.putStringChecked(KEY_THEME_MODE, parse(mode))
    }
}
