package com.popcorntime.android.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContentRatingTest {

    @Test
    fun `every label parses back to its rating`() {
        ContentRating.entries.forEach { assertEquals(it, ContentRating.parse(it.label)) }
    }

    @Test
    fun `case and separators do not matter`() {
        assertEquals(ContentRating.PG_13, ContentRating.parse(" pg 13 "))
        assertEquals(ContentRating.NC_17, ContentRating.parse("nc-17"))
    }

    @Test
    fun `values off the scale are unknown`() {
        listOf(null, "", "NR", "Not Rated", "Unrated", "TV-MA", "18").forEach {
            assertNull("$it", ContentRating.parse(it))
        }
    }
}
