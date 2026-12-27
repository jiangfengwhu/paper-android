package com.example.data.local

import android.content.Context
import java.io.File
import java.io.FileOutputStream

/**
 * Metadata for each bundled copyright-free (CC0 / Public Domain / Original Studio Art) image
 * used in the built-in Showcase Journal ("2025").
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
 * Resolved runtime file path and aspect ratio after extracting a bundled showcase asset
 * into `context.filesDir/collage/` so that Canvas, 3D LOD textures, PNG/PDF export, and
 * `.inkpaper` ZIP backups all consume the exact same real local file seamlessly.
 */
data class ResolvedShowcaseAsset(
    val spec: ShowcaseAssetSpec,
    val absolutePath: String
)

/**
 * Manages the bundled CC0 / Public Domain & Original Studio Art showcase imagery under
 * `app/src/main/assets/showcase/` and extracts them idempotently into `filesDir/collage/`.
 */
object ShowcaseAssetManager {

    const val ASSET_DIR = "showcase"
    const val COLLAGE_DIR = "collage"

    // Verified CC0 / Public Domain photography & museum artwork
    const val KEY_VENICE = "venice"
    const val KEY_AMALFI = "amalfi"
    const val KEY_MOUNTAINS = "mountains"
    const val KEY_BOTANICAL_FERN = "botanical_fern"
    const val KEY_SUNFLOWERS = "sunflowers"
    const val KEY_WATER_LILIES = "water_lilies"
    const val KEY_GOLDEN_GATE = "golden_gate"
    const val KEY_SUNSET = "sunset"

    // Original studio-illustrated 2025 daily journal stickers (512x512, 1:1)
    const val KEY_STICKER_PUPPY = "sticker_puppy"
    const val KEY_STICKER_COFFEE = "sticker_coffee"
    const val KEY_STICKER_CAKE = "sticker_cake"
    const val KEY_STICKER_RETRO_TV = "sticker_retro_tv"
    const val KEY_STICKER_SUCCULENT = "sticker_succulent"
    const val KEY_STICKER_MATCHA = "sticker_matcha"
    const val KEY_STICKER_WATERMELON = "sticker_watermelon"
    const val KEY_STICKER_PERSIMMON = "sticker_persimmon"
    const val KEY_STICKER_CASSETTE = "sticker_cassette"
    const val KEY_STICKER_HOTPOT = "sticker_hotpot"

