package com.oasisreader.app.audio

import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.oasisreader.app.R
import com.oasisreader.app.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What Android Auto asks of [AudioService]: the browse tree of [AutoTree] (read from the 서재 on the
 * phone, no server request) and the play of an entry. Playing goes through the same
 * [AudioLibraryLink.play] as the 서재 does, so the place kept on the phone / server is used the same way.
 */
internal class AutoLibrary(private val context: Context, private val scope: CoroutineScope) : MediaLibrarySession.Callback {

    /** Runs off the main thread: Media3 may block the main thread on these futures, so they must never need it to finish. */
    private fun <T> later(block: suspend () -> T): ListenableFuture<T> {
        val f = SettableFuture.create<T>()
        scope.launch(Dispatchers.IO) { try { f.set(block()) } catch (e: kotlinx.coroutines.CancellationException) { f.cancel(false); throw e } catch (e: Exception) { f.setException(e) } }
        return f
    }

    private suspend fun rows(): List<AutoTree.Row> = withContext(Dispatchers.IO) {
        AppDatabase.get(context).books().all().filter { it.format == AudioLibraryLink.FORMAT }
            .map { AutoTree.Row(it.id, it.title, it.author, it.lastReadAt, it.addedAt) }
    }

    /** Only the books with something kept on the phone. */
    private suspend fun kept(all: List<AutoTree.Row>): List<AutoTree.Row> = withContext(Dispatchers.IO) {
        val ids = AudioDownloads.bookIds(context)
        all.filter { it.id in ids && AudioDownloads.local(context, it.id) != null }
    }

    private suspend fun titlesOf(rowId: String): List<String> = withContext(Dispatchers.IO) {
        val loaded = withContext(Dispatchers.Main) { AudioPlayback.book?.takeIf { it.rowId() == rowId } }
        when {
            loaded != null -> AutoTree.chapterTitles(loaded)
            else -> OwnAudio.read(context, rowId)?.let { AutoTree.chapterTitles(it.book) }
                ?: AudioDownloads.trackList(context, rowId)?.map { it.title }.orEmpty()
        }
    }

    private fun item(n: AutoTree.Node): MediaItem = MediaItem.Builder()
        .setMediaId(n.id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(n.title).setSubtitle(n.subtitle).setArtist(n.subtitle)
                .setIsBrowsable(n.browsable).setIsPlayable(n.playable)
                .setMediaType(if (n.browsable) MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS else MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                .apply { n.artRowId?.let { r -> AutoArt.cover(context, r)?.let { setArtworkUri(it) } } }
                .build(),
        ).build()

    /**
     * Every controller may use ⏪ ⏩: the notification controller too, or Media3 leaves the buttons out of the
     * platform session that Android Auto reads. Which buttons show is set on the session ([seekButtons]).
     */
    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
            .add(SessionCommand(BACK, Bundle.EMPTY)).add(SessionCommand(FORWARD, Bundle.EMPTY)).build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
    }

