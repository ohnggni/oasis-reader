package com.oasisreader.app.audio

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.oasisreader.app.data.BookStore
import java.io.File

/**
 * Covers for Android Auto. The car reads a picture through its own app (not through this one), so a
 * file path does not reach it: it needs a content:// uri that it may read. The cover of a 서재 row
 * (books/id/cover.jpg, kept on the phone for both bookoasis and 소장 books) is given through the
 * app's FileProvider, with read permission granted to Android Auto's and the phone's system UI (lock screen, notification) package.
 */
internal object AutoArt {
    private val READERS = listOf("com.google.android.projection.gearhead", "com.android.systemui")

    fun uri(context: Context, file: File?): Uri? {
        val f = file?.takeIf { it.isFile } ?: return null
        val app = context.applicationContext
        val u = runCatching { FileProvider.getUriForFile(app, app.packageName + ".files", f) }.getOrNull() ?: return null
        READERS.forEach { pkg -> runCatching { app.grantUriPermission(pkg, u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        return u
    }

    fun cover(context: Context, rowId: String): Uri? = uri(context, BookStore.get(context.applicationContext).coverFile(rowId))
}
