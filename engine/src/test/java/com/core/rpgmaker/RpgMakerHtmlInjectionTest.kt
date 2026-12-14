package com.core.rpgmaker

import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RpgMakerHtmlInjectionTest {
    /**
     * 分开断言两段文本的出现与先后：只写 `indexOf(a) < indexOf(b)` 时，任一缺失（-1）
     * 都可能让断言误判通过，而「注入段丢了」正是这些用例要守的静默失败。
     */
    private fun assertOrder(html: String, first: String, second: String, message: String) {
        val firstAt = html.indexOf(first)
        val secondAt = html.indexOf(second)
        assertTrue("缺少 `$first`", firstAt >= 0)
        assertTrue("缺少 `$second`", secondAt >= 0)
        assertTrue(message, firstAt < secondAt)
    }

    @Test
    fun injectsCompatibilityHookAndModResourcesBeforeBody() {
        val html = "<html><head></head><body><canvas></canvas></body></html>"
        val result = String(
            buildInjectedHtml(
                html,
                "window.compat=true;".toByteArray(),
                "<script src='/__tyranor__/mod.js'></script>",
                beforeBody = true,
            ),
            StandardCharsets.UTF_8,
        )

        assertOrder(result, "window.compat=true", "/__tyranor__/mod.js", "内联 hook 必须先于 mod 外链")
        assertOrder(result, "/__tyranor__/mod.js", "</body>", "mod 外链必须在 </body> 之前")
    }

    @Test
    fun leavesDocumentUnchangedWhenNoInjectionIsConfigured() {
        val html = "<html><body>game</body></html>"
        assertEquals(html, String(buildInjectedHtml(html, ByteArray(0), "", true)))
    }

    @Test
    fun earlyHookLandsInHeadBeforeLateHookInBody() {
        // v1/v2 的 NW.js polyfill（earlyHook）必须先于游戏脚本（</body> 前的 lateHook）执行
        val html = "<html><head><title>t</title></head><body><canvas></canvas></body></html>"
        val result = String(
            buildInjectedHtmlTwoPhase(
                html,
                "window.__early=1;".toByteArray(),
                "window.__late=1;".toByteArray(),
                "",
            ),
            StandardCharsets.UTF_8,
        )

        assertOrder(result, "window.__early=1;", "</head>", "early hook 必须落在 </head> 之前")
        assertOrder(result, "</head>", "window.__late=1;", "late hook 必须在 </head> 之后")
        assertOrder(result, "window.__late=1;", "</body>", "late hook 必须在 </body> 之前")
    }

    @Test
    fun lateHookAppendsAtEndWhenBodyMarkerMissing() {
        // 页面无 </body>（压缩/精简 HTML）时 late 段必须尾插，
        // 保证兼容层（early，含外链与内联两种形态）仍先于引擎 hook（late）执行
        val html = "<html><head></head><canvas></canvas>"
        val result = String(
            buildInjectedHtmlTwoPhase(
                html,
                "window.__early=1;".toByteArray(),
                "window.__late=1;".toByteArray(),
                "",
                earlyHtml = "<script src='/__tyranor__/polyfill.js'></script>",
            ),
            StandardCharsets.UTF_8,
        )

        assertOrder(result, "/__tyranor__/polyfill.js", "window.__early=1;", "外链兼容层先于内联兼容层")
        assertOrder(result, "window.__early=1;", "window.__late=1;", "内联兼容层先于 late hook")
        assertTrue("late 段必须尾插（页面没有 </body>）", result.trimEnd().endsWith("</script>"))
        val lateAt = result.lastIndexOf("window.__late=1;")
        val headAt = result.lastIndexOf("</head>")
        assertTrue("late hook 必须存在", lateAt >= 0)
        assertTrue("页面没有 </head> 时也允许尾插（此处有）", headAt < 0 || lateAt > headAt)
    }

    @Test
    fun externalEarlyScriptsLandInHeadInOrderBeforeLateHook() {
        // v1/v2 的兼容层改为外链脚本：顺序必须保持 a → b → late，
        // 且全部早于 </head>（否则游戏脚本会先跑，兼容层失效）
        val html = "<html><head></head><body><canvas></canvas></body></html>"
        val result = String(
            buildInjectedHtmlTwoPhase(
                html,
                ByteArray(0),
                "window.__late=1;".toByteArray(),
                "",
                earlyHtml = "<script src='/__tyranor__/a.js'></script><script src='/__tyranor__/b.js'></script>",
            ),
            StandardCharsets.UTF_8,
        )

        assertOrder(result, "/__tyranor__/a.js", "/__tyranor__/b.js", "外链脚本必须按注册顺序出现")
        assertOrder(result, "/__tyranor__/b.js", "</head>", "外链脚本必须在 </head> 之前")
        assertOrder(result, "</head>", "window.__late=1;", "late hook 仍在 body 内")
    }

    /**
     * 回归：注入 URL 必须能被服务器按 internalResources 的键解析。
     *
     * 资源键本身已含 `__tyranor__/` 前缀，宿主拼 `<script src>` 时只能补前导 `/`。
     * 曾把模板写成 `'/__tyranor__/$key'`，拼出 `/__tyranor__/__tyranor__/nwjs_polyfill.js`
     * → 服务器查不到键、磁盘也没有该文件 → 三个兼容层脚本全部 404（v1/v2 会话失去兼容层）。
     */
    @Test
    fun internalResourceUrlMatchesServerLookupKey() {
        val key = "__tyranor__/nwjs_polyfill.js"
        val url = internalResourceUrl(key)
        assertEquals("/$key", url)
        // 服务器把请求 URI 去掉前导 '/' 后作为 internalResources 的键
        assertEquals(key, url.trimStart('/'))
        // 不允许出现双前缀
        assertTrue("不得重复拼接 __tyranor__ 前缀", !url.contains("__tyranor__/__tyranor__"))
    }

    @Test
    fun rangeParsingCoversStandardSuffixMultiAndMalformed() {
        // bytes=0- → 全量 206
        val full = parseRangeHeader("bytes=0-", 1000L)!!
        assertTrue(full.partial && full.start == 0L && full.end == 999L)
        // bytes=0-99 → 前 100 字节
        val head = parseRangeHeader("bytes=0-99", 1000L)!!
        assertTrue(head.partial && head.start == 0L && head.end == 99L)
        // 后缀 bytes=-500 → 末尾 500 字节（此前被错误解析为开头 501 字节）
        val tail = parseRangeHeader("bytes=-500", 1000L)!!
        assertTrue(tail.partial && tail.start == 500L && tail.end == 999L)
        // 后缀超出文件长度 → 仍为 206 全量
        val tailOver = parseRangeHeader("bytes=-5000", 1000L)!!
        assertTrue(tailOver.partial && tailOver.start == 0L && tailOver.end == 999L)
        // 多段 Range 不支持：返回 null 让调用方按全量 200 响应（单段 206 会是非法响应）
        assertTrue(parseRangeHeader("bytes=0-1,4-5", 1000L) == null)
        // 越界起点回退全量 200（避免 Content-Length: 0 卡死媒体）
        val over = parseRangeHeader("bytes=999999-", 1000L)!!
        assertTrue(!over.partial && over.start == 0L && over.end == 999L)
        // 畸形输入回退全量 200
        val bad = parseRangeHeader("bytes=abc", 1000L)!!
        assertTrue(!bad.partial && bad.start == 0L && bad.end == 999L)
        // end 超文件长度截断到末尾
        val endOver = parseRangeHeader("bytes=0-99999", 1000L)!!
        assertTrue(endOver.partial && endOver.end == 999L)
        // 无 Range 头 → null（调用方按全量 200 处理）
        assertTrue(parseRangeHeader(null, 1000L) == null)
    }

    @Test
    fun lenientUriDecodeKeepsLiteralPercentAndMultibyteSequences() {
        // 非法 % 序列保留原字符，合法 %XX 序列按字节解码后整体以 UTF-8 组装
        //（多字节序列不得解成 Latin-1 乱码）
        assertEquals("黑白_128%.png", decodeUriLenient("%E9%BB%91%E7%99%BD_128%.png"))
        assertEquals("plain.png", decodeUriLenient("plain.png"))
        assertEquals("trailing%.png", decodeUriLenient("trailing%.png"))
        assertEquals("bad%2z.png", decodeUriLenient("bad%2z.png"))
    }

    /**
     * 回归：标记定位不能靠「先 lowercase 再取下标」。
     *
     * `String.lowercase()` 会改变长度（`İ` U+0130 折成 `i` + 组合点，2 个 char），
     * 用折叠后的下标去切原文，标记之前只要有这类字符，注入块就会被插进 `</head`
     * 内部（页面结构破坏、兼容层不执行），而且没有任何异常。
     */
    @Test
    fun markerIsLocatedCaseInsensitivelyWithoutShiftingTheIndex() {
        val html = "<html><head><title>İstanbul</title></head><body><canvas></canvas></body></html>"
        val early = String(
            buildInjectedHtml(html, "window.__early=1;".toByteArray(), "", beforeBody = false),
            StandardCharsets.UTF_8,
        )
        assertTrue("标题必须原样保留", early.contains("<title>İstanbul</title>"))
        assertTrue("注入块必须紧贴在 </head> 之前", early.contains("</script>\n</head>"))
        assertTrue("</head> 不能被切开", early.contains("</head><body>"))

        // late 段同理：正文里出现折叠会变长的字符时，仍要插在 </body> 之前
        val late = String(
            buildInjectedHtmlTwoPhase(
                "<html><head></head><body><p>İstanbul</p></body></html>",
                ByteArray(0),
                "window.__late=1;".toByteArray(),
                "",
                earlyHtml = "<script src='/__tyranor__/polyfill.js'></script>",
            ),
            StandardCharsets.UTF_8,
        )
        assertTrue("正文必须原样保留", late.contains("<p>İstanbul</p>"))
        assertTrue("late 段必须紧贴在 </body> 之前", late.contains("</script>\n</body>"))
    }

    /** 标记大小写不同也要命中（此前靠 lowercase 顺带支持，替换实现后必须仍然成立）。 */
    @Test
    fun markerMatchStaysCaseInsensitive() {
        val result = String(
            buildInjectedHtml("<html><HEAD></HEAD><body>x</body></html>", "window.__e=1;".toByteArray(), "", beforeBody = false),
            StandardCharsets.UTF_8,
        )
        val scriptAt = result.indexOf("window.__e=1;")
        val headAt = result.indexOf("</HEAD>")
        // 分开断言：只写 `scriptAt < headAt` 时，脚本没注入（-1）也会通过。
        assertTrue("脚本必须被注入", scriptAt >= 0)
        assertTrue("大写标记必须保留", headAt >= 0)
        assertTrue("脚本必须在大写标记之前", scriptAt < headAt)
    }
}
