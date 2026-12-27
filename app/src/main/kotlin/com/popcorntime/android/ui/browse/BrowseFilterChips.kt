package com.popcorntime.android.ui.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.popcorntime.android.R
import com.popcorntime.android.domain.model.SortDirection

/** 0 means any rating. */
private val MINIMUM_RATINGS = listOf(0, 5, 6, 7, 8, 9)

@Composable
internal fun SortDirectionChip(
    direction: SortDirection,
    isDefault: Boolean,
    onToggle: () -> Unit,
) {
    val isAscending = direction == SortDirection.ASCENDING
    FilterChip(
        selected = !isDefault,
        onClick = onToggle,
        label = {
            Icon(
                imageVector = if (isAscending) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                contentDescription = stringResource(
                    if (isAscending) R.string.browse_sort_ascending else R.string.browse_sort_descending
                ),
                modifier = Modifier.size(18.dp),
            )
        },
    )
}

@Composable
internal fun MinimumRatingChip(
    minimumRating: Int,
    onSelect: (Int) -> Unit,
) {
    var isExpanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = minimumRating > 0,
            onClick = { isExpanded = true },
            label = { Text(minimumRatingLabel(minimumRating), maxLines = 1) },
        )
        DropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            MINIMUM_RATINGS.forEach { rating ->
                DropdownMenuItem(
                    text = { Text(minimumRatingLabel(rating)) },
                    onClick = { onSelect(rating); isExpanded = false },
                )
            }
        }
    }
}

@Composable
private fun minimumRatingLabel(rating: Int): String =
    if (rating == 0) stringResource(R.string.browse_min_rating_any)
    else stringResource(R.string.browse_min_rating_value, rating)
