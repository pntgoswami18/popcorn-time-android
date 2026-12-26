package com.popcorntime.android.ui.shows

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.popcorntime.android.R
import com.popcorntime.android.domain.model.ContentType
import com.popcorntime.android.domain.model.SHOW_GENRES
import com.popcorntime.android.domain.model.Show
import com.popcorntime.android.domain.model.ShowSort
import com.popcorntime.android.domain.model.SortDirection
import com.popcorntime.android.ui.browse.BrowseEmptyState
import com.popcorntime.android.ui.browse.BrowsePagerState
import com.popcorntime.android.ui.browse.LoadMoreEffect
import com.popcorntime.android.ui.browse.MinimumRatingChip
import com.popcorntime.android.ui.browse.SortDirectionChip
import com.popcorntime.android.ui.browse.browseFooter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowBrowserScreen(
    contentType: ContentType,
    onShowClick: (String) -> Unit,
    viewModel: ShowBrowserViewModel = hiltViewModel(),
) {
    LaunchedEffect(contentType) { viewModel.init(contentType) }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showSearch by remember { mutableStateOf(false) }

    val tabTitle = if (contentType == ContentType.SHOW) "Series" else "Anime"

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (showSearch) {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = viewModel::onSearchQueryChange,
                            placeholder = { Text("Search $tabTitle…") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(tabTitle, style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = {
                    IconButton(onClick = { showSearch = !showSearch }) {
                        Icon(Icons.Default.Search, contentDescription = "Search")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding)) {
            ShowFilterBar(
                selectedGenre = state.selectedGenre,
                selectedSort = state.selectedSort,
                sortDirection = state.sortDirection,
                minimumRating = state.minimumRating,
                // The popcorn anime catalog has no genre filter (matches desktop)
                showGenre = contentType == ContentType.SHOW,
                onGenreSelect = viewModel::onGenreSelect,
                onSortSelect = viewModel::onSortSelect,
                onSortDirectionToggle = viewModel::onSortDirectionToggle,
                onMinimumRatingSelect = viewModel::onMinimumRatingSelect,
            )
            when {
                state.paging.isLoading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
                state.paging.items.isEmpty() -> BrowseEmptyState(state.paging, onResume = viewModel::resumeLoading)
                else -> ShowGrid(
                    paging = state.paging,
                    fadedIds = state.fadedIds,
                    bookmarkedIds = state.bookmarkedIds,
                    onShowClick = onShowClick,
                    onBookmarkClick = viewModel::toggleBookmark,
                    onLoadMore = viewModel::loadMore,
                    onResume = viewModel::resumeLoading,
                )
            }
        }
    }
}

@Composable
private fun ShowFilterBar(
    selectedGenre: String,
    selectedSort: ShowSort,
    sortDirection: SortDirection,
    minimumRating: Int,
    showGenre: Boolean,
    onGenreSelect: (String) -> Unit,
    onSortSelect: (ShowSort) -> Unit,
    onSortDirectionToggle: () -> Unit,
    onMinimumRatingSelect: (Int) -> Unit,
) {
    var genreExpanded by remember { mutableStateOf(false) }
    var sortExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showGenre) Box {
            FilterChip(
                selected = selectedGenre != "All Genre",
                onClick = { genreExpanded = true },
                label = { Text(selectedGenre, maxLines = 1) },
            )
            DropdownMenu(expanded = genreExpanded, onDismissRequest = { genreExpanded = false }) {
                SHOW_GENRES.forEach { genre ->
                    DropdownMenuItem(
                        text = { Text(genre) },
                        onClick = { onGenreSelect(genre); genreExpanded = false },
                    )
                }
            }
        }
        Box {
            FilterChip(
                selected = selectedSort != ShowSort.TRENDING,
                onClick = { sortExpanded = true },
                label = { Text(stringResource(selectedSort.labelRes), maxLines = 1) },
            )
            DropdownMenu(expanded = sortExpanded, onDismissRequest = { sortExpanded = false }) {
                ShowSort.entries.forEach { sort ->
                    DropdownMenuItem(
                        text = { Text(stringResource(sort.labelRes)) },
                        onClick = { onSortSelect(sort); sortExpanded = false },
                    )
                }
            }
        }
        SortDirectionChip(
            direction = sortDirection,
            isDefault = sortDirection == selectedSort.defaultDirection,
            onToggle = onSortDirectionToggle,
        )
        MinimumRatingChip(minimumRating, onMinimumRatingSelect)
    }
}

private val ShowSort.labelRes: Int
    get() = when (this) {
        ShowSort.TRENDING -> R.string.browse_show_sort_trending
        ShowSort.POPULARITY -> R.string.browse_show_sort_popularity
        ShowSort.UPDATED -> R.string.browse_show_sort_updated
        ShowSort.RATING -> R.string.browse_show_sort_rating
        ShowSort.YEAR -> R.string.browse_show_sort_year
        ShowSort.NAME -> R.string.browse_show_sort_name
    }

@Composable
private fun ShowGrid(
    paging: BrowsePagerState<Show>,
    fadedIds: Set<String>,
    bookmarkedIds: Set<String>,
    onShowClick: (String) -> Unit,
    onBookmarkClick: (String) -> Unit,
    onLoadMore: () -> Unit,
    onResume: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    LoadMoreEffect(gridState, paging.items.size, paging.isBusy, onLoadMore)

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 130.dp),
        state = gridState,
        contentPadding = PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(paging.items, key = { it.imdbId }) { show ->
            ShowCard(
                show = show,
                isFaded = show.imdbId in fadedIds,
                isBookmarked = show.imdbId in bookmarkedIds,
                onClick = {
                    ShowCache.put(show)
                    onShowClick(show.imdbId)
                },
                onBookmarkClick = { onBookmarkClick(show.imdbId) },
            )
        }
        browseFooter(paging, onResume)
    }
}

@Composable
fun ShowCard(
    show: Show,
    isFaded: Boolean,
    isBookmarked: Boolean,
    onClick: () -> Unit,
    onBookmarkClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = show.posterUrl,
            contentDescription = show.title,
            contentScale = ContentScale.Crop,
            placeholder = painterResource(R.drawable.posterholder),
            error = painterResource(R.drawable.posterholder),
            modifier = Modifier.fillMaxSize(),
        )
        if (isFaded) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth().align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                .padding(6.dp),
        ) {
            Column {
                Text(show.title, style = MaterialTheme.typography.labelMedium, color = Color.White,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Star, null, tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(10.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("%.1f".format(show.rating), style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.8f))
                    Spacer(Modifier.width(4.dp))
                    Text(show.year, style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.6f))
                    if (show.numSeasons > 0) {
                        Spacer(Modifier.width(4.dp))
                        Text("${show.numSeasons}S", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        // Rating badge
        if (show.rating > 0) {
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
            ) {
                Text(
                    text = "★ ${"%.1f".format(show.rating)}",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }

        IconButton(onClick = onBookmarkClick,
            modifier = Modifier.align(Alignment.TopEnd).size(32.dp)) {
            Icon(
                if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                contentDescription = "Bookmark",
                tint = if (isBookmarked) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

object ShowCache {
    private val map = java.util.concurrent.ConcurrentHashMap<String, Show>()
    fun put(show: Show) { map[show.imdbId] = show }
    fun get(imdbId: String): Show? = map[imdbId]
}
