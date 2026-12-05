package com.shellstead.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** A saved command. [command] may contain `{{name}}` placeholders that are filled in when it is sent. */
@Entity(tableName = "snippets")
data class SnippetEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val command: String,
    /** Press Enter after inserting. Off by default so nothing runs until you choose to. */
    val runImmediately: Boolean = false,
    val sortOrder: Int = 0
)
