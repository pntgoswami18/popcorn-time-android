package android.text

/** Stands in for the class in android.jar, whose methods throw in unit tests; Media3's track classes need it. */
object TextUtils {
    @JvmStatic fun isEmpty(text: CharSequence?): Boolean = text.isNullOrEmpty()
    @JvmStatic fun equals(a: CharSequence?, b: CharSequence?): Boolean = a?.toString() == b?.toString()
}
