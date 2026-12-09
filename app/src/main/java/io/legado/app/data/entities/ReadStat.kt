package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.Index

/**
 * 按日期累计的阅读时长
 */
@Entity(
    tableName = "readStats",
    primaryKeys = ["bookName", "date"],
    indices = [Index(value = ["date"], unique = false)]
)
data class ReadStat(
    var bookName: String = "",
    var date: Long = 0L,
    var readTime: Long = 0L
)
