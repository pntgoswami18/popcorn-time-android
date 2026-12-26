package com.popcorntime.android.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.popcorntime.android.R

private const val LOAD_MORE_THRESHOLD = 6

/**
 * Asks for more while the end of the grid is near. Re-checks after every load, because
 * a filtered page may add too few titles to move the end out of view, and when a pause ends.
 */
@Composable
internal fun LoadMoreEffect(
    gridState: LazyGridState,
    paging: BrowsePagerState<*>,
    onLoadMore: () -> Unit,
) {
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    val itemCount = paging.items.size
    val canLoad = !paging.isBusy && !paging.isPaused
    val isNearEnd by remember(gridState, itemCount) {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            lastVisible != null && lastVisible >= itemCount - LOAD_MORE_THRESHOLD
        }
    }
    LaunchedEffect(isNearEnd, itemCount, canLoad) {
        if (isNearEnd && canLoad) currentOnLoadMore()
    }
}

/** Full-width last row: progress, or a button when loading waits for the user. */
internal fun LazyGridScope.browseFooter(paging: BrowsePagerState<*>, onResume: () -> Unit) {
    if (!paging.isLoadingMore && !paging.isPaused) return
    item(key = "browse_footer", span = { GridItemSpan(maxLineSpan) }) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (paging.isLoadingMore) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                val failed = paging.error != null
                Text(
                    text = stringResource(
                        if (failed) R.string.browse_load_more_failed else R.string.browse_no_more_matches_yet
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
                OutlinedButton(onClick = onResume) {
                    Text(stringResource(if (failed) R.string.browse_retry else R.string.browse_keep_looking))
                }
            }
        }
    }
}

/** Shown instead of the grid when a finished load left nothing to display. */
@Composable
internal fun BrowseEmptyState(paging: BrowsePagerState<*>, onResume: () -> Unit) {
    val error = paging.error
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        if (error != null) {
            Text(
                text = error.message?.takeIf { it.isNotBlank() } ?: stringResource(R.string.browse_load_failed),
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onResume) { Text(stringResource(R.string.browse_retry)) }
        } else {
            Text(
                text = stringResource(
                    if (paging.hasMore) R.string.browse_no_matches_yet else R.string.browse_no_matches
                ),
                textAlign = TextAlign.Center,
            )
            if (paging.hasMore) {
                OutlinedButton(onClick = onResume) { Text(stringResource(R.string.browse_keep_looking)) }
            }
        }
    }
}
