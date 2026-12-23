package com.music.bitchord.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaMetadata
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Covers of downloaded and on-device songs are file:// or content:// URIs, which
 * System UI (and OriginOS's Origin Island) may not be able to open. The session
 * is given the picture itself instead, and no URI. Web covers are left alone.
 *
 * Call [forSession] on the main thread; [onLoaded] runs there too.
 */
internal class LocalArtwork(private val context: Context, private val onLoaded: () -> Unit) {

    private var key: Uri? = null
    private var bytes: ByteArray? = null

    fun forSession(metadata: MediaMetadata): MediaMetadata {
        val uri = metadata.artworkUri ?: return metadata
        if (uri.scheme != "file" && uri.scheme != "content") return metadata
        // The car's square crop of a web cover, not a file of the listener's.
        if (uri.authority?.endsWith(".carart") == true) return metadata
        // The car's square crop of a web cover, not a file of the listener's.
        if (uri.authority?.endsWith(".carart") == true) return metadata
        if (uri != key) {
            key = uri
            bytes = null
            worker.execute {
                val loaded = runCatching { load(uri) }.getOrNull()
                main.post {
                    if (key == uri && loaded != null) {
                        bytes = loaded
                        onLoaded()
                    }
                }
            }
        }
        val builder = metadata.buildUpon().setArtworkUri(null)
        bytes?.let { builder.setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
        return builder.build()
    }

    private fun load(uri: Uri): ByteArray? {
        val raw = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            .getOrNull() ?: embedded(uri) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_PX) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size, options) ?: return null
        return ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
            it.toByteArray()
        }
    }

    /** MediaStore's ".../albumart" can fail to open; read the song file's own picture. */
    private fun embedded(uri: Uri): ByteArray? {
        if (uri.lastPathSegment != "albumart") return null
        val song = Uri.parse(uri.toString().removeSuffix("/albumart"))
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, song)
            retriever.embeddedPicture
        } finally {
            retriever.release()
        }
    }

    private companion object {
        const val MAX_PX = 512
        val worker = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())
    }
}
