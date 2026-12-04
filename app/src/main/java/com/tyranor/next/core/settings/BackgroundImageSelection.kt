package com.tyranor.next.core.settings

/** One background for all orientations, or a portrait and landscape crop of the same source. */
internal data class BackgroundImageSelection(
    val primaryUri: String = "",
    val landscapeUri: String = "",
) {
    val uris: List<String> get() = listOf(primaryUri, landscapeUri).filter { it.isNotBlank() }.distinct()
    val isEmpty: Boolean get() = primaryUri.isBlank() && landscapeUri.isBlank()

    fun preferredUri(landscape: Boolean): String =
        if (landscape) landscapeUri.ifBlank { primaryUri } else primaryUri.ifBlank { landscapeUri }

    fun without(uri: String): BackgroundImageSelection {
        val remainingLandscape = landscapeUri.takeUnless { it == uri }.orEmpty()
        return if (primaryUri == uri) BackgroundImageSelection(primaryUri = remainingLandscape)
        else copy(landscapeUri = remainingLandscape)
    }
}
