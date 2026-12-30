/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback.queues

import androidx.media3.common.MediaItem
import moe.rukamori.archivetune.extensions.ExtraIsMusicVideo
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.innertube.pages.QueueChip

interface Queue {
    val preloadItem: MediaMetadata?
    val isRadio: Boolean get() = false
    val recommendationOnlyContinuation: Boolean get() = isRadio
    val queueChips: List<QueueChip> get() = emptyList()

    suspend fun getInitialStatus(): Status

    fun shouldExpandToFullQueueWhenAutoLoadMoreDisabled(): Boolean = false

    fun hasNextPage(): Boolean

    suspend fun nextPage(): List<MediaItem>

    data class Status(
        val title: String?,
        val items: List<MediaItem>,
        val mediaItemIndex: Int,
        val position: Long = 0L,
    ) {
        fun filterExplicit(enabled: Boolean = true) =
            if (enabled) {
                filterItems { it.metadata?.explicit != true }
            } else {
                this
            }

        fun filterVideo(enabled: Boolean = true) =
            if (enabled) {
                filterItems { it.mediaMetadata.extras?.getBoolean(ExtraIsMusicVideo, false) != true }
            } else {
                this
            }

        fun filterBlockedArtists(blockedArtistIds: Set<String>) =
            if (blockedArtistIds.isEmpty()) {
                this
            } else {
                filterItems { !it.hasBlockedArtist(blockedArtistIds) }
            }

        fun filterMaxDuration(
            maxDurationSeconds: Int = MAX_CONTINUE_PLAYING_DURATION_SECONDS,
            preserveCurrentItem: Boolean = true,
        ): Status {
            val currentItemId =
                if (preserveCurrentItem && items.isNotEmpty()) {
                    items[mediaItemIndex.coerceIn(items.indices)].mediaId
                } else {
                    null
                }
            return filterItems { item ->
                (currentItemId != null && item.mediaId == currentItemId) ||
                    !item.exceedsMaxDuration(maxDurationSeconds)
            }
        }

        private inline fun filterItems(keep: (MediaItem) -> Boolean): Status {
            if (items.isEmpty()) return this

            val currentIndex = mediaItemIndex.coerceIn(items.indices)
            var filteredIndex = 0
            val filteredItems =
                buildList(items.size) {
                    items.forEachIndexed { index, item ->
                        if (keep(item)) {
                            if (index < currentIndex) {
                                filteredIndex++
                            }
                            add(item)
                        }
                    }
                }

            if (filteredItems.isEmpty()) {
                return copy(items = emptyList(), mediaItemIndex = 0)
            }

            return copy(
                items = filteredItems,
                mediaItemIndex = filteredIndex.coerceIn(filteredItems.indices),
            )
        }
    }
}

fun List<MediaItem>.filterExplicit(enabled: Boolean = true) =
    if (enabled) {
        filterNot {
            it.metadata?.explicit == true
        }
    } else {
        this
    }

fun List<MediaItem>.filterVideo(enabled: Boolean = true) =
    if (enabled) {
        filterNot {
            it.mediaMetadata.extras?.getBoolean(ExtraIsMusicVideo, false) == true
        }
    } else {
        this
    }

fun List<MediaItem>.filterBlockedArtists(blockedArtistIds: Set<String>) =
    if (blockedArtistIds.isEmpty()) {
        this
    } else {
        filterNot { it.hasBlockedArtist(blockedArtistIds) }
    }

const val MAX_CONTINUE_PLAYING_DURATION_SECONDS = 30 * 60 // 1800 seconds (30 minutes)

internal fun isDurationWithinLimit(
    durationSeconds: Int?,
    maxDurationSeconds: Int = MAX_CONTINUE_PLAYING_DURATION_SECONDS,
): Boolean = durationSeconds == null || durationSeconds <= 0 || durationSeconds < maxDurationSeconds

fun MediaItem.exceedsMaxDuration(
    maxDurationSeconds: Int = MAX_CONTINUE_PLAYING_DURATION_SECONDS,
): Boolean = !isDurationWithinLimit(metadata?.duration, maxDurationSeconds)

fun List<MediaItem>.filterMaxDuration(
    maxDurationSeconds: Int = MAX_CONTINUE_PLAYING_DURATION_SECONDS,
): List<MediaItem> = filterNot { it.exceedsMaxDuration(maxDurationSeconds) }

fun MediaItem.hasBlockedArtist(blockedArtistIds: Set<String>): Boolean =
    metadata?.artists?.any { artist -> artist.id != null && artist.id in blockedArtistIds } == true
