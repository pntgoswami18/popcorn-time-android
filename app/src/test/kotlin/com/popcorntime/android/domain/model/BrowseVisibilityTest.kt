package com.popcorntime.android.domain.model

import com.popcorntime.android.testutil.testMovie
import com.popcorntime.android.testutil.testShow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseVisibilityTest {

    private val watched = setOf("tt1")

    @Test
    fun `hide removes watched titles only`() {
        val rule = BrowseVisibility(watched, WatchedDisplay.HIDE)
        assertFalse(rule.allows(testMovie("tt1")))
        assertFalse(rule.allows(testShow("tt1")))
        assertTrue(rule.allows(testMovie("tt2")))
        assertTrue(rule.allows(testShow("tt2")))
        assertEquals(emptySet<String>(), rule.fadedIds)
    }

    @Test
    fun `fade keeps watched titles and dims them`() {
        val rule = BrowseVisibility(watched, WatchedDisplay.FADE)
        assertTrue(rule.allows(testMovie("tt1")))
        assertEquals(watched, rule.fadedIds)
    }

    @Test
    fun `show normally neither hides nor dims`() {
        val rule = BrowseVisibility(watched, WatchedDisplay.SHOW)
        assertTrue(rule.allows(testMovie("tt1")))
        assertEquals(emptySet<String>(), rule.fadedIds)
    }

    private fun allowsRated(certification: String, max: ContentRating?) =
        BrowseVisibility(maxContentRating = max).allows(testMovie("tt1", certification = certification))

    @Test
    fun `the age limit is inclusive`() {
        assertTrue(allowsRated("PG", ContentRating.PG_13))
        assertTrue(allowsRated("PG-13", ContentRating.PG_13))
        assertFalse(allowsRated("R", ContentRating.PG_13))
    }

    @Test
    fun `movies of unknown rating are hidden only while a limit is set`() {
        listOf("", "NR", "TV-MA").forEach {
            assertFalse(it, allowsRated(it, ContentRating.PG_13))
            assertTrue(it, allowsRated(it, null))
        }
    }

    @Test
    fun `the minimum rating is inclusive and drops unrated titles`() {
        val rule = BrowseVisibility(minimumRating = 7)
        assertTrue(rule.allows(testMovie("tt1", rating = 7.0)))
        assertTrue(rule.allows(testShow("tt1", rating = 7.0)))
        assertFalse(rule.allows(testMovie("tt1", rating = 6.9)))
        assertFalse(rule.allows(testShow("tt1", rating = 0.0)))
        assertTrue(BrowseVisibility(minimumRating = 0).allows(testShow("tt1", rating = 0.0)))
    }

    @Test
    fun `the age limit does not touch shows`() {
        assertTrue(BrowseVisibility(maxContentRating = ContentRating.G).allows(testShow("tt1")))
    }

    @Test
    fun `jackett movies have no rating to filter on but still obey the age limit`() {
        val movie = testMovie("jackett:abc", rating = 0.0, certification = "")
        assertTrue(BrowseVisibility(minimumRating = 9).allows(movie))
        assertFalse(BrowseVisibility(maxContentRating = ContentRating.PG_13).allows(movie))
    }
}