    override fun onCustomCommand(
        session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
    ): ListenableFuture<SessionResult> = when (customCommand.customAction) {
        BACK -> { AudioPlayback.seekBy(-BACK_MS); Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS)) }
        FORWARD -> { AudioPlayback.seekBy(FORWARD_MS); Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS)) }
        else -> super.onCustomCommand(session, controller, customCommand, args)
    }

    companion object {
        private const val BACK = "og.back30"
        private const val FORWARD = "og.forward30"
        private const val BACK_MS = 15_000L
        private const val FORWARD_MS = 30_000L

        /** 15초 뒤로 · 30초 앞으로, like the phone's player; on the session only while the car is connected. */
        internal fun seekButtons(): List<CommandButton> = listOf(
            CommandButton.Builder().setDisplayName("15초 뒤로").setIconResId(R.drawable.ic_auto_back15).setSessionCommand(SessionCommand(BACK, Bundle.EMPTY)).build(),
            CommandButton.Builder().setDisplayName("30초 앞으로").setIconResId(R.drawable.ic_auto_fwd30).setSessionCommand(SessionCommand(FORWARD, Bundle.EMPTY)).build(),
        )
    }

    override fun onGetLibraryRoot(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(
        LibraryResult.ofItem(
            MediaItem.Builder().setMediaId(AutoTree.ROOT)
                .setMediaMetadata(MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).build()).build(),
            params,
        ),
    )

    override fun onGetChildren(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = later {
        val nodes = when {
            parentId == AutoTree.ROOT -> AutoTree.root(rows())
            parentId == AutoTree.LIBRARY -> AutoTree.books(rows())
            parentId == AutoTree.DOWNLOADS -> AutoTree.books(kept(rows()))
            AutoTree.bookOf(parentId) != null -> AutoTree.bookOf(parentId)!!.let { AutoTree.chapters(it, titlesOf(it)) }
            else -> return@later LibraryResult.ofError<ImmutableList<MediaItem>>(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }
        val from = (page.coerceAtLeast(0) * pageSize.coerceAtLeast(1)).coerceAtMost(nodes.size)
        LibraryResult.ofItemList(ImmutableList.copyOf(nodes.drop(from).take(pageSize.coerceAtLeast(1)).map(::item)), params)
    }

    override fun onGetItem(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> = later {
        val n = when (mediaId) {
            AutoTree.ROOT -> AutoTree.Node(mediaId, "OG Reader", browsable = true, playable = false)
            else -> (AutoTree.root(rows()) + AutoTree.books(rows())).firstOrNull { it.id == mediaId }
        }
        if (n == null) LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE) else LibraryResult.ofItem(item(n), null)
    }

    private suspend fun found(query: String): List<MediaItem> {
        val all = rows()
        val id = withContext(Dispatchers.Main) { AudioPlayback.book?.takeIf { (AudioPlayback.player?.mediaItemCount ?: 0) > 0 }?.rowId() }
        val current = all.firstOrNull { it.id == id }
        val titles = if (current != null) titlesOf(current.id) else emptyList()
        return AutoTree.search(all, current, titles, query).map(::item)
    }

    /** The search button in the car: chapters of the loaded book first, then books of the 서재 (title or author). */
    override fun onSearch(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> = later {
        session.notifySearchResultChanged(browser, query, found(query).size, params)
        LibraryResult.ofVoid()
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = later {
        val size = pageSize.coerceAtLeast(1)
        val list = found(query)
        val from = (page.coerceAtLeast(0) * size).coerceAtMost(list.size)
        LibraryResult.ofItemList(ImmutableList.copyOf(list.drop(from).take(size)), params)
    }

    /**
     * An entry was picked in the car: open that book (and the chapter) and play. The items handed to the
     * player are the ones it holds after that, so the session does not start the book over.
     */
    override fun onSetMediaItems(
        session: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val target = mediaItems.singleOrNull()?.mediaId?.let(AutoTree::parse)
            ?: return super.onSetMediaItems(session, controller, mediaItems, startIndex, startPositionMs)
        return later {
            start(target)
            withContext(Dispatchers.Main) {
                val p = AudioPlayback.player ?: throw IllegalStateException("재생기가 없습니다")
                MediaSession.MediaItemsWithStartPosition((0 until p.mediaItemCount).map { p.getMediaItemAt(it) }, p.currentMediaItemIndex, p.currentPosition)
            }
        }
    }

    private suspend fun start(t: AutoTree.Target) {
        val id = when (t) {
            AutoTree.Target.Resume -> AutoTree.lastHeard(rows())?.id ?: throw IllegalStateException("들은 책이 없습니다")
            is AutoTree.Target.Play -> t.rowId
            is AutoTree.Target.Chapter -> t.rowId
        }
        val loaded = withContext(Dispatchers.Main) { AudioPlayback.book?.rowId() == id && (AudioPlayback.player?.mediaItemCount ?: 0) > 0 }
        if (loaded) withContext(Dispatchers.Main) { AudioPlayback.player?.play() }
        else {
            val row = withContext(Dispatchers.IO) { AppDatabase.get(context).books().get(id) } ?: throw IllegalStateException("서재에 없는 책입니다")
            AudioLibraryLink.play(context, row)
            // two places to choose from cannot be asked in the car: the phone's place goes on
            withContext(Dispatchers.Main) { if (AudioPlayback.placeChoice != null) AudioPlayback.choosePlace(useServer = false) }
        }
        if (t is AutoTree.Target.Chapter) withContext(Dispatchers.Main) {
            if (AudioPlayback.book?.chapters.orEmpty().isNotEmpty()) AudioPlayback.goChapter(t.index) else AudioPlayback.track(t.index)
        }
    }
}
