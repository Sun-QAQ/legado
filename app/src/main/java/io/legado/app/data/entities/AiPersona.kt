package io.legado.app.data.entities

import android.os.Parcelable
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

/**
 * AI 人格（系统提示词）
 */
@Parcelize
@Entity(tableName = "aiPersonas")
data class AiPersona(
    @PrimaryKey
    var id: Long = System.currentTimeMillis(),
    // 名称
    var name: String = "",
    // 系统提示词
    var prompt: String = "",
    // 最后更新时间
    var lastUpdateTime: Long = System.currentTimeMillis(),
    // WebP 缩略图，或带裁剪坐标的 GIF 文件引用，与人格一同备份。
    val avatar: String? = null
) : Parcelable {
    companion object {
        const val DEFAULT_ID = 0L
    }
}
