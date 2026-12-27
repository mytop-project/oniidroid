package dev.droidtop.app

/** Keep a readable width for the icon, label and wrapped status, including large system text. */
internal fun companionPinColumns(widthDp: Float, fontScale: Float): Int {
    val minimumWidthDp = 150f * fontScale.coerceAtLeast(1f)
    val gapDp = 8f
    return ((widthDp + gapDp) / (minimumWidthDp + gapDp)).toInt().coerceIn(1, 4)
}
