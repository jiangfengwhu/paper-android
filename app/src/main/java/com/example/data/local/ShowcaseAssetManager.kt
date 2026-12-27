package com.example.data.local

import android.content.Context
import java.io.File
import java.io.FileOutputStream

/**
 * 示范手账内置摄影素材元数据（Unsplash License 免费商用）。
 */
data class ShowcaseAssetSpec(
    val key: String,
    val fileName: String,
    val aspectRatio: Float,
    val title: String,
    val attribution: String,
    val license: String,
    val sourceUrl: String
)

/**
 * 将 `assets/showcase/` 下的素材解压到 `context.filesDir/collage/` 后的本地路径与比例信息，
 * 供 2D 画布、3D LOD 纹理、PNG/PDF 导出及 `.inkpaper` 备份无缝共用。
 */
data class ResolvedShowcaseAsset(
    val spec: ShowcaseAssetSpec,
    val absolutePath: String
)

/**
 * 管理示范手账内页拼贴所需的 Unsplash 高清摄影素材，并幂等解压到 `filesDir/collage/`。
 */
object ShowcaseAssetManager {

    const val ASSET_DIR = "showcase"
    const val COLLAGE_DIR = "collage"

    const val KEY_SPRING_BLOSSOM = "spring_blossom"
    const val KEY_CAFE_LATTE = "cafe_latte"
    const val KEY_CAFE_CLINK = "cafe_clink"
    const val KEY_CAFE_INTERIOR = "cafe_interior"
    const val KEY_FRENCH_BOUQUET = "french_bouquet"
    const val KEY_PINK_TULIP = "pink_tulip"
    const val KEY_MINI_CACTUS = "mini_cactus"
    const val KEY_CROISSANT = "croissant"
    const val KEY_MATCHA_LATTE = "matcha_latte"
    const val KEY_BERRY_CAKE = "berry_cake"
    const val KEY_COZY_READING = "cozy_reading"
    const val KEY_WATERCOLOR_STUDIO = "watercolor_studio"
    const val KEY_SUNSET_PIER = "sunset_pier"
    const val KEY_COASTAL_TOWN = "coastal_town"
    const val KEY_FOREST_LEAVES = "forest_leaves"
    const val KEY_FILM_POUROVER = "film_pourover"
    const val KEY_2026_PROLOGUE = "summary_2026_prologue"
    const val KEY_2026_SPRING = "summary_2026_spring"
    const val KEY_2026_SUMMER = "summary_2026_summer"
    const val KEY_2026_AUTUMN = "summary_2026_autumn"
    const val KEY_2026_WINTER = "summary_2026_winter"
    const val KEY_2026_TO_2027 = "summary_2026_to_2027"

