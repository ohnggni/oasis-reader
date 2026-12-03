package com.oasisreader.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.blur
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import com.oasisreader.app.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil

/** A cover in memory. [full]: read as large as covers ever are, so there is nothing better to read. */
private class Cover(val bmp: Bitmap, val full: Boolean) {
    fun covers(want: IntSize) = full || (bmp.width >= want.width && bmp.height >= want.height)
}

private object CoverCache {
    val mem = object : LruCache<String, Cover>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Cover) = value.bmp.byteCount
    }
}

/** [want]: the pixels it is shown at (zero: not known). See [coverRead]. */
private fun decodeSmall(bytes: ByteArray, maxH: Int = 600, want: IntSize = IntSize.Zero): Cover? {
    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, b)
    if (b.outHeight <= 0) return null
    val read = coverRead(b.outWidth, b.outHeight, want.width, want.height, maxH)
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = read.sample })
        ?: return null
    if (read.scale >= 1f) return Cover(bmp, read.full)
    val small = Bitmap.createScaledBitmap(
        bmp, ceil(bmp.width * read.scale).toInt().coerceAtLeast(1), ceil(bmp.height * read.scale).toInt().coerceAtLeast(1), true,
    )
    return Cover(small, read.full)
}

/** The picture of a local cover file, read to fit the pixels it is shown at ([shownAt], set by a layout step); null until read. */
@Composable
private fun localBitmap(file: File?, shownAt: androidx.compose.runtime.MutableState<IntSize>): Bitmap? {
    val key = file?.let { it.path + ":" + it.lastModified() }
    val cover by produceState(key?.let { CoverCache.mem.get(it) }, key) {
        if (key == null) return@produceState
        snapshotFlow { shownAt.value }.collect { want ->
            if (want.width <= 0 || want.height <= 0 || value?.covers(want) == true) return@collect
            val got = CoverCache.mem.get(key)?.takeIf { it.covers(want) }
                ?: withContext(Dispatchers.IO) {
                    runCatching { decodeSmall(file!!.readBytes(), want = want) }.getOrNull()
                }?.also { CoverCache.mem.put(key, it) }
            if (got != null) value = got
        }
    }
    return cover?.bmp
}

/** A layout step (not onSizeChanged): it runs again for sure when a list gives this place to another book. */
private fun Modifier.reportSize(shownAt: androidx.compose.runtime.MutableState<IntSize>) = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    shownAt.value = IntSize(p.width, p.height)
    layout(p.width, p.height) { p.place(0, 0) }
}

/** Book cover from a local thumbnail file, or a typographic placeholder. */
@Composable
fun BookCover(file: File?, title: String, modifier: Modifier = Modifier) {
    // the pixels this cover is shown at, known after layout: the picture is read to fit them
    val shownAt = remember { mutableStateOf(IntSize.Zero) }
    CoverFrame(localBitmap(file, shownAt), title, modifier.reportSize(shownAt))
}

/** Cover that has to be fetched (OPDS thumbnail). */
@Composable
fun RemoteCover(url: String?, title: String, load: suspend (String) -> ByteArray, modifier: Modifier = Modifier) {
    CoverFrame(remoteBitmap(url, load), title, modifier)
}

/**
 * 117: a folder's or series' own picture, with a small 📁 in its corner so it is not taken for a
 * book; [none] while there is no picture (none given, on its way, or it could not be had).
 */
@Composable
internal fun FolderCover(
    url: String?, title: String, load: suspend (String) -> ByteArray, modifier: Modifier, none: @Composable () -> Unit,
) {
    val bmp = remoteBitmap(url, load) ?: return none()
    Box(modifier) {
        CoverFrame(bmp, title, Modifier.fillMaxSize())
        EmojiText(
            "📁", fontSize = 11.sp,
            modifier = Modifier.align(Alignment.BottomStart).padding(2.dp)
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.85f), RoundedCornerShape(4.dp))
                .padding(horizontal = 2.dp),
        )
    }
}

/** The picture at [url], from memory or disk if it was fetched before; null until then, or if it cannot be had. */
@Composable
private fun remoteBitmap(url: String?, load: suspend (String) -> ByteArray): Bitmap? {
    // keyed: a list gives this place to another entry, which must not keep the picture before it
    val cover by key(url) {
        produceState(url?.let { CoverCache.mem.get(it) }, url) {
            if (url == null || value != null) return@produceState
            value = withContext(Dispatchers.IO) { DiskCovers.load(url, load) }?.let { Cover(it, true) }?.also { CoverCache.mem.put(url, it) }
        }
    }
    return cover?.bmp
}

/**
 * Remote covers kept on disk as small JPEGs (cacheDir/covers), so a grid of
 * comic first pages (often 1-2 MB each) is fetched only once.
 */
object DiskCovers {
    @Volatile var dir: java.io.File? = null

    private val gate = kotlinx.coroutines.sync.Semaphore(4)   // don't flood the server with cover requests

