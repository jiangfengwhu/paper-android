package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "journals",
    indices = [Index(value = ["deletedAt"])]
)
data class JournalEntity(
    @PrimaryKey val id: String,
    val title: String,
    val coverType: String, // "BUILTIN" or "CUSTOM_PHOTO"
    val coverValue: String, // BuiltInCover.id or absolute local file path
    val defaultTemplate: String, // PaperTemplate.name
    val sortOrder: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null, // Non-null means inside 30-day Recycle Bin
    val coverCropScale: Float = 1f,
    val coverCropOffsetX: Float = 0f,
    val coverCropOffsetY: Float = 0f,
    val coverShowTitle: Boolean = false,
    val coverSpineColorArgb: Long? = null,
    val defaultPageBackgroundArgb: Long? = null,
    val defaultPaperGrainEnabled: Boolean = true
)

@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(
            entity = JournalEntity::class,
            parentColumns = ["id"],
            childColumns = ["journalId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["journalId", "pageIndex"]),
        Index(value = ["hasPhotos"])
    ]
)
data class PageEntity(
    @PrimaryKey val id: String,
    val journalId: String,
    val pageIndex: Int,
    val title: String,
    val paperTemplate: String, // PaperTemplate.name
    val paperGrainEnabled: Boolean = true,
    val contentJson: String = "{\"strokes\":[],\"photos\":[],\"notes\":[]}",
    val updatedAt: Long,
    val noteSearchText: String = "",
    val hasPhotos: Boolean = false,
    val photoFileNames: String = ""
)

@Entity(
    tableName = "page_search_index",
    foreignKeys = [
        ForeignKey(
            entity = PageEntity::class,
            parentColumns = ["id"],
            childColumns = ["pageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["updatedAt"]),
        Index(value = ["journalId"])
    ]
)
data class PageSearchIndexEntity(
    @PrimaryKey val pageId: String,
    val journalId: String,
    val pageIndex: Int,
    val title: String,
    val noteSearchText: String = "",
    val updatedAt: Long
)
