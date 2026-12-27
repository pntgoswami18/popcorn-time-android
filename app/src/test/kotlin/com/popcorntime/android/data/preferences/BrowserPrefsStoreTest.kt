package com.popcorntime.android.data.preferences

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import com.popcorntime.android.domain.model.ContentRating
import com.popcorntime.android.domain.model.WatchedDisplay
import com.popcorntime.android.testutil.InMemoryPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowserPrefsStoreTest {

    @Test
    fun `legacy hide flags are read per catalogue`() = runTest {
        val store = BrowserPrefsStore(
            InMemoryPreferences(preferencesOf(booleanPreferencesKey("hide_watched_movies") to true))
        )
        assertEquals(WatchedDisplay.HIDE, store.watchedDisplayMovies.first())
        assertEquals(WatchedDisplay.FADE, store.watchedDisplayShows.first())
    }

    @Test
    fun `a new choice replaces the legacy flag`() = runTest {
        val legacyKey = booleanPreferencesKey("hide_watched_shows")
        val prefs = InMemoryPreferences(preferencesOf(legacyKey to true))
        val store = BrowserPrefsStore(prefs)

        store.setWatchedDisplayShows(WatchedDisplay.SHOW)

        assertEquals(WatchedDisplay.SHOW, store.watchedDisplayShows.first())
        assertNull(prefs.data.first()[legacyKey])
    }

    @Test
    fun `the age limit can be set and cleared`() = runTest {
        val store = BrowserPrefsStore(InMemoryPreferences())
        assertNull(store.maxContentRating.first())
        store.setMaxContentRating(ContentRating.PG_13)
        assertEquals(ContentRating.PG_13, store.maxContentRating.first())
        store.setMaxContentRating(null)
        assertNull(store.maxContentRating.first())
    }
}