    val allSpecs: List<ShowcaseAssetSpec> = listOf(
        ShowcaseAssetSpec(
            key = KEY_VENICE,
            fileName = "showcase_venice.jpg",
            aspectRatio = 960f / 697f,
            title = "Venetian Terracotta Facade",
            attribution = "Unsplash via Wikimedia Commons",
            license = "CC0 1.0",
            sourceUrl = "https://commons.wikimedia.org/wiki/File:Venice_(Unsplash).jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_AMALFI,
            fileName = "showcase_amalfi.jpg",
            aspectRatio = 960f / 639f,
            title = "Amalfi Coast Dome & Rooftops",
            attribution = "Unsplash via Wikimedia Commons",
            license = "CC0 1.0",
            sourceUrl = "https://commons.wikimedia.org/wiki/File:Amalfi_Coast,_Italy_(Unsplash).jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_MOUNTAINS,
            fileName = "showcase_mountains.jpg",
            aspectRatio = 960f / 636f,
            title = "Alpine Valley & Sunlit Ridge",
            attribution = "Unsplash via Wikimedia Commons",
            license = "CC0 1.0",
            sourceUrl = "https://commons.wikimedia.org/wiki/File:Mountains_(Unsplash).jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_BOTANICAL_FERN,
            fileName = "showcase_botanical_fern.jpg",
            aspectRatio = 695f / 960f,
            title = "Filicinae (Kunstformen der Natur, 1904)",
            attribution = "Ernst Haeckel",
            license = "Public Domain",
            sourceUrl = "https://commons.wikimedia.org/wiki/File:Haeckel_Filicinae.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_SUNFLOWERS,
            fileName = "showcase_sunflowers.jpg",
            aspectRatio = 732f / 960f,
            title = "Sunflowers (1889)",
            attribution = "Vincent van Gogh",
            license = "Public Domain",
            sourceUrl = "https://commons.wikimedia.org/wiki/File:Vincent_van_Gogh_-_Sunflowers_-_VGM_F458.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_WATER_LILIES,
            fileName = "showcase_water_lilies.jpg",
            aspectRatio = 960f / 923f,
            title = "Water Lilies (1906)",
            attribution = "Claude Monet",
            license = "Public Domain",
            sourceUrl = "https://commons.wikimedia.org/wiki/File:Claude_Monet_-_Water_Lilies_-_1906,_Ryerson.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_GOLDEN_GATE,
            fileName = "showcase_golden_gate.jpg",
            aspectRatio = 960f / 639f,
            title = "Golden Gate Bridge at Twilight",
            attribution = "Unsplash via Wikimedia Commons",
            license = "CC0 1.0",
            sourceUrl = "https://commons.wikimedia.org/wiki/File:Golden_Gate_Bridge_(Unsplash).jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_SUNSET,
            fileName = "showcase_sunset.jpg",
            aspectRatio = 960f / 602f,
            title = "Burnt-Orange Horizon Silhouette",
            attribution = "Unsplash via Wikimedia Commons",
            license = "CC0 1.0",
            sourceUrl = "https://commons.wikimedia.org/wiki/File:Sunset_(Unsplash).jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_PUPPY,
            fileName = "demo_sticker_puppy.jpg",
            aspectRatio = 1.0f,
            title = "Hello 2025 Apple & Scarf Puppy",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_puppy.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_COFFEE,
            fileName = "demo_sticker_coffee.jpg",
            aspectRatio = 1.0f,
            title = "Morning Latte Art Sticker",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_coffee.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_CAKE,
            fileName = "demo_sticker_cake.jpg",
            aspectRatio = 1.0f,
            title = "Strawberry Shortcake Sticker",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_cake.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_RETRO_TV,
            fileName = "demo_sticker_retro_tv.jpg",
            aspectRatio = 1.0f,
            title = "Retro Color-Bar TV Sticker",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_retro_tv.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_SUCCULENT,
            fileName = "demo_sticker_succulent.jpg",
            aspectRatio = 1.0f,
            title = "Potted Succulent Sticker",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_succulent.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_MATCHA,
            fileName = "demo_sticker_matcha.jpg",
            aspectRatio = 1.0f,
            title = "Iced Matcha Spring Sticker",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_matcha.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_WATERMELON,
            fileName = "demo_sticker_watermelon.jpg",
            aspectRatio = 1.0f,
            title = "Summer Watermelon Sticker",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_watermelon.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_PERSIMMON,
            fileName = "demo_sticker_persimmon.jpg",
            aspectRatio = 1.0f,
            title = "Autumn Persimmon & Ginkgo Sticker",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_persimmon.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_CASSETTE,
            fileName = "demo_sticker_cassette.jpg",
            aspectRatio = 1.0f,
            title = "Retro Love Song Cassette Sticker",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_cassette.jpg"
        ),
        ShowcaseAssetSpec(
            key = KEY_STICKER_HOTPOT,
            fileName = "demo_sticker_hotpot.jpg",
            aspectRatio = 1.0f,
            title = "Cozy Winter Hotpot Sticker",
            attribution = "InkPaper Studio Original Artwork",
            license = "Original / Project License",
            sourceUrl = "local://assets/showcase/demo_sticker_hotpot.jpg"
        )
    )

    /**
     * Copies all bundled showcase images from `assets/showcase/` into `context.filesDir/collage/`.
     * Existing non-empty files are preserved without redundant I/O.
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
