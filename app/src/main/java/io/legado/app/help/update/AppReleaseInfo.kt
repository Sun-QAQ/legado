package io.legado.app.help.update

import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName
import io.legado.app.exception.NoStackTraceException
import java.time.Instant

data class AppReleaseInfo(
    val appVariant: AppVariant,
    val createdAt: Long,
    val note: String,
    val name: String,
    val downloadUrl: String,
    val assetUrl: String
) {
    private val parsedMetadata: Pair<String?, String> = parseApkName(name)

    /**
     * APK 对应的 CPU 架构；通用包（universal）为 null。
     */
    val abi: String? = parsedMetadata.first

    val versionName: String = parsedMetadata.second

    companion object {
        // 按长度降序匹配，避免 x86 先于 x86_64 或 armeabi 先于 armeabi-v7a 误匹配
        private val KNOWN_ABIS = listOf(
            "armeabi-v7a",
            "arm64-v8a",
            "armeabi",
            "x86_64",
            "mips64",
            "mips",
            "x86"
        )

        internal fun parseApkName(fileName: String): Pair<String?, String> {
            val baseName = fileName.removeSuffix(".apk")
            val firstSeparator = baseName.indexOf('_')
            if (firstSeparator < 0) return null to ""
            val secondSeparator = baseName.indexOf('_', firstSeparator + 1)
            if (secondSeparator < 0 || secondSeparator + 1 >= baseName.length) return null to ""

            val remainder = baseName.substring(secondSeparator + 1)
            for (knownAbi in KNOWN_ABIS) {
                val prefix = "${knownAbi}_"
                if (remainder.startsWith(prefix)) {
                    return knownAbi to remainder.removePrefix(prefix)
                }
            }
            if (remainder.startsWith("universal_", ignoreCase = true)) {
                return null to remainder.substring("universal_".length)
            }
            return null to remainder
        }
    }
}

enum class AppVariant {
    OFFICIAL,
    BETA_RELEASEA,
    BETA_RELEASE,
    UNKNOWN;

    fun isBeta(): Boolean {
        return this == BETA_RELEASE || this == BETA_RELEASEA
    }

}

@Keep
data class GithubRelease(
    val assets: List<Asset>?,
    val body: String,
    @SerializedName("prerelease")
    val isPreRelease: Boolean,
) {
    fun gitReleaseToAppReleaseInfo(): List<AppReleaseInfo> {
        assets ?: throw NoStackTraceException("获取新版本出错")
        return assets
            .filter { it.isValid }
            .map { it.assetToAppReleaseInfo(isPreRelease, body) }
    }
}

@Keep
data class Asset(
    @SerializedName("browser_download_url")
    val apkUrl: String,
    @SerializedName("content_type")
    val contentType: String,
    @SerializedName("created_at")
    val createdAt: String,
    @SerializedName("download_count")
    val downloadCount: Int,
    val id: Int,
    val name: String,
    val state: String,
    val url: String
) {
    val isValid: Boolean
        get() = (state == "uploaded") && (
            contentType == "application/vnd.android.package-archive" ||
                (contentType == "application/octet-stream" && name.endsWith(".apk", ignoreCase = true))
            )

    fun assetToAppReleaseInfo(preRelease: Boolean, note: String): AppReleaseInfo {
        val instant = Instant.parse(createdAt)
        val timestamp: Long = instant.toEpochMilli()

        val appVariant = when {
            preRelease && name.contains("releaseA") -> AppVariant.BETA_RELEASEA
            preRelease && name.contains("release") -> AppVariant.BETA_RELEASE
            else -> AppVariant.OFFICIAL
        }

        return AppReleaseInfo(appVariant, timestamp, note, name, apkUrl, url)
    }
}
