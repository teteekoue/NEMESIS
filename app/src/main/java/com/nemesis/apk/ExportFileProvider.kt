package com.nemesis.apk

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
 * Minimal read-only ContentProvider strictly confined to cacheDir/exports/
 * for sharing exported conversations without extra library dependencies.
 */
class ExportFileProvider : ContentProvider() {
    companion object {
        fun uriFor(context: android.content.Context, file: File): Uri =
            Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.exports")
                .appendPath(file.name)
                .build()

        fun exportDir(context: android.content.Context): File =
            File(context.cacheDir, "exports").canonicalFile.apply { mkdirs() }
    }

    override fun onCreate(): Boolean = true

    private fun resolve(uri: Uri): File {
        val ctx = context ?: throw FileNotFoundException("Context unavailable")
        val name = uri.lastPathSegment ?: throw FileNotFoundException("Missing name")
        if (name.contains('/') || name.contains('\\') || name.contains("..") || name.isBlank()) {
            throw SecurityException("Invalid export path")
        }
        val dir = exportDir(ctx)
        val file = File(dir, name).canonicalFile
        if (file.parentFile != dir || !file.isFile) throw FileNotFoundException("Export not found")
        return file
    }

    override fun getType(uri: Uri): String {
        val name = uri.lastPathSegment.orEmpty().lowercase()
        return when {
            name.endsWith(".pdf") -> "application/pdf"
            name.endsWith(".md") -> "text/markdown"
            name.endsWith(".txt") -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read-only provider")
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = resolve(uri)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val values = Array<Any>(cols.size) { idx ->
            when (cols[idx]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> ""
            }
        }
        return MatrixCursor(cols, 1).apply { addRow(values) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
