package com.popcorntime.android.data.subtitles

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleStyleStoreTest {

    private class FakeDataStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    private val dataStore = FakeDataStore()
    private val store = SubtitleStyleStore(dataStore)

    @Test
    fun `nothing saved is not the same as the default style`() = runTest {
        assertNull(store.observeStyle().first())
        store.saveStyle(SubtitleStyle())
        assertEquals(SubtitleStyle(), store.observeStyle().first())
    }

    @Test
    fun `every field survives a round trip`() = runTest {
        val style = SubtitleStyle(1.5f, 1, 2, SubtitleFont.SERIF, bold = true, edge = SubtitleEdge.OUTLINE)
        store.saveStyle(style)
        assertEquals(style, store.observeStyle().first())
    }

    @Test
    fun `values stored before the new fields existed still load`() = runTest {
        dataStore.edit {
            it[floatPreferencesKey("font_size_multiplier")] = 1.25f
            it[intPreferencesKey("font_color")] = 7
            it[intPreferencesKey("background_color")] = 8
        }
        assertEquals(SubtitleStyle(1.25f, 7, 8), store.observeStyle().first())
    }

    @Test
    fun `unknown names fall back to the defaults`() = runTest {
        dataStore.edit {
            it[stringPreferencesKey("font_family")] = "COMIC"
            it[stringPreferencesKey("edge_type")] = "GLOW"
        }
        assertEquals(SubtitleStyle(), store.observeStyle().first())
    }
}
