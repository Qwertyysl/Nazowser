package app.nazowser.download

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.nazowser.web.Prompts
import java.io.File

/**
 * Where downloads are kept: `Download/Nazowser`. Newer phones keep such files
 * for an app. Android 9 leaves it to the app, once the user has agreed; those
 * files get an address of the same kind, so nothing else has to know.
 */
internal object Shelf {
    private val own = Build.VERSION.SDK_INT < 29
    /** The same as in `res/xml/files.xml`. */
    private val folder get() = File(Environment.getExternalStorageDirectory(), "${Environment.DIRECTORY_DOWNLOADS}/Nazowser")
    private fun path(file: Uri) = File(folder, file.lastPathSegment.orEmpty())

    /** What Android wants the user to allow first. */
    val permission get() = Manifest.permission.WRITE_EXTERNAL_STORAGE.takeIf { own && !Prompts.granted(it) }

    /** An empty file, not shown to other apps yet where the phone can hide it. */
    fun create(context: Context, name: String, type: String): Uri {
        if (Build.VERSION.SDK_INT < 29) {
            folder.mkdirs()
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            val file = generateSequence(0) { it + 1 }.map { File(folder, if (it == 0) name else "${name.take(dot)} ($it)${name.drop(dot)}") }.first { it.createNewFile() }
            return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        }
        return context.contentResolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Nazowser")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: error("MediaStore")
    }

    /** Deleted behind our back. Newer phones say so when it is opened; here a new one would be made in its place. */
    fun gone(file: Uri) = own && !path(file).exists()

    /** It is complete: other apps may see it. */
    fun publish(context: Context, file: Uri) {
        if (Build.VERSION.SDK_INT < 29) MediaScannerConnection.scanFile(context, arrayOf(path(file).path), null, null)
        else context.contentResolver.update(file, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    fun delete(context: Context, file: Uri) {
        context.contentResolver.delete(file, null, null)
        // Also out of the gallery.
        @Suppress("DEPRECATION")
        if (own) context.contentResolver.delete(MediaStore.Files.getContentUri("external"), MediaStore.MediaColumns.DATA + "=?", arrayOf(path(file).path))
    }
}
