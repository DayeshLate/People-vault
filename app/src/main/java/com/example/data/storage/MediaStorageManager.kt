package com.example.data.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

data class ImportedMediaResult(
    val relativePath: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
)

class MediaStorageManager(private val context: Context) {

    val vaultRootDir: File
        get() = File(context.filesDir, "vault_media").apply { mkdirs() }

    /**
     * Resolves a stored relative path inside [vaultRootDir] while blocking any path traversal.
     */
    fun resolveSafeFile(relativePath: String?): File? {
        if (relativePath.isNullOrBlank()) return null
        val baseCanonical = vaultRootDir.canonicalPath
        val candidate = File(vaultRootDir, relativePath)
        val candidateCanonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        if (!candidateCanonical.startsWith(baseCanonical + File.separator)) {
            return null
        }
        return candidate.takeIf { it.exists() && it.isFile }
    }

    /**
     * Allocates a safe target file path inside [vaultRootDir] for restoring backups or creating media.
     */
    fun allocateSafeTargetFile(relativePath: String): File? {
        if (relativePath.isBlank()) return null
        val baseCanonical = vaultRootDir.canonicalPath
        val sanitized = relativePath.replace('\\', '/').trimStart('/')
        val candidate = File(vaultRootDir, sanitized)
        val candidateCanonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        if (!candidateCanonical.startsWith(baseCanonical + File.separator)) {
            return null
        }
        candidate.parentFile?.mkdirs()
        return candidate
    }

    suspend fun importUriToPersonMedia(
        uri: Uri,
        personUuid: String,
        rolePrefix: String,
    ): ImportedMediaResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val rawName = queryDisplayName(uri) ?: rolePrefix
        val detectedMime = resolver.getType(uri)
            ?: guessMimeFromName(rawName)
            ?: "application/octet-stream"
        val ext = extensionForMime(detectedMime, rawName)
        val safePersonDir = sanitizeSegment(personUuid)
        val fileName = "${sanitizeSegment(rolePrefix)}_${UUID.randomUUID().toString().take(8)}.$ext"
        val relativePath = "persons/$safePersonDir/$fileName"
        val targetFile = allocateSafeTargetFile(relativePath)
            ?: throw IOException("Failed to allocate storage path")

        resolver.openInputStream(uri)?.use { input ->
            targetFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: throw IOException("Unable to open selected file")

        ImportedMediaResult(
            relativePath = relativePath,
            displayName = stripExtension(rawName).ifBlank { rolePrefix },
            mimeType = detectedMime,
            sizeBytes = targetFile.length(),
        )
    }

    suspend fun exportFileToUri(relativePath: String, destinationUri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            val source = resolveSafeFile(relativePath) ?: return@withContext false
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                source.inputStream().use { input ->
                    input.copyTo(out)
                }
                true
            } ?: false
        }

    fun deleteRelativeFile(relativePath: String?) {
        val file = resolveSafeFile(relativePath) ?: return
        runCatching { file.delete() }
    }

    fun deletePersonDirectory(personUuid: String) {
        val safeDir = File(vaultRootDir, "persons/${sanitizeSegment(personUuid)}")
        val baseCanonical = vaultRootDir.canonicalPath
        val dirCanonical = runCatching { safeDir.canonicalPath }.getOrNull() ?: return
        if (dirCanonical.startsWith(baseCanonical + File.separator) && safeDir.exists()) {
            safeDir.deleteRecursively()
        }
    }

    fun clearAllMedia() {
        if (vaultRootDir.exists()) {
            vaultRootDir.deleteRecursively()
            vaultRootDir.mkdirs()
        }
    }

    suspend fun calculateTotalMediaBytes(): Long = withContext(Dispatchers.IO) {
        if (!vaultRootDir.exists()) return@withContext 0L
        vaultRootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        }.getOrNull()
    }

    private fun guessMimeFromName(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isBlank()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    private fun extensionForMime(mime: String, rawName: String): String {
        val fromMime = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
        if (!fromMime.isNullOrBlank()) return fromMime
        val fromName = rawName.substringAfterLast('.', "").lowercase()
        return if (fromName.matches(Regex("[a-z0-9]{1,5}"))) fromName else "bin"
    }

    private fun stripExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    companion object {
        fun sanitizeSegment(input: String): String {
            return input.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .trim('_')
                .ifBlank { "item" }
        }
    }
}
