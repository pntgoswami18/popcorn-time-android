package com.popcorntime.android.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.popcorntime.android.R
import com.popcorntime.android.domain.model.ContentRating
import com.popcorntime.android.domain.model.EpisodeJumpMode
import com.popcorntime.android.domain.model.WatchedDisplay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserSettingsScreen(
    onBack: () -> Unit,
    viewModel: BrowserSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.browse_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.browse_settings_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        val state = uiState ?: return@Scaffold
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            ChoiceGroup(
                title = stringResource(R.string.browse_watched_movies_title),
                options = WatchedDisplay.entries,
                selected = state.watchedMovies,
                label = { stringResource(it.labelRes) },
                onSelect = viewModel::setWatchedMovies,
            )
            ChoiceGroup(
                title = stringResource(R.string.browse_watched_shows_title),
                summary = stringResource(R.string.browse_watched_shows_summary),
                options = WatchedDisplay.entries,
                selected = state.watchedShows,
                label = { stringResource(it.labelRes) },
                onSelect = viewModel::setWatchedShows,
            )
            ChoiceGroup(
                title = stringResource(R.string.browse_max_rating_title),
                summary = stringResource(R.string.browse_max_rating_summary),
                options = listOf<ContentRating?>(null) + ContentRating.entries,
                selected = state.maxContentRating,
                label = { it?.label ?: stringResource(R.string.browse_max_rating_none) },
                onSelect = viewModel::setMaxContentRating,
            )
            ChoiceGroup(
                title = stringResource(R.string.browse_episode_jump_title),
                options = EpisodeJumpMode.entries,
                selected = state.episodeJumpMode,
                label = { stringResource(it.labelRes) },
                onSelect = viewModel::setEpisodeJumpMode,
            )
        }
    }
}

@Composable
private fun <T> ChoiceGroup(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    summary: String? = null,
) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (summary != null) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Column(Modifier.selectableGroup().padding(top = 8.dp)) {
            options.forEach { option ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = option == selected,
                            role = Role.RadioButton,
                            onClick = { onSelect(option) },
                        )
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = option == selected, onClick = null)
                    Text(
                        text = label(option),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 16.dp),
                    )
                }
            }
        }
    }
}

private val WatchedDisplay.labelRes: Int
    get() = when (this) {
        WatchedDisplay.SHOW -> R.string.browse_watched_show
        WatchedDisplay.FADE -> R.string.browse_watched_fade
        WatchedDisplay.HIDE -> R.string.browse_watched_hide
    }

private val EpisodeJumpMode.labelRes: Int
    get() = when (this) {
        EpisodeJumpMode.NEXT -> R.string.browse_episode_jump_next
        EpisodeJumpMode.FIRST_UNWATCHED -> R.string.browse_episode_jump_first_unwatched
    }
