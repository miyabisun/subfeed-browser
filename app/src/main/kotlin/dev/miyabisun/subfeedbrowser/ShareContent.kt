package dev.miyabisun.subfeedbrowser

/** What the app hands to Android's share sheet when a page calls `navigator.share`. */
data class ShareContent(
    val subject: String?,
    val body: String,
)

/**
 * Turns a page's share request into plain text for `Intent.ACTION_SEND`.
 * Returns null when the page gave nothing to share.
 */
fun shareContent(
    title: String?,
    text: String?,
    uri: String?,
): ShareContent? {
    val cleanTitle = title?.trim()?.takeIf(String::isNotEmpty)
    val cleanText = text?.trim()?.takeIf(String::isNotEmpty)
    val cleanUri = uri?.trim()?.takeIf(String::isNotEmpty)

    val body =
        when {
            cleanText != null && cleanUri != null -> {
                if (cleanText.contains(cleanUri)) cleanText else "$cleanText\n$cleanUri"
            }

            cleanUri != null -> {
                cleanUri
            }

            cleanText != null -> {
                cleanText
            }

            cleanTitle != null -> {
                cleanTitle
            }

            else -> {
                return null
            }
        }
    val subject = cleanTitle?.takeUnless { it == body }
    return ShareContent(subject = subject, body = body)
}
