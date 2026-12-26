package com.popcorntime.android.domain.model

/**
 * US movie age ratings, mildest first: the scale the Butter API uses in a movie's
 * `certification`. Shows have no such field.
 */
enum class ContentRating(val label: String) {
    G("G"),
    PG("PG"),
    PG_13("PG-13"),
    R("R"),
    NC_17("NC-17");

    companion object {
        /**
         * Null when [value] is not on this scale: blank, "NR", "Unrated", a TV rating...
         * Case and separators are ignored, so "pg-13" and "PG 13" both match.
         */
        fun parse(value: String?): ContentRating? {
            val wanted = value.normalized()
            return entries.firstOrNull { it.label.normalized() == wanted }
        }

        private fun String?.normalized(): String =
            orEmpty().filter(Char::isLetterOrDigit).uppercase()
    }
}