    val allSpecs: List<ShowcaseAssetSpec> = listOf(
        ShowcaseAssetSpec(
            key = KEY_SPRING_BLOSSOM,
            fileName = "showcase_spring_blossom.jpg",
            aspectRatio = 800f / 600f,
            title = "春日樱花晴空",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1462275646964-a0e3386b89fa"
        ),
        ShowcaseAssetSpec(
            key = KEY_CAFE_LATTE,
            fileName = "showcase_cafe_latte.jpg",
            aspectRatio = 720f / 900f,
            title = "绿植光影拉花拿铁",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1509042239860-f550ce710b93"
        ),
        ShowcaseAssetSpec(
            key = KEY_CAFE_CLINK,
            fileName = "showcase_cafe_clink.jpg",
            aspectRatio = 800f / 600f,
            title = "三杯拿铁俯拍",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1495474472287-4d71bcdd2085"
        ),
        ShowcaseAssetSpec(
            key = KEY_CAFE_INTERIOR,
            fileName = "showcase_cafe_interior.jpg",
            aspectRatio = 800f / 600f,
            title = "阳光绿植咖啡馆",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1554118811-1e0d58224f24"
        ),
        ShowcaseAssetSpec(
            key = KEY_FRENCH_BOUQUET,
            fileName = "showcase_french_bouquet.jpg",
            aspectRatio = 760f / 760f,
            title = "法式油画玫瑰花束",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1487530811176-3780de880c2d"
        ),
        ShowcaseAssetSpec(
            key = KEY_PINK_TULIP,
            fileName = "showcase_pink_tulip.jpg",
            aspectRatio = 800f / 600f,
            title = "粉雾郁金香",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1520763185298-1b434c919102"
        ),
        ShowcaseAssetSpec(
            key = KEY_MINI_CACTUS,
            fileName = "showcase_mini_cactus.jpg",
            aspectRatio = 640f / 800f,
            title = "粉雾陶盆仙人掌",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1459411552884-841db9b3cc2a"
        ),
        ShowcaseAssetSpec(
            key = KEY_CROISSANT,
            fileName = "showcase_croissant.jpg",
            aspectRatio = 800f / 600f,
            title = "糖霜法式可颂",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1555507036-ab1f4038808a"
        ),
        ShowcaseAssetSpec(
            key = KEY_MATCHA_LATTE,
            fileName = "showcase_matcha_latte.jpg",
            aspectRatio = 800f / 600f,
            title = "京都抹茶拿铁",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1515823064-d6e0c04616a7"
        ),
        ShowcaseAssetSpec(
            key = KEY_BERRY_CAKE,
            fileName = "showcase_berry_cake.jpg",
            aspectRatio = 680f / 850f,
            title = "覆盆子奶油蛋糕",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1565958011703-44f9829ba187"
        ),
        ShowcaseAssetSpec(
            key = KEY_COZY_READING,
            fileName = "showcase_cozy_reading.jpg",
            aspectRatio = 800f / 600f,
            title = "书页与拿铁午后",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1544716278-ca5e3f4abd8c"
        ),
        ShowcaseAssetSpec(
            key = KEY_WATERCOLOR_STUDIO,
            fileName = "showcase_watercolor_studio.jpg",
            aspectRatio = 800f / 600f,
            title = "水彩画笔与颜料",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1513364776144-60967b0f800f"
        ),
        ShowcaseAssetSpec(
            key = KEY_SUNSET_PIER,
            fileName = "showcase_sunset_pier.jpg",
            aspectRatio = 880f / 550f,
            title = "橘子海落日湖畔",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1495616811223-4d98c6e9c869"
        ),
        ShowcaseAssetSpec(
            key = KEY_COASTAL_TOWN,
            fileName = "showcase_coastal_town.jpg",
            aspectRatio = 720f / 900f,
            title = "南欧海岸漫游",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1516483638261-f4dbaf036963"
        ),
        ShowcaseAssetSpec(
            key = KEY_FOREST_LEAVES,
            fileName = "showcase_forest_leaves.jpg",
            aspectRatio = 720f / 900f,
            title = "森野冷杉绿植",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1518531933037-91b2f5f229cc"
        ),
        ShowcaseAssetSpec(
            key = KEY_FILM_POUROVER,
            fileName = "showcase_film_pourover.jpg",
            aspectRatio = 800f / 600f,
            title = "胶片手冲时光",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1442512595331-e89e73853f31"
        ),
        ShowcaseAssetSpec(
            key = KEY_2026_PROLOGUE,
            fileName = "showcase_2026_prologue.jpg",
            aspectRatio = 900f / 1200f,
            title = "暮光山谷序章",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1506744038136-46273834b3fb"
        ),
        ShowcaseAssetSpec(
            key = KEY_2026_SPRING,
            fileName = "showcase_2026_spring.jpg",
            aspectRatio = 900f / 1200f,
            title = "春日樱花竖版",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1462275646964-a0e3386b89fa"
        ),
        ShowcaseAssetSpec(
            key = KEY_2026_SUMMER,
            fileName = "showcase_2026_summer.jpg",
            aspectRatio = 900f / 1200f,
            title = "海盐晨光海岸",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1507525428034-b723cf961d3e"
        ),
        ShowcaseAssetSpec(
            key = KEY_2026_AUTUMN,
            fileName = "showcase_2026_autumn.jpg",
            aspectRatio = 900f / 1200f,
            title = "秋日暖光落叶",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1507783548227-544c3b8fc065"
        ),
        ShowcaseAssetSpec(
            key = KEY_2026_WINTER,
            fileName = "showcase_2026_winter.jpg",
            aspectRatio = 900f / 1200f,
            title = "冬日手冲微光",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1442512595331-e89e73853f31"
        ),
        ShowcaseAssetSpec(
            key = KEY_2026_TO_2027,
            fileName = "showcase_2026_to_2027.jpg",
            aspectRatio = 900f / 1200f,
            title = "橘子海落日栈桥",
            attribution = "Unsplash Contributor",
            license = "Unsplash License",
            sourceUrl = "https://images.unsplash.com/photo-1495616811223-4d98c6e9c869"
        )
    )

    /**
     * 将 `assets/showcase/` 下的全部素材幂等解压至 `context.filesDir/collage/`。
     */
    fun ensureExtracted(context: Context): Map<String, ResolvedShowcaseAsset> {
        val destDir = File(context.filesDir, COLLAGE_DIR).apply { mkdirs() }
        val resolved = LinkedHashMap<String, ResolvedShowcaseAsset>(allSpecs.size)
        for (spec in allSpecs) {
            val outFile = File(destDir, spec.fileName)
            if (!outFile.exists() || outFile.length() == 0L) {
                runCatching {
                    context.assets.open("$ASSET_DIR/${spec.fileName}").use { input ->
                        FileOutputStream(outFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
            }
            if (outFile.exists() && outFile.length() > 0L) {
                resolved[spec.key] = ResolvedShowcaseAsset(
                    spec = spec,
                    absolutePath = outFile.absolutePath
                )
            }
        }
        return resolved
    }
}
