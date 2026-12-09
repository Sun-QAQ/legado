package io.legado.app.web.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class AssetsWebMimeTypeTest {

    @Test
    fun `静态资源 MIME 类型正确映射字体图片与脚本`() {
        assertEquals("text/html", AssetsWeb.resolveMimeType("web/index.html"))
        assertEquals("text/javascript", AssetsWeb.resolveMimeType("web/vue/assets/app.js"))
        assertEquals("text/css", AssetsWeb.resolveMimeType("web/vue/assets/app.css"))
        assertEquals("application/json", AssetsWeb.resolveMimeType("web/manifest.json"))
        assertEquals("image/png", AssetsWeb.resolveMimeType("web/icon.png"))
        assertEquals("image/svg+xml", AssetsWeb.resolveMimeType("web/logo.svg"))
        assertEquals("font/woff", AssetsWeb.resolveMimeType("web/vue/assets/iconfont.woff"))
        assertEquals("font/woff2", AssetsWeb.resolveMimeType("web/vue/assets/iconfont.woff2"))
        assertEquals("font/ttf", AssetsWeb.resolveMimeType("web/vue/assets/popfont.ttf"))
        assertEquals("application/octet-stream", AssetsWeb.resolveMimeType("web/README"))
    }
}
