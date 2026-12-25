package tw.idv.samliao.opds

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import okhttp3.Call
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.URLDecoder

internal fun Context.downloadBook(
    call: Call,
    action: OpdsViewModel.BookActionLink,
    treeUri: Uri?
): String = call.execute().use { response ->
    if (!response.isSuccessful || response.code == 206) {
        return@use getString(R.string.download_http_failed, response.code)
    }
    val body = response.body ?: throw IOException()
    val responseType = body.contentType()?.toString()?.substringBefore(';')?.trim()?.lowercase()
    val expectedType = action.mimeType.substringBefore(';').trim().lowercase()
    if (responseType in setOf("text/html", "application/xhtml+xml") && responseType != expectedType) {
        return@use getString(R.string.download_html_failed)
    }
    val serverName = response.header("Content-Disposition")
        ?.let(::extractFileNameFromContentDisposition)
        ?.let(::sanitizeFileName)
        ?.ifBlank { null }
    val name = serverName ?: sanitizeFileName(buildFallbackFileName(action, response.request.url.toString()))
        .ifBlank { "download" }
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: resolveDownloadMimeType(expectedType, action.extensionHint)
            .ifBlank { responseType ?: "application/octet-stream" }
    try {
        val savedName = saveBook(treeUri, name, mime) { output ->
            body.writeBook(output, call)
        }
        getString(R.string.download_done, savedName)
    } catch (_: SecurityException) {
        getString(R.string.download_access_failed)
    } catch (_: ReadFailure) {
        getString(R.string.download_network_failed)
    } catch (_: Exception) {
        getString(R.string.download_write_failed)
    }
}

private class ReadFailure : IOException()

private fun ResponseBody.writeBook(output: OutputStream, call: Call) {
    val input = byteStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (!call.isCanceled()) {
        val count = try {
            input.read(buffer)
        } catch (_: IOException) {
            throw ReadFailure()
        }
        if (count < 0) break
        output.write(buffer, 0, count)
        total += count
    }
    if (call.isCanceled() || total == 0L || (contentLength() >= 0 && total != contentLength())) {
        throw ReadFailure()
    }
}

private fun Context.saveBook(
    tree: Uri?,
    name: String,
    mime: String,
    write: (OutputStream) -> Unit
): String {
    val resolver = contentResolver
    // 僅寫入新建的檔案，文件提供者與 MediaStore 會處理同名檔案。
    val uri = (if (tree != null) {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        DocumentsContract.createDocument(resolver, parent, mime, name)
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    } else {
        return saveLegacyDownload(name, write)
    }) ?: throw IOException()

    try {
        (resolver.openOutputStream(uri) ?: throw IOException()).use(write)
        if (tree == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            if (resolver.update(uri, values, null, null) != 1) throw IOException()
        }
    } catch (failure: Exception) {
        runCatching {
            if (tree == null) resolver.delete(uri, null, null)
            else DocumentsContract.deleteDocument(resolver, uri)
        }
        throw failure
    }
    return runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: name
}

@Suppress("DEPRECATION")
private fun saveLegacyDownload(name: String, write: (OutputStream) -> Unit): String {
    val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    if (!folder.isDirectory && !folder.mkdirs()) throw IOException()
    val base = name.substringBeforeLast('.')
    val suffix = name.removePrefix(base)
    var file = File(folder, name)
    var index = 1
    while (!file.createNewFile()) {
        file = File(folder, "$base (${index++})$suffix")
    }
    try {
        file.outputStream().use(write)
    } catch (failure: Exception) {
        file.delete()
        throw failure
    }
    return file.name
}

private fun resolveDownloadMimeType(rawMimeType: String, extensionHint: String): String {
    val explicit = rawMimeType.trim()
    if (explicit.isNotBlank()) return explicit

    val ext = extensionHint.lowercase()
    if (ext == "epub") return "application/epub+zip"
    if (ext == "cbz") return "application/vnd.comicbook+zip"
    return ""
}

private fun buildFallbackFileName(
    action: OpdsViewModel.BookActionLink,
    normalizedUrl: String
): String {
    val guessedName = URLUtil.guessFileName(
        normalizedUrl,
        null,
        action.mimeType.ifBlank { null }
    ).ifBlank { "download" }

    val desiredExt = action.extensionHint.trim().lowercase()
    if (desiredExt.isBlank()) return guessedName

    val base = guessedName.substringBeforeLast('.').ifBlank { guessedName }
    return "$base.$desiredExt"
}

private fun extractFileNameFromContentDisposition(disposition: String): String? {
    if (disposition.isBlank()) return null

    val filenameStar = Regex("""filename\*\s*=\s*([^;]+)""", RegexOption.IGNORE_CASE)
        .find(disposition)
        ?.groupValues
        ?.getOrNull(1)
        ?.trim()
        ?.trim('"')
    if (!filenameStar.isNullOrBlank()) {
        val encodedPart = filenameStar.substringAfterLast('\'').replace("+", "%2B")
        val decoded = runCatching { URLDecoder.decode(encodedPart, Charsets.UTF_8.name()) }.getOrNull()
        if (!decoded.isNullOrBlank()) return decoded
    }

    val filename = Regex("""filename\s*=\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
        .find(disposition)
        ?.groupValues
        ?.getOrNull(1)
        ?: Regex("""filename\s*=\s*([^;]+)""", RegexOption.IGNORE_CASE)
            .find(disposition)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()

    return filename?.trim('"')?.takeIf { it.isNotBlank() }
}

private fun sanitizeFileName(name: String): String {
    return name
        .replace(Regex("[\\p{Cntrl}\\\\/:*?\"<>|]"), "_")
        .trim { it.isWhitespace() || it == '.' }
}
