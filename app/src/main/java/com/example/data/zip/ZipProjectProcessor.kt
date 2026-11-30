package com.example.data.zip

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.domain.model.ArchiveInspectionSummary
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ZipLimits(
    val maxRawZipBytes: Long = 350L * 1024 * 1024,
    val maxEntries: Int = 25_000,
    val maxTotalUncompressedBytes: Long = 1_200L * 1024 * 1024,
    val maxSingleEntryBytes: Long = 150L * 1024 * 1024,
    val maxExpansionRatio: Double = 120.0,
    val ratioCheckThresholdBytes: Long = 10L * 1024 * 1024,
    val maxStagingArchiveChunkBytes: Long = 22L * 1024 * 1024,
)

class ZipValidationException(message: String, cause: Throwable? = null) : Exception(message, cause)

object ZipProjectProcessor {

    private val CONFIG_SNIPPET_FILENAMES = setOf(
        "build.gradle",
        "build.gradle.kts",
        "settings.gradle",
        "settings.gradle.kts",
        "gradle.properties",
        "gradle-wrapper.properties",
        "libs.versions.toml",
        "androidmanifest.xml",
        "pubspec.yaml",
        "pubspec.lock",
        ".fvmrc",
        "fvm_config.json",
        "package.json",
        "package-lock.json",
        "yarn.lock",
        "pnpm-lock.yaml",
        "app.json",
        "app.config.js",
        "app.config.ts",
        ".nvmrc",
        "cmakelists.txt",
        "android.mk",
        "application.mk",
    )

    private val IGNORED_DIR_SEGMENTS = setOf(
        "__macosx",
        ".git",
        ".dart_tool",
        ".pub-cache",
        ".cxx",
        ".externalnativebuild",
        ".idea",
        ".expo",
        "node_modules",
        "build",
    )

    private val IGNORED_FILENAMES = setOf(
        ".ds_store",
        "thumbs.db",
        "local.properties",
    )

    fun queryUriMetadata(context: Context, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "project.zip"
        var size = 0L
        if (uri.scheme == "file" && uri.path != null) {
            val file = File(uri.path!!)
            if (file.isFile) {
                name = file.name
                size = file.length()
                return name to size
            }
        }
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        return name to size
    }

