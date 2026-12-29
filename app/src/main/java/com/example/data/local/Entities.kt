package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "journals")
data class JournalEntity(
    @PrimaryKey val id: String,
    val title: String,
    val coverType: String, // "BUILTIN" or "CUSTOM_PHOTO"
    val coverValue: String, // BuiltInCover.id or absolute local file path
    val defaultTemplate: String, // PaperTemplate.name
    val sortOrder: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null // Non-null means inside 30-day Recycle Bin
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
    indices = [Index(value = ["journalId", "pageIndex"])]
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
    val noteSearchText: String = ""
)