    suspend fun load(url: String, fetch: suspend (String) -> ByteArray): Bitmap? {
        val d = dir
        val f = d?.let { java.io.File(it, sha1(url) + ".jpg") }
        if (f != null && f.isFile) runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()?.let { return it }
        val bmp = gate.withPermit { runCatching { decodeSmall(fetch(url), 400)?.bmp }.getOrNull() } ?: return null
        if (f != null) runCatching {
            d.mkdirs()
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        }
        return bmp
    }

    private fun sha1(s: String): String =
        java.security.MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

@Composable
private fun CoverFrame(bmp: Bitmap?, title: String, modifier: Modifier) {
    val shape = RoundedCornerShape(4.dp)
    if (bmp != null) {
        Image(
            bitmap = remember(bmp) { bmp.asImageBitmap() },
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape),
        )
    } else {
        Box(
            modifier.clip(shape).background(placeholderColor(title)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                title,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 16.sp,
                modifier = Modifier.padding(8.dp),
            )
        }
    }
}

private val placeholderPalette = listOf(
    Color(0xFF2F5D50), Color(0xFF5B4A3A), Color(0xFF3E5470), Color(0xFF6B3E4E), Color(0xFF4F5B33), Color(0xFF6A5232),
)

private fun placeholderColor(title: String) = placeholderPalette[(title.hashCode() and 0x7fffffff) % placeholderPalette.size]


// ── audiobook covers: the whole picture, never cut ──

/**
 * Shelf tile or list row: a fixed frame (give it a size, e.g. aspectRatio 0.75) with the whole picture
 * inside it; what is left over is the same picture, big and dimmed.
 */
@Composable
fun AudioCover(url: String?, title: String, load: suspend (String) -> ByteArray, modifier: Modifier = Modifier) {
    FramedCover(remoteBitmap(url, load), title, modifier)
}

/** [AudioCover] of a picture on the phone (소장 오디오북). */
@Composable
fun AudioCoverFile(file: File?, title: String, modifier: Modifier = Modifier) {
    val shownAt = remember { mutableStateOf(IntSize.Zero) }
    FramedCover(localBitmap(file, shownAt), title, modifier.reportSize(shownAt))
}

/**
 * Detail and player: the picture in its own shape, at most [maxWidth] wide and [maxHeight] high; a
 * square place until its shape is known. [fixedHeight]: the place is [maxHeight] high whatever the
 * shape (the picture sits in the middle of it), so what is below does not move.
 */
@Composable
fun AudioCoverNatural(
    url: String?, title: String, load: suspend (String) -> ByteArray, maxWidth: Dp, maxHeight: Dp,
    modifier: Modifier = Modifier, fixedHeight: Boolean = false,
) {
    NaturalCover(remoteBitmap(url, load), title, maxWidth, maxHeight, modifier, fixedHeight)
}

/** [AudioCoverNatural] of a picture on the phone. */
@Composable
fun AudioCoverNaturalFile(
    file: File?, title: String, maxWidth: Dp, maxHeight: Dp, modifier: Modifier = Modifier, fixedHeight: Boolean = false,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    // the place is not laid out before the picture is known: read it for the biggest place it can have
    val shownAt = remember(maxWidth, maxHeight) {
        mutableStateOf(with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) })
    }
    NaturalCover(localBitmap(file, shownAt), title, maxWidth, maxHeight, modifier, fixedHeight)
}

/** The width and height of a picture of [ratio] (width / height) that fits in [maxW] x [maxH]. */
internal fun fitInside(ratio: Float, maxW: Float, maxH: Float): Pair<Float, Float> {
    val r = if (ratio.isFinite() && ratio > 0f) ratio else 1f
    val w = minOf(maxW, maxH * r)
    return w to w / r
}

@Composable
private fun FramedCover(bmp: Bitmap?, title: String, modifier: Modifier) {
    if (bmp == null) { CoverFrame(null, title, modifier); return }
    val image = remember(bmp) { bmp.asImageBitmap() }
    Box(modifier.clip(RoundedCornerShape(4.dp)).background(Color.Black)) {
        // the same picture, big (blurred where the phone can blur; else it is only dimmed)
        Image(image, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().blur(24.dp))
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.4f)))
        Image(image, title, contentScale = ContentScale.Fit, modifier = Modifier.matchParentSize())
    }
}

@Composable
private fun NaturalCover(bmp: Bitmap?, title: String, maxWidth: Dp, maxHeight: Dp, modifier: Modifier, fixedHeight: Boolean) {
    val ratio = if (bmp != null && bmp.height > 0) bmp.width.toFloat() / bmp.height else 1f
    val (w, h) = fitInside(ratio, maxWidth.value, maxHeight.value)
    val shown = Modifier.size(w.dp, h.dp)
    val cover: @Composable () -> Unit = {
        if (bmp == null) CoverFrame(null, title, shown)
        else Image(remember(bmp) { bmp.asImageBitmap() }, title, contentScale = ContentScale.Fit, modifier = shown.clip(RoundedCornerShape(4.dp)))
    }
    if (fixedHeight) Box(modifier.height(maxHeight), contentAlignment = Alignment.Center) { cover() }
    else Box(modifier) { cover() }
}
