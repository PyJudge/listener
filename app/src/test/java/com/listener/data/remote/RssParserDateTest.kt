package com.listener.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class RssParserDateTest {

    // 2024-10-02T10:00:00Z
    private val expected = 1727863200000L

    @Test
    fun `RFC 2822 with numeric offset`() {
        assertEquals(expected, RssParser.parseDate("Wed, 02 Oct 2024 10:00:00 +0000"))
    }

    @Test
    fun `RFC 2822 with zone name falls back to second pattern`() {
        assertEquals(expected, RssParser.parseDate("Wed, 02 Oct 2024 10:00:00 GMT"))
    }

    @Test
    fun `single digit day and wrong weekday still parse`() {
        assertEquals(expected, RssParser.parseDate("Mon, 2 Oct 2024 10:00:00 +0000"))
    }

    @Test
    fun `ISO 8601 parses`() {
        assertEquals(expected, RssParser.parseDate("2024-10-02T10:00:00Z"))
        assertEquals(expected, RssParser.parseDate("2024-10-02T12:00:00+02:00"))
    }

    @Test
    fun `unparsable or missing date returns unknown instead of now`() {
        assertEquals(RssParser.UNKNOWN_PUB_DATE, RssParser.parseDate("not a date"))
        assertEquals(RssParser.UNKNOWN_PUB_DATE, RssParser.parseDate(null))
        assertEquals(RssParser.UNKNOWN_PUB_DATE, RssParser.parseDate("  "))
    }
}
