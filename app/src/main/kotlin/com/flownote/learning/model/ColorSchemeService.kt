package com.flownote.learning.model

/**
 * 外观取色服务（Material You）：
 *  - monet：默认，系统动态取色（莫奈取色，跟随壁纸）；
 *  - custom：用户自定义种子色，应用内生成 Material 3 明暗配色。
 */
object ColorSchemeService {
    const val MODE_MONET = "monet"
    const val MODE_CUSTOM = "custom"
    const val KEY_COLOR_MODE = "color_mode"
    const val KEY_SEED_COLOR = "seed_color"

    /** 自定义取色的可选预设色；首个同时作为未选择时的默认种子色。 */
    val PRESET_COLORS: List<Int> = listOf(
        0xFF1E88E5.toInt(), // 蓝
        0xFF00897B.toInt(), // 青绿
        0xFF2E7D32.toInt(), // 森林绿
        0xFF7C4DFF.toInt(), // 紫
        0xFFD81B60.toInt(), // 玫红
        0xFFEF6C00.toInt(), // 橙
        0xFFC62828.toInt(), // 红
        0xFF3F51B5.toInt(), // 靛蓝
        0xFF0097A7.toInt(), // 湖蓝
        0xFF6D4C41.toInt()  // 棕
    )

    val DEFAULT_SEED_COLOR: Int = PRESET_COLORS[0]

    /** 只保留莫奈取色与自定义颜色；其余历史值一律回落到默认的莫奈取色。 */
    fun normalizeMode(mode: String): String = if (mode == MODE_CUSTOM) MODE_CUSTOM else MODE_MONET

    suspend fun loadMode(): String {
        val saved = StorageService.getString(KEY_COLOR_MODE, "")
        return normalizeMode(saved)
    }

    suspend fun loadSeed(): Int {
        val raw = StorageService.getString(KEY_SEED_COLOR, "")
        return raw.toLongOrNull()?.toInt() ?: DEFAULT_SEED_COLOR
    }

    suspend fun saveMode(mode: String): Boolean =
        StorageService.putStringChecked(KEY_COLOR_MODE, normalizeMode(mode))

    suspend fun saveSeed(color: Int): Boolean =
        StorageService.putStringChecked(KEY_SEED_COLOR, (color.toLong() and 0xFFFFFFFFL).toString())
}
