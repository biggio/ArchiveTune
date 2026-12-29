/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback.queues

import androidx.media3.common.MediaItem
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.innertube.pages.QueueChip
import moe.rukamori.archivetune.innertube.pages.NextResult
import moe.rukamori.archivetune.playback.withQueueEntry

class YouTubeQueue(
    internal var endpoint: WatchEndpoint,
    override val preloadItem: MediaMetadata? = null,
    internal val followAutomixPreview: Boolean = false,
    private val expandToFullQueueWhenAutoLoadMoreDisabled: Boolean = false,
    initialContinuation: String? = null,
) : Queue {
    internal var continuation: String? = initialContinuation
        private set
    internal var lastRelatedEndpoint: BrowseEndpoint? = null
        private set
    override val isRadio: Boolean = followAutomixPreview || endpoint.playlistId?.startsWith("RD") == true
    var chips: List<QueueChip> = emptyList()
        private set
    override val queueChips: List<QueueChip> get() = chips

    override suspend fun getInitialStatus(): Queue.Status {
        val nextResult =
            withContext(IO) {
                YouTube
                    .next(
                        endpoint = endpoint,
                        continuation = continuation,
                        followAutomixPreview = followAutomixPreview,
                    ).getOrThrow()
            }
        var resolvedResult = nextResult
        lastRelatedEndpoint = nextResult.relatedEndpoint

        val seedVideoId = endpoint.videoId?.takeIf { it.isNotBlank() }
        if (followAutomixPreview && continuation == null && endpoint.playlistId.isNullOrBlank() &&
            seedVideoId != null &&
            resolvedResult.items.none { it.id != seedVideoId } &&
            resolvedResult.continuation == null
        ) {
            val radioResult =
                withContext(IO) {
                    YouTube
                        .next(
                            endpoint = WatchEndpoint(videoId = seedVideoId, playlistId = "RDAMVM$seedVideoId"),
                            continuation = null,
                            followAutomixPreview = false,
                        ).getOrNull()
                }
            if (radioResult != null && radioResult.items.any { it.id != seedVideoId }) {
                resolvedResult =
                    radioResult.copy(
                        title = radioResult.title ?: nextResult.title,
                        lyricsEndpoint = radioResult.lyricsEndpoint ?: nextResult.lyricsEndpoint,
                        relatedEndpoint = radioResult.relatedEndpoint ?: nextResult.relatedEndpoint,
                        queueChips = radioResult.queueChips.ifEmpty { nextResult.queueChips },
                    )
            }
        }

        if (followAutomixPreview && seedVideoId != null && resolvedResult.items.none { it.id != seedVideoId }) {
            val relatedSongs =
                resolvedResult.relatedEndpoint?.let { relatedEndpoint ->
                    withContext(IO) {
                        YouTube.related(relatedEndpoint).getOrNull()?.songs
                    }
                }.orEmpty()
            if (relatedSongs.isNotEmpty()) {
                resolvedResult = resolvedResult.copy(items = relatedSongs)
            }
        }

        endpoint = resolvedResult.endpoint
        continuation = resolvedResult.continuation
        chips = resolvedResult.queueChips
        lastRelatedEndpoint = resolvedResult.relatedEndpoint
        return Queue.Status(
            title = resolvedResult.title,
            items = resolvedResult.items.map { it.toMediaItem().withQueueEntry(recommended = isRadio) },
            mediaItemIndex = resolvedResult.currentIndex ?: 0,
        )
    }

    override fun hasNextPage(): Boolean = continuation != null

    override fun shouldExpandToFullQueueWhenAutoLoadMoreDisabled(): Boolean = expandToFullQueueWhenAutoLoadMoreDisabled

    override suspend fun nextPage(): List<MediaItem> {
        val nextResult = fetchNextPage()
        acceptNextPage(nextResult)
        return nextResult.items.map { it.toMediaItem().withQueueEntry(recommended = isRadio) }
    }

    internal suspend fun fetchNextPage(): NextResult = withContext(IO) {
        YouTube.next(endpoint = endpoint, continuation = continuation, followAutomixPreview = followAutomixPreview).getOrThrow()
    }

    internal fun updateChips(values: List<QueueChip>) {
        chips = values
    }

    internal fun acceptNextPage(nextResult: NextResult) {
        endpoint = nextResult.endpoint
        continuation = nextResult.continuation
        if (nextResult.queueChips.isNotEmpty()) chips = nextResult.queueChips
    }

    companion object {
        fun shuffledPlaylist(
            playlistId: String,
            endpoint: WatchEndpoint,
        ): Queue {
            val normalizedId = playlistId.removePrefix("VL")
            return if (normalizedId.startsWith("RD")) {
                playlist(endpoint)
            } else {
                YouTubePlaylistShuffleQueue(normalizedId)
            }
        }

        fun playlist(
            endpoint: WatchEndpoint,
            preloadItem: MediaMetadata? = null,
        ) = YouTubeQueue(
            endpoint = endpoint,
            preloadItem = preloadItem,
            expandToFullQueueWhenAutoLoadMoreDisabled = true,
        )

        fun radio(song: MediaMetadata) =
            YouTubeQueue(
                endpoint = WatchEndpoint(videoId = song.id),
                preloadItem = song,
                followAutomixPreview = true,
            )
    }
}
