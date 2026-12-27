package com.popcorntime.android.domain.model

/** Sort direction, with the value the Butter API expects as `order`. */
enum class SortDirection(val apiValue: Int) {
    ASCENDING(1),
    DESCENDING(-1);

    fun reversed(): SortDirection = if (this == ASCENDING) DESCENDING else ASCENDING
}
