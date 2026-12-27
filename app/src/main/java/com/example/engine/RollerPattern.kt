package com.example.engine

/**
 * Procedural seamless tileable textures for the Roller (纹理滚轮) tool.
 */
enum class RollerPattern(
    val id: String,
    val displayName: String,
    val description: String
) {
    DIAGONAL_STRIPE(
        id = "DIAGONAL_STRIPE",
        displayName = "斜线",
        description = "45° 复古平行斜纹"
    ),
    POLKA_DOTS(
        id = "POLKA_DOTS",
        displayName = "细波点",
        description = "错位圆点波点图案"
    ),
    HALFTONE_GRID(
        id = "HALFTONE_GRID",
        displayName = "复古网点",
        description = "印刷感菱形半调网点"
    ),
    PAPER_GRAIN(
        id = "PAPER_GRAIN",
        displayName = "纸纹噪点",
        description = "细腻棉纸纤维颗粒肌理"
    );

    companion object {
        val DEFAULT: RollerPattern = DIAGONAL_STRIPE

        fun fromIdOrDefault(rawId: String?): RollerPattern {
            if (rawId.isNullOrBlank()) return DEFAULT
            val normalized = rawId.trim()
            return entries.firstOrNull {
                it.id.equals(normalized, ignoreCase = true) ||
                    it.name.equals(normalized, ignoreCase = true)
            } ?: DEFAULT
        }
    }
}
