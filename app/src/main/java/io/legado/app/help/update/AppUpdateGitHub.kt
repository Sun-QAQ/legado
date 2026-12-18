package io.legado.app.help.update

import android.os.Build
import androidx.annotation.Keep
import io.legado.app.constant.AppConst
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.http.newCallResponse
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.text
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.CoroutineScope

@Keep
@Suppress("unused")
object AppUpdateGitHub : AppUpdate.AppUpdateInterface {

    private suspend fun getLatestRelease(): List<AppReleaseInfo> {
        val lastReleaseUrl = "https://api.github.com/repos/Sun-QAQ/legadoS/releases/latest"
        val res = okHttpClient.newCallResponse {
            url(lastReleaseUrl)
        }
        if (!res.isSuccessful) {
            throw NoStackTraceException("获取新版本出错(${res.code})")
        }
        val body = res.body.text()
        if (body.isBlank()) {
            throw NoStackTraceException("获取新版本出错")
        }
        return GSON.fromJsonObject<GithubRelease>(body)
            .getOrElse {
                throw NoStackTraceException("获取新版本出错 " + it.localizedMessage)
            }
            .gitReleaseToAppReleaseInfo()
            .sortedByDescending { it.createdAt }
    }

    internal fun selectUpdate(
        releases: List<AppReleaseInfo>,
        currentVersionName: String,
        supportedAbis: List<String>
    ): AppUpdate.UpdateInfo {
        val newerReleases = releases
            .filter { it.name.startsWith("legado_app_") && it.name.endsWith(".apk") }
            .filter { it.versionName.isNotBlank() && it.versionName > currentVersionName }

        if (newerReleases.isEmpty()) {
            throw NoStackTraceException("已是最新版本")
        }

        val latestVersion = newerReleases.maxOf { it.versionName }
        val candidates = newerReleases.filter { it.versionName == latestVersion }
        val selected = selectBestAbiRelease(candidates, supportedAbis)
            ?: throw NoStackTraceException("未找到适配当前设备的安装包")

        return AppUpdate.UpdateInfo(
            selected.versionName,
            selected.note,
            selected.downloadUrl,
            selected.name
        )
    }

    private fun selectBestAbiRelease(
        candidates: List<AppReleaseInfo>,
        supportedAbis: List<String>
    ): AppReleaseInfo? {
        // 1. 优先匹配设备首选架构对应的专用包
        val primaryAbi = supportedAbis.firstOrNull()
        if (primaryAbi != null) {
            candidates.firstOrNull { it.abi == primaryAbi }?.let { return it }
        }
        // 2. 其次回退到通用包（universal），兼顾 x86/x86_64 模拟器及未单独构建的架构
        candidates.firstOrNull { it.abi == null }?.let { return it }
        // 3. 最后按设备支持的其余架构顺序尝试兼容包（例如 64 位设备回退至 armeabi-v7a）
        for (abi in supportedAbis.drop(1)) {
            candidates.firstOrNull { it.abi == abi }?.let { return it }
        }
        return null
    }

    override fun check(
        scope: CoroutineScope,
    ): Coroutine<AppUpdate.UpdateInfo> {
        return Coroutine.async(scope) {
            selectUpdate(
                releases = getLatestRelease(),
                currentVersionName = AppConst.appInfo.versionName,
                supportedAbis = Build.SUPPORTED_ABIS.toList()
            )
        }.timeout(10000)
    }
}
