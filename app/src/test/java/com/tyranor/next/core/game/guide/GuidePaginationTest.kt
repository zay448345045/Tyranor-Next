package com.tyranor.next.core.game.guide

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class GuidePaginationTest {
    @Test
    fun collectsAllPagesInOrderAndEncodesTheOpaqueCursor() {
        val url = "https://example.test/list?limit=20"
        val pages = listOf(
            JSONObject("""{"items":[{"id":"1"}],"next_cursor":"cur_a&b"}"""),
            JSONObject("""{"items":[{"id":"2"}]}"""),
        )
        val requests = mutableListOf<String>()
        val result = fetchPages(url) { next ->
            requests += next
            GuideResult.Success(pages[requests.lastIndex])
        } as GuideResult.Success
        assertEquals(listOf(url, "$url&cursor=cur_a%26b"), requests)
        assertEquals(listOf("1", "2"), result.value.getJSONArray("items").objects().map { it.getString("id") })
        assertEquals(false, result.value.hasMorePages())
    }

    @Test
    fun failureOrRepeatedCursorNeverProducesACompleteResponse() {
        val url = "https://example.test/list?limit=20"
        val page = JSONObject("""{"items":[{"id":"1"}],"next_cursor":"cur_a"}""")
        val failure = GuideResult.Failure(GuideErrorCode.RATE_LIMITED)
        assertEquals(failure, fetchPages(url) { if (it == url) GuideResult.Success(page) else failure })
        assertEquals(GuideResult.Failure(GuideErrorCode.NETWORK), fetchPages(url) { GuideResult.Success(page) })
    }
}
