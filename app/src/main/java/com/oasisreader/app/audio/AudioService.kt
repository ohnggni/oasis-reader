package com.oasisreader.app.audio

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.oasisreader.app.MainActivity
import kotlinx.coroutines.cancel

/**
 * Audiobook playback in the background: Media3 keeps the notification / lock-screen player and
 * the headset buttons in step with [AudioPlayback]'s player, and the app alive while it plays.
 */
class AudioService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    // AutoLibrary.later runs on IO (not this Main scope): Media3 blocks the main thread on its futures
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)

    private val carObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { applyCarButtons() }
    }

    /** ⏪ ⏩ on the session only while a car is connected (Android Auto reads them from there). */
    private fun applyCarButtons() {
        session?.setCustomLayout(if (CarLink.connected(this)) AutoLibrary.seekButtons() else emptyList())
    }

    override fun onCreate() {
        super.onCreate()
        // started from the app the player is there; started from Android Auto it is made here
        val p = AudioPlayback.playerFor(this)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        session = MediaLibrarySession.Builder(this, GuardedPlayer(p), AutoLibrary(this, scope)).setId("og-audiobook").setSessionActivity(open).build()
            // the app only startService()s this: without addSession there is no notification (nor foreground)
            .also { addSession(it) }
        applyCarButtons()
        runCatching { contentResolver.registerContentObserver(CarLink.uri, true, carObserver) }
        // the player is made anew when another server's book is opened: the session follows it
        AudioPlayback.onPlayerChanged = { AudioPlayback.player?.let { np -> session?.player = GuardedPlayer(np) } }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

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
        runCatching { contentResolver.unregisterContentObserver(carObserver) }
        scope.cancel()
        session?.let { it.release() }   // the player itself belongs to AudioPlayback
        session = null
        super.onDestroy()
    }
}
