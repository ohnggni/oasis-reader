package com.oasisreader.app.audio

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.oasisreader.app.MainActivity

/**
 * Audiobook playback in the background: Media3 keeps the notification / lock-screen player and
 * the headset buttons in step with [AudioPlayback]'s player, and the app alive while it plays.
 */
class AudioService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        // started from the app the player is there; started from Android Auto it is made here
        val p = AudioPlayback.playerFor(this)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaLibrarySession.Builder(this, GuardedPlayer(p), LibraryCallback()).setId("og-audiobook").setSessionActivity(open).build()
        // the player is made anew when another server's book is opened: the session follows it
        AudioPlayback.onPlayerChanged = { AudioPlayback.player?.let { np -> session?.player = GuardedPlayer(np) } }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /** The browse tree comes with the next step: for now the root has no children. */
    private class LibraryCallback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ): com.google.common.util.concurrent.ListenableFuture<LibraryResult<androidx.media3.common.MediaItem>> =
            com.google.common.util.concurrent.Futures.immediateFuture(LibraryResult.ofItem(
                androidx.media3.common.MediaItem.Builder().setMediaId("root")
                    .setMediaMetadata(androidx.media3.common.MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).build()).build(),
                params,
            ))

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?,
        ): com.google.common.util.concurrent.ListenableFuture<LibraryResult<com.google.common.collect.ImmutableList<androidx.media3.common.MediaItem>>> =
            com.google.common.util.concurrent.Futures.immediateFuture(LibraryResult.ofItemList(com.google.common.collect.ImmutableList.of(), params))
    }

    /** Swiped away from recent apps while paused: stop; while playing: keep going. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) {
            AudioPlayback.save(); stopSelf()
        }
    }

    /**
     * The player as the outside world sees it. Right after the earphones went away (a Bluetooth
     * headset put in its case), some headsets and phones send "play" again, and the book went on
     * out loud. Those plays are ignored for a few seconds; ▶ inside the app uses the player itself.
     */
    private class GuardedPlayer(p: Player) : ForwardingPlayer(p) {
        override fun play() { if (!AudioPlayback.externalPlayBlocked()) super.play() }
        override fun setPlayWhenReady(playWhenReady: Boolean) {
            if (playWhenReady && AudioPlayback.externalPlayBlocked()) return
            super.setPlayWhenReady(playWhenReady)
        }
    }

    override fun onDestroy() {
        AudioPlayback.onPlayerChanged = null
        session?.let { it.release() }   // the player itself belongs to AudioPlayback
        session = null
        super.onDestroy()
    }
}
