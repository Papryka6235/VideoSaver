package pl.antoni.videosaver

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Własny odpowiednik FileProvider (bez AndroidX): udostępnia wyłącznie pliki
 * z prywatnego folderu biblioteki, tylko po jawnym udostępnieniu przez użytkownika.
 * URI: content://pl.antoni.videosaver.fileprovider/media/<nazwa-pliku>
 */
class ShareProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun fileFor(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("Brak kontekstu")
        val name = uri.lastPathSegment ?: throw FileNotFoundException("Brak nazwy pliku")
        val safeName = File(name).name // tylko sama nazwa, bez ścieżek
        val dir = File(ctx.filesDir, "videos")
        val file = File(dir, safeName)
        if (file.parentFile?.canonicalPath != dir.canonicalPath) throw FileNotFoundException("Niedozwolona ścieżka")
        return file
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = fileFor(uri)
        if (!file.exists()) throw FileNotFoundException(file.name)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String =
        Logic.mimeFor(uri.lastPathSegment?.substringAfterLast('.', "") ?: "")

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val file = fileFor(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        val row = cols.map { col ->
            when (col) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> if (file.exists()) file.length() else 0L
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
