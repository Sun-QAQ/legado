package io.legado.app.help.update

import io.legado.app.exception.NoStackTraceException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AppReleaseInfoTest {

    private fun releaseOf(fileName: String, createdAt: Long = 0L): AppReleaseInfo {
        return AppReleaseInfo(
            appVariant = AppVariant.OFFICIAL,
            createdAt = createdAt,
            note = "更新说明",
            name = fileName,
            downloadUrl = "https://github.com/Sun-QAQ/legadoS/releases/download/3.26.121818/$fileName",
            assetUrl = ""
        )
    }

    @Test
    fun apkVersionDoesNotIncludeFileExtension() {
        val release = AppReleaseInfo(
            AppVariant.OFFICIAL,
            0,
            "更新说明",
            "legado_app_3.26.092418.apk",
            "https://github.com/Sun-QAQ/legadoS/releases/download/v3.26.092418/legado_app_3.26.092418.apk",
            ""
        )

        assertNull(release.abi)
        assertEquals("3.26.092418", release.versionName)
        assertFalse(release.versionName > "3.26.092418")
        assertFalse(release.versionName > "3.26.092418debug")
        assertTrue(release.versionName > "3.26.092317debug")
    }

    @Test
    fun parseAbiSpecificApkNames() {
        val arm64 = releaseOf("legado_app_arm64-v8a_3.26.121818.apk")
        assertEquals("arm64-v8a", arm64.abi)
        assertEquals("3.26.121818", arm64.versionName)

        val armv7 = releaseOf("legado_app_armeabi-v7a_3.26.121818.apk")
        assertEquals("armeabi-v7a", armv7.abi)
        assertEquals("3.26.121818", armv7.versionName)

        val x8664 = releaseOf("legado_app_x86_64_3.26.121818.apk")
        assertEquals("x86_64", x8664.abi)
        assertEquals("3.26.121818", x8664.versionName)

        val universal = releaseOf("legado_app_3.26.121818.apk")
        assertNull(universal.abi)
        assertEquals("3.26.121818", universal.versionName)
    }

    @Test
    fun selectUpdateMatchesDevicePrimaryAbi() {
        val releases = listOf(
            releaseOf("legado_app_3.26.121818.apk", createdAt = 3L),
            releaseOf("legado_app_armeabi-v7a_3.26.121818.apk", createdAt = 2L),
            releaseOf("legado_app_arm64-v8a_3.26.121818.apk", createdAt = 1L)
        )

        val arm64Update = AppUpdateGitHub.selectUpdate(
            releases = releases,
            currentVersionName = "3.0.0debug",
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a", "armeabi")
        )
        assertEquals("3.26.121818", arm64Update.tagName)
        assertEquals("legado_app_arm64-v8a_3.26.121818.apk", arm64Update.fileName)

        val armv7Update = AppUpdateGitHub.selectUpdate(
            releases = releases,
            currentVersionName = "3.0.0debug",
            supportedAbis = listOf("armeabi-v7a", "armeabi")
        )
        assertEquals("3.26.121818", armv7Update.tagName)
        assertEquals("legado_app_armeabi-v7a_3.26.121818.apk", armv7Update.fileName)
    }

    @Test
    fun selectUpdateFallsBackToUniversalForX86Emulator() {
        val releases = listOf(
            releaseOf("legado_app_arm64-v8a_3.26.121818.apk", createdAt = 3L),
            releaseOf("legado_app_armeabi-v7a_3.26.121818.apk", createdAt = 2L),
            releaseOf("legado_app_3.26.121818.apk", createdAt = 1L)
        )

        val emulatorUpdate = AppUpdateGitHub.selectUpdate(
            releases = releases,
            currentVersionName = "3.0.0debug",
            supportedAbis = listOf("x86_64", "x86", "arm64-v8a", "armeabi-v7a")
        )
        assertEquals("3.26.121818", emulatorUpdate.tagName)
        assertEquals("legado_app_3.26.121818.apk", emulatorUpdate.fileName)
    }

    @Test
    fun selectUpdateFallsBackToSecondaryAbiWhenNoUniversal() {
        val releases = listOf(
            releaseOf("legado_app_armeabi-v7a_3.26.121818.apk", createdAt = 1L)
        )

        val update = AppUpdateGitHub.selectUpdate(
            releases = releases,
            currentVersionName = "3.0.0debug",
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a")
        )
        assertEquals("legado_app_armeabi-v7a_3.26.121818.apk", update.fileName)
    }

    @Test
    fun selectUpdateReportsUpToDateWhenVersionNotNewer() {
        val releases = listOf(
            releaseOf("legado_app_arm64-v8a_3.26.121818.apk"),
            releaseOf("legado_app_armeabi-v7a_3.26.121818.apk"),
            releaseOf("legado_app_3.26.121818.apk")
        )

        try {
            AppUpdateGitHub.selectUpdate(
                releases = releases,
                currentVersionName = "3.26.121818",
                supportedAbis = listOf("arm64-v8a", "armeabi-v7a")
            )
            fail("预期应抛出已是最新版本异常")
        } catch (e: NoStackTraceException) {
            assertEquals("已是最新版本", e.message)
        }
    }

    @Test
    fun selectUpdateRejectsIncompatibleAbiOnlyRelease() {
        val releases = listOf(
            releaseOf("legado_app_arm64-v8a_3.26.121818.apk")
        )

        try {
            AppUpdateGitHub.selectUpdate(
                releases = releases,
                currentVersionName = "3.0.0debug",
                supportedAbis = listOf("armeabi-v7a", "armeabi")
            )
            fail("预期应抛出无适配架构包异常")
        } catch (e: NoStackTraceException) {
            assertEquals("未找到适配当前设备的安装包", e.message)
        }
    }
}
