package com.popcorntime.android.ui.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.popcorntime.android.data.subtitles.OsAuthService
import com.popcorntime.android.data.subtitles.OsTokenStore
import com.popcorntime.android.data.subtitles.SubtitleStyleStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SubtitleSettingsViewModelTest {

    /** Writes only finish once [gate] opens. */
    private class SlowDataStore : DataStore<Preferences> {
        val gate = CompletableDeferred<Unit>()
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            gate.await()
            return transform(data.value).also { data.value = it }
        }
    }

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `languages picked before the first write finishes are all kept`() = runTest {
        val dataStore = SlowDataStore()
        val tokenStore = OsTokenStore(dataStore)
        val viewModel = SubtitleSettingsViewModel(
            OsAuthService(HttpClient(MockEngine { respondOk() }), tokenStore),
            tokenStore,
            SubtitleStyleStore(SlowDataStore()),
        )
        for (code in listOf("fr", "de")) {
            viewModel.saveLanguages(viewModel.uiState.value.preferredLanguages + code)
        }
        assertEquals(listOf("en", "fr", "de"), viewModel.uiState.value.preferredLanguages)
        dataStore.gate.complete(Unit)
        assertEquals(listOf("en", "fr", "de"), tokenStore.getPreferredLanguages())
    }
}
