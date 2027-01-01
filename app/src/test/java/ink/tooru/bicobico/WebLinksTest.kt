package ink.tooru.bicobico.content

import org.junit.Assert.*
import org.junit.Test

class WebLinksTest {
    @Test fun tapOpensInternalTargetsImmediatelyAndOnlyPromptsForExternalPages() = kotlinx.coroutines.runBlocking {
        val actions = mutableListOf<String>()
        val links = webLinks("space.bilibili.com/123 www.bilibili.com/video/av42 b23.tv/abc example.org")
        for (link in links) {
            link.follow({ actions.add("space:$it") }, { actions.add("video:${it.aid}") },
                { actions.add("menu") }) { "https://www.bilibili.com/video/av99" }
        }
        assertEquals(listOf("space:123","video:42","video:99","menu"),actions)
    }

    @Test fun videoDescriptionRoutesEachCreatorLinkToItsOwnSpace() = kotlinx.coroutines.runBlocking {
        // BV1J1SuzTEdT has two profile links on consecutive lines.
        val description = "鸡哥咕咕der：https://space.bilibili.com/3411466\n村头卡师傅：https://space.bilibili.com/2789543"
        val targets = webLinks(description).map { link ->
            biliDestination(link.url) { error("Direct profile links need no redirect") }
        }
        assertEquals(listOf(BiliDestination.Creator(3411466), BiliDestination.Creator(2789543)), targets)
    }

    @Test fun videoLinksSelectTheRequestedPart() = kotlinx.coroutines.runBlocking {
        val url = webLinks("www.bilibili.com/video/BV1xx411c7mD/?p=2&share_source=copy").single().url
        val clip = (biliDestination(url) as BiliDestination.Video).clip
        assertEquals("BV1xx411c7mD",clip.bvid)
        assertTrue(clip.explicitPart)
        val detail = ink.tooru.bicobico.data.ordinaryDetail(clip,org.json.JSONObject(
            """{"bvid":"BV1xx411c7mD","cid":12,"pages":[{"cid":12},{"cid":35}]}"""))
        assertEquals(35L,detail.clip.cid)
        val av = (biliDestination("https://m.bilibili.com/video/av123") as BiliDestination.Video).clip
        assertEquals(123L,av.aid)
        assertFalse(av.explicitPart)
    }

    @Test fun shortLinksResolveToInAppDestinations() = kotlinx.coroutines.runBlocking {
        val space = biliDestination("http://b23.tv/abc") {
            assertEquals("https://b23.tv/abc",it.toString())
            "https://space.bilibili.com/123/video?from=share"
        }
        assertEquals(BiliDestination.Creator(123),space)
        assertEquals(space,biliDestination("https://m.bilibili.com/space/123"))
        val video = biliDestination("https://b23.tv/abc") { "//www.bilibili.com/video/av42" }
        assertEquals(42L,(video as BiliDestination.Video).clip.aid)
        assertNull(biliDestination("https://b23.tv/abc") { "/abc" })
    }

    @Test fun unrelatedOrInvalidLinksStayExternal() = kotlinx.coroutines.runBlocking {
        for (url in listOf("https://space.bilibili.com.example.org/123","https://example.org/video/av42",
            "https://www.bilibili.com/video/av0","https://www.bilibili.com/read/cv1",
            "https://space.bilibili.com/123abc","https://b23.tv.example.org/foo")) {
            assertNull(biliDestination(url) { error("unexpected network request") })
        }
    }

    @Test fun shareUsesCommentTitlesAndPreservesSurroundingText() = kotlinx.coroutines.runBlocking {
        val calls = mutableListOf<String>()
        val text = commentCardText("看 b23.tv/abc，example.org！\nexample.org 或 example.net。",
            mapOf("https://b23.tv/abc" to "视频标题")) { url ->
            calls.add(url)
            if (url == "https://example.org") " 网页标题 " else null
        }
        assertEquals("看 视频标题，网页标题！\n网页标题 或 example.net。", text)
        assertEquals(listOf("https://example.org", "https://example.net"), calls)
    }

    @Test fun displayedTitleNeverReplacesOriginalAddress() {
        val raw = "b23.tv/AbCd?a=1&b=%2F#part"
        val link = webLinks(raw).single()
        assertEquals("视频标题",link.label(" 视频标题 "))
        assertEquals(raw,link.label(null))
        assertEquals(raw,link.label(" "))
        assertEquals(raw,link.original)
        assertEquals("https://$raw",link.url)
    }

    @Test fun readsTitlesWithoutSubstitutingRedirects() {
        val url = "https://b23.tv/abc"
        val content = org.json.JSONObject("""{"message":"$url","jump_url":{"$url":{"title":"示例视频","jump_url":"https://example.com"}}}""")
        val data = org.json.JSONObject().put("replies",org.json.JSONArray().put(org.json.JSONObject().put("content",content)))
        val comment = ink.tooru.bicobico.data.commentPage(data,1).items.single()
        assertEquals("示例视频",comment.linkTitles[url])
        assertEquals(url,comment.message)
        val video = ink.tooru.bicobico.data.video(content.put("bvid","BV123").put("desc",url))!!
        assertEquals("示例视频",video.linkTitles[url])
    }

    @Test fun pageTitleIsOptional() {
        assertEquals("视频 标题",htmlTitle("<TITLE lang='zh'> 视频\n标题 </TITLE>"))
        assertNull(htmlTitle("<title>  </title>"))
        assertNull(htmlTitle("<html>无标题</html>"))
    }

    @Test fun excludesPrivatePreviewDestinations() {
        for (ip in listOf("127.0.0.1","10.1.2.3","169.254.1.2","192.168.0.1","100.64.0.1","::1","fd00::1")) {
            assertFalse(publicAddress(java.net.InetAddress.getByName(ip)))
        }
        assertTrue(publicAddress(java.net.InetAddress.getByName("1.1.1.1")))
    }

    @Test fun preservesSourceRangesAndFullTargets() {
        val body = "看这里：https://b23.tv/AbC，或 www.example.com/a?t=01:23&v=2#part。\nbilibili.com"
        val links = webLinks(body)
        assertEquals(listOf("https://b23.tv/AbC","www.example.com/a?t=01:23&v=2#part","bilibili.com"),
            links.map { body.substring(it.range) })
        assertEquals("https://www.example.com/a?t=01:23&v=2#part",links[1].url)
    }

    @Test fun handlesBracketsAndRepeatedLinks() {
        val url = "http://example.org:8080/wiki/Foo_(bar)"
        assertEquals(listOf(url,url),webLinks("($url), $url!").map { it.url })
    }

    @Test fun leavesAdjacentEmotesOutsideTheLink() {
        val body = "地址:https://b23.tv/abc[点赞] 01:23"
        assertEquals("https://b23.tv/abc",body.substring(webLinks(body).single().range))
    }

    @Test fun skipsOtherSchemesEmailsAndTimestamps() {
        assertTrue(webLinks("ftp://example.org a@b23.tv 01:23 [点赞] 1.2.3").isEmpty())
    }
}
