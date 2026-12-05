package dev.miyabisun.subfeedbrowser

import kotlin.math.roundToInt

private const val DEFAULT_RATIO_W = 16
private const val DEFAULT_RATIO_H = 9
private const val MIN_RATIO = 100.0 / 239.0
private const val MAX_RATIO = 239.0 / 100.0

/** Whether leaving the app while on `screen` should automatically enter Picture-in-Picture. */
fun shouldAutoEnterPip(
    enabled: Boolean,
    screen: Screen,
    playing: Boolean,
    hasFailure: Boolean,
): Boolean = enabled && screen == Screen.VIDEO && playing && !hasFailure

/**
 * Clamps a video's dimensions to an aspect ratio accepted by Android's Picture-in-Picture API
 * (`[1 / 2.39, 2.39]`), falling back to 16:9 when unknown.
 */
fun pipAspectRatio(
    width: Int,
    height: Int,
): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return DEFAULT_RATIO_W to DEFAULT_RATIO_H
    val ratio = width.toDouble() / height.toDouble()
    return when {
        ratio > MAX_RATIO -> 239 to 100
        ratio < MIN_RATIO -> 100 to 239
        else -> width to height
    }
}

/** Whether a session should remain active while the Activity is stopped so audio keeps playing. */
fun shouldKeepMediaActive(
    screen: Screen,
    playing: Boolean,
): Boolean = screen == Screen.VIDEO && playing

/** Picks a non-blank title for the ongoing playback notification. */
fun playbackNotificationTitle(
    metadataTitle: String?,
    fallback: String,
): String = metadataTitle?.trim()?.takeIf(String::isNotEmpty) ?: fallback

/** Scales a GeckoView `ElementMetadata` long dimension safely to an Int for aspect ratio math. */
fun safeDimension(value: Long): Int =
    if (value <=
        0L
    ) {
        0
    } else {
        minOf(value, 10_000L).toInt().takeIf { it > 0 }
            ?: (value.toDouble().coerceAtMost(10_000.0).roundToInt())
    }