    fun inspectAndStageUri(
        context: Context,
        uri: Uri,
        stagingWorkDir: File,
        preferredRoot: String? = null,
        limits: ZipLimits = ZipLimits(),
    ): ArchiveInspectionSummary {
        val (fileName, reportedSize) = queryUriMetadata(context, uri)
        if (reportedSize > limits.maxRawZipBytes) {
            throw ZipValidationException(
                "Tanlangan ZIP fayl hajmi juda katta (${reportedSize / (1024 * 1024)} MB). Maksimal ruxsat etilgan hajm: ${limits.maxRawZipBytes / (1024 * 1024)} MB.",
            )
        }

        stagingWorkDir.deleteRecursively()
        stagingWorkDir.mkdirs()
        val copiedSource = File(stagingWorkDir, "source_input.zip")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(copiedSource).use { output ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > limits.maxRawZipBytes) {
                        throw ZipValidationException("ZIP fayl ruxsat etilgan maksimal hajmdan oshib ketdi.")
                    }
                    output.write(buf, 0, read)
                }
            }
        } ?: throw ZipValidationException("Tanlangan ZIP faylni ochib bo'lmadi.")

        return try {
            inspectAndStageFile(
                sourceZip = copiedSource,
                displayFileName = fileName,
                stagingWorkDir = stagingWorkDir,
                preferredRoot = preferredRoot,
                limits = limits,
            )
        } finally {
            copiedSource.delete()
        }
    }

    fun reanalyzeStagedArchive(
        stagedZipFile: File,
        sourceFileName: String,
        preferredRoot: String? = null,
        limits: ZipLimits = ZipLimits(),
    ): ArchiveInspectionSummary {
        if (!stagedZipFile.exists() || stagedZipFile.length() == 0L) {
            throw ZipValidationException("Saqlangan loyiha arxivi topilmadi. Iltimos, ZIP faylni qayta import qiling.")
        }
        val parentDir = stagedZipFile.parentFile
            ?: throw ZipValidationException("Ishchi papka topilmadi.")
        val tempInput = File(parentDir, "reanalyze_tmp.zip")
        stagedZipFile.copyTo(tempInput, overwrite = true)
        return try {
            inspectAndStageFile(
                sourceZip = tempInput,
                displayFileName = sourceFileName,
                stagingWorkDir = parentDir,
                preferredRoot = preferredRoot,
                limits = limits,
            )
        } finally {
            tempInput.delete()
        }
    }

    fun inspectAndStageFile(
        sourceZip: File,
        displayFileName: String = sourceZip.name,
        stagingWorkDir: File,
        preferredRoot: String? = null,
        limits: ZipLimits = ZipLimits(),
    ): ArchiveInspectionSummary {
        if (!sourceZip.exists() || sourceZip.length() == 0L) {
            throw ZipValidationException("Tanlangan ZIP fayl bo'sh yoki topilmadi.")
        }
        if (sourceZip.length() > limits.maxRawZipBytes) {
            throw ZipValidationException("ZIP fayl hajmi ruxsat etilgan chegaradan katta.")
        }

        verifyZipSignature(sourceZip)

        stagingWorkDir.mkdirs()
        val stagedZipFile = File(stagingWorkDir, "project.zip")
        val directFilesDir = File(stagingWorkDir, "files").apply {
            deleteRecursively()
            mkdirs()
        }

        val shaDigest = MessageDigest.getInstance("SHA-256")
        val cleanedPaths = mutableListOf<String>()
        val configTexts = mutableMapOf<String, String>()
        var totalRawEntries = 0
        var skippedGeneratedEntries = 0
        var cleanedUncompressedBytes = 0L
        var maxSingleCleanedFileBytes = 0L

        val buffer = ByteArray(64 * 1024)

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(stagedZipFile))).use { zos ->
                DigestInputStream(BufferedInputStream(FileInputStream(sourceZip)), shaDigest).use { dis ->
                    ZipInputStream(dis, Charsets.UTF_8).use { zis ->
                        while (true) {
                            val entry: ZipEntry = zis.nextEntry ?: break
                            totalRawEntries++
                            if (totalRawEntries > limits.maxEntries) {
                                throw ZipValidationException(
                                    "ZIP arxivda fayllar soni haddan tashqari ko'p (${limits.maxEntries}+). Arxiv bombasi yoki keraksiz build papkalari bo'lishi mumkin.",
                                )
                            }

                            val rawName = entry.name
                            validateEntryPathSafety(rawName)
                            val normalized = normalizeSafeRelativePath(rawName)

                            if (entry.isDirectory || normalized.isEmpty()) {
                                zis.closeEntry()
                                continue
                            }

                            if (shouldIgnoreEntry(normalized)) {
                                skippedGeneratedEntries++
                                drainEntry(zis, buffer, limits.maxSingleEntryBytes)
                                zis.closeEntry()
                                continue
                            }

                            val lowerName = normalized.substringAfterLast('/').lowercase(Locale.ROOT)
                            val captureSnippet = lowerName in CONFIG_SNIPPET_FILENAMES
                            val snippetBuffer = if (captureSnippet) ByteArrayOutputStream() else null

                            zos.putNextEntry(ZipEntry(normalized))
                            var entryBytes = 0L
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                entryBytes += read
                                cleanedUncompressedBytes += read

                                if (entryBytes > limits.maxSingleEntryBytes) {
                                    throw ZipValidationException("Arxivdagi bitta fayl juda katta ($normalized).")
                                }
                                if (cleanedUncompressedBytes > limits.maxTotalUncompressedBytes) {
                                    throw ZipValidationException("Ochilgan fayllar umumiy hajmi ruxsat etilgan chegaradan oshdi (Archive bomb himoyasi).")
                                }
                                if (cleanedUncompressedBytes > limits.ratioCheckThresholdBytes && sourceZip.length() > 0) {
                                    val ratio = cleanedUncompressedBytes.toDouble() / sourceZip.length().toDouble()
                                    if (ratio > limits.maxExpansionRatio) {
                                        throw ZipValidationException("Shubhali siqish nisbati aniqlandi (Archive bomb himoyasi).")
                                    }
                                }

                                zos.write(buffer, 0, read)
                                if (snippetBuffer != null && snippetBuffer.size() < 256 * 1024) {
                                    val take = minOf(read, 256 * 1024 - snippetBuffer.size())
                                    snippetBuffer.write(buffer, 0, take)
                                }
                            }
                            zos.closeEntry()
                            zis.closeEntry()

                            cleanedPaths.add(normalized)
                            if (entryBytes > maxSingleCleanedFileBytes) {
                                maxSingleCleanedFileBytes = entryBytes
                            }
                            if (snippetBuffer != null) {
                                configTexts[normalized] = snippetBuffer.toString(Charsets.UTF_8.name())
                            }
                        }
                    }
                }
            }
        } catch (e: ZipValidationException) {
            stagedZipFile.delete()
            directFilesDir.deleteRecursively()
            throw e
        } catch (e: Exception) {
            stagedZipFile.delete()
            directFilesDir.deleteRecursively()
            val msg = when (e) {
                is ZipException, is EOFException -> "ZIP fayl shikastlangan yoki to'liq emas."
                else -> "ZIP faylni tekshirishda xatolik: ${e.message ?: "Noma'lum xato"}"
            }
            throw ZipValidationException(msg, e)
        }

        if (totalRawEntries == 0 || cleanedPaths.isEmpty()) {
            stagedZipFile.delete()
            throw ZipValidationException("ZIP arxiv ichida foydali loyiha fayllari topilmadi.")
        }

        val shaHex = shaDigest.digest().joinToString("") { "%02x".format(it) }
        val detection = ProjectDetector.detect(
            scanned = ScannedProjectFiles(filePaths = cleanedPaths, configTexts = configTexts),
            preferredRoot = preferredRoot,
        )

        val useDirectGitTree = cleanedPaths.size <= 100 &&
            cleanedUncompressedBytes <= 10L * 1024 * 1024 &&
            maxSingleCleanedFileBytes <= 5L * 1024 * 1024

        if (useDirectGitTree) {
            extractCleanedFilesToDir(stagedZipFile, directFilesDir)
        } else {
            directFilesDir.deleteRecursively()
        }

        val chunkPaths = if (stagedZipFile.length() > limits.maxStagingArchiveChunkBytes) {
            splitArchiveIntoChunks(stagedZipFile, stagingWorkDir, limits.maxStagingArchiveChunkBytes)
        } else {
            emptyList()
        }

        return ArchiveInspectionSummary(
            sourceFileName = displayFileName,
            rawZipBytes = sourceZip.length(),
            zipSha256 = shaHex,
            totalRawEntries = totalRawEntries,
            cleanedFileCount = cleanedPaths.size,
            cleanedUncompressedBytes = cleanedUncompressedBytes,
            skippedGeneratedEntries = skippedGeneratedEntries,
            stagedZipPath = stagedZipFile.absolutePath,
            stagedZipBytes = stagedZipFile.length(),
            chunkPaths = chunkPaths,
            useDirectGitTree = useDirectGitTree,
            stagedRootDir = if (useDirectGitTree) directFilesDir.absolutePath else "",
            detection = detection,
        )
    }

    internal fun validateEntryPathSafety(entryName: String) {
        if (entryName.contains('\u0000')) {
            throw ZipValidationException("Xavfsizlik xatosi: arxiv ichida ruxsat etilmagan belgi mavjud.")
        }
        val unix = entryName.replace('\\', '/')
        if (unix.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(unix)) {
            throw ZipValidationException("Xavfsizlik xatosi: mutlaq yo'l (absolute path) ruxsat etilmaydi: $entryName")
        }
        val segments = unix.split('/')
        if (segments.any { it == ".." }) {
            throw ZipValidationException("Xavfsizlik xatosi (ZIP Slip): ruxsat etilmagan '../' yo'l aniqlandi: $entryName")
        }
    }

    private fun normalizeSafeRelativePath(entryName: String): String {
        return entryName.replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." }
            .joinToString("/")
    }

    internal fun shouldIgnoreEntry(normalizedPath: String): Boolean {
        val segments = normalizedPath.split('/')
        if (segments.isEmpty()) return true
        val fileName = segments.last().lowercase(Locale.ROOT)
        if (fileName in IGNORED_FILENAMES) return true

        val dirSegments = segments.dropLast(1).map { it.lowercase(Locale.ROOT) }
        for (i in dirSegments.indices) {
            val seg = dirSegments[i]
            if (seg == ".gradle") {
                val next = dirSegments.getOrNull(i + 1)
                if (next != "wrapper") return true
            }
            if (seg in IGNORED_DIR_SEGMENTS) return true
        }
        return false
    }

    private fun verifyZipSignature(file: File) {
        val header = ByteArray(4)
        FileInputStream(file).use { input ->
            val read = input.read(header)
            if (read < 4) {
                throw ZipValidationException("Fayl haqiqiy ZIP arxiv emas (hajmi juda kichik).")
            }
        }
        val isLocalFile = header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() && header[3] == 0x04.toByte()
        val isEmptyArchive = header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
            header[2] == 0x05.toByte() && header[3] == 0x06.toByte()
        if (!isLocalFile && !isEmptyArchive) {
            throw ZipValidationException("Tanlangan fayl haqiqiy ZIP arxiv emas (PK sarlavhasi topilmadi).")
        }
        if (isEmptyArchive) {
            throw ZipValidationException("Tanlangan ZIP arxiv bo'sh.")
        }
    }

    private fun drainEntry(zis: InputStream, buffer: ByteArray, maxBytes: Long) {
        var readTotal = 0L
        while (true) {
            val read = zis.read(buffer)
            if (read <= 0) break
            readTotal += read
            if (readTotal > maxBytes) break
        }
    }

    private fun extractCleanedFilesToDir(stagedZip: File, targetDir: File) {
        val canonicalRoot = targetDir.canonicalPath
        val buffer = ByteArray(32 * 1024)
        ZipInputStream(BufferedInputStream(FileInputStream(stagedZip)), Charsets.UTF_8).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory) {
                    val outFile = File(targetDir, entry.name)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot + File.separator)) {
                        throw ZipValidationException("Xavfsizlik xatosi: chiqarish yo'li tashqariga chiqdi.")
                    }
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out ->
                        while (true) {
                            val r = zis.read(buffer)
                            if (r <= 0) break
                            out.write(buffer, 0, r)
                        }
                    }
                }
                zis.closeEntry()
            }
        }
    }

    private fun splitArchiveIntoChunks(
        stagedZip: File,
        workDir: File,
        chunkSizeBytes: Long,
    ): List<String> {
        val paths = mutableListOf<String>()
        val buf = ByteArray(64 * 1024)
        FileInputStream(stagedZip).use { input ->
            var partIndex = 1
            while (true) {
                val partFile = File(workDir, String.format(Locale.US, "project.zip.%03d", partIndex))
                var written = 0L
                var anyBytes = false
                FileOutputStream(partFile).use { out ->
                    while (written < chunkSizeBytes) {
                        val toRead = minOf(buf.size.toLong(), chunkSizeBytes - written).toInt()
                        val r = input.read(buf, 0, toRead)
                        if (r <= 0) break
                        anyBytes = true
                        out.write(buf, 0, r)
                        written += r
                    }
                }
                if (!anyBytes) {
                    partFile.delete()
                    break
                }
                paths.add(partFile.absolutePath)
                partIndex++
            }
        }
        return paths
    }
}
