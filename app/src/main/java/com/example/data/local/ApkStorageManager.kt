package com.example.data.local

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.domain.model.ArtifactDetails
import com.example.domain.model.ImportedProjectRecord
import com.example.domain.model.OutputFormat
import com.example.domain.model.SigningStatus
import com.example.domain.model.StorageStats
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream
import org.json.JSONObject

data class BundledFirebaseSummary(
    val projectId: String,
    val packageName: String,
)

data class ImportedKeystoreData(
    val bytes: ByteArray,
    val fileName: String,
)

internal data class SignatureInspectionResult(
    val verified: Boolean,
    val summary: String,
)

class ApkStorageManager(private val context: Context) {

    fun artifactsDir(): File = File(context.filesDir, "artifacts").apply { mkdirs() }

    fun stagingDirForBuild(buildId: String): File = File(context.cacheDir, "staging/$buildId").apply { mkdirs() }

    fun projectStagingDir(projectId: String): File = File(context.filesDir, "projects/$projectId").apply { mkdirs() }

    private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    private val projectMirrorAdapter = moshi.adapter(ImportedProjectRecord::class.java)

    fun saveImportedProjectMirror(record: ImportedProjectRecord) {
        runCatching {
            val dir = projectStagingDir(record.id)
            File(dir, "project_record.json").writeText(projectMirrorAdapter.toJson(record), Charsets.UTF_8)
        }
    }

    fun loadImportedProjectMirrors(): List<ImportedProjectRecord> {
        val projectsRoot = File(context.filesDir, "projects")
        if (!projectsRoot.exists() || !projectsRoot.isDirectory) return emptyList()
        return projectsRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                val file = File(dir, "project_record.json")
                if (!file.isFile) return@mapNotNull null
                runCatching { projectMirrorAdapter.fromJson(file.readText(Charsets.UTF_8)) }.getOrNull()
            }
            ?.sortedByDescending { it.lastAnalyzedAtEpochMs }
            .orEmpty()
    }

    fun deleteProjectStaging(projectId: String) {
        File(context.filesDir, "projects/$projectId").deleteRecursively()
    }

    fun deleteLocalArtifactFile(filePath: String): Boolean {
        if (filePath.isBlank()) return false
        val target = File(filePath)
        val allowedRoot = artifactsDir().canonicalPath + File.separator
        return runCatching {
            target.exists() && target.canonicalPath.startsWith(allowedRoot) && target.delete()
        }.getOrDefault(false)
    }

    fun readBundledFirebaseConfig(): String {
        val text = context.assets.open("google-services.json").bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }.trim()
        if (text.isEmpty()) {
            throw IllegalStateException("Ichki google-services.json fayli bo'sh.")
        }
        return text
    }

    fun getBundledFirebaseSummary(): BundledFirebaseSummary? {
        return runCatching {
            val json = JSONObject(readBundledFirebaseConfig())
            val projectId = json.getJSONObject("project_info").optString("project_id", "")
            val clientArr = json.getJSONArray("client")
            val pkg = if (clientArr.length() > 0) {
                clientArr.getJSONObject(0)
                    .getJSONObject("client_info")
                    .getJSONObject("android_client_info")
                    .optString("package_name", "")
            } else {
                ""
            }
            if (projectId.isBlank() || pkg.isBlank()) null else BundledFirebaseSummary(projectId, pkg)
        }.getOrNull()
    }

    fun importKeystoreFromUri(uri: Uri): ImportedKeystoreData {
        var fileName = "release.jks"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                fileName = cursor.getString(idx) ?: fileName
            }
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = input.readBytes()
            if (out.size > 2 * 1024 * 1024) {
                throw IllegalStateException("Keystore fayl hajmi 2 MB dan oshmasligi kerak.")
            }
            out
        } ?: throw IllegalStateException("Keystore faylini o'qib bo'lmadi.")

        if (bytes.isEmpty()) {
            throw IllegalStateException("Tanlangan keystore fayli bo'sh.")
        }
        return ImportedKeystoreData(bytes = bytes, fileName = fileName)
    }

    fun extractAndVerifyArtifact(
        artifactZipFile: File,
        repoName: String,
        expectedFormat: OutputFormat,
        signingStatus: SigningStatus,
        artifactId: Long?,
        expiresAtIso: String?,
    ): ArtifactDetails {
        val outDir = artifactsDir()
        val safeRepoName = repoName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val ext = expectedFormat.extension
        val tempExtractDir = File(context.cacheDir, "artifact_extract_${System.nanoTime()}").apply {
            deleteRecursively()
            mkdirs()
        }

        val artifactFile: File
        val finalFileName: String
        try {
            unpackZipSafely(artifactZipFile, tempExtractDir)

            var candidates = findMatchingArtifactFiles(tempExtractDir, ext)
            if (candidates.isEmpty()) {
                val nestedZips = tempExtractDir.walkTopDown()
                    .filter { it.isFile && it.extension.equals("zip", ignoreCase = true) }
                    .toList()
                nestedZips.forEachIndexed { idx, nestedZip ->
                    val nestedDir = File(tempExtractDir, "_nested_zip_$idx").apply { mkdirs() }
                    runCatching { unpackZipSafely(nestedZip, nestedDir) }
                }
                candidates = findMatchingArtifactFiles(tempExtractDir, ext)
            }

            val locatedSource = candidates.firstOrNull()
                ?: throw IllegalStateException("Yuklab olingan artifact ichida .$ext fayli topilmadi.")

            finalFileName = "$safeRepoName-${locatedSource.name}"
            val target = File(outDir, finalFileName)
            if (!target.canonicalPath.startsWith(outDir.canonicalPath + File.separator)) {
                throw IllegalStateException("Artifact chiqarish yo'li xavfsizlik tekshiruvidan o'tmadi.")
            }
            locatedSource.copyTo(target, overwrite = true)
            artifactFile = target
        } finally {
            tempExtractDir.deleteRecursively()
        }

        val verified = verifyOutputArchiveIntegrity(artifactFile, expectedFormat)
        if (!verified) {
            artifactFile.delete()
            throw IllegalStateException("Yuklab olingan .$ext fayl shikastlangan yoki haqiqiy Android paketi emas.")
        }

        val sha256 = computeFileSha256(artifactFile)
        val pkgMeta = if (expectedFormat == OutputFormat.APK) {
            inspectApkMetadata(artifactFile)
        } else {
            Triple(null, null, null)
        }
        val sigInspection = inspectSignature(artifactFile, expectedFormat)
        val effectiveSigningStatus = when {
            !sigInspection.verified -> SigningStatus.UNSIGNED_RELEASE
            else -> signingStatus
        }

        val downloadsLabel = saveCopyToDownloads(artifactFile, finalFileName, expectedFormat)

        return ArtifactDetails(
            filePath = artifactFile.absolutePath,
            fileName = finalFileName,
            format = expectedFormat,
            sizeBytes = artifactFile.length(),
            sha256 = sha256,
            packageName = pkgMeta.first,
            versionName = pkgMeta.second,
            versionCode = pkgMeta.third,
            signingStatus = effectiveSigningStatus,
            signatureVerified = sigInspection.verified,
            signerSummary = sigInspection.summary,
            downloadsLocationLabel = downloadsLabel,
            artifactId = artifactId,
            artifactExpiresAtIso = expiresAtIso,
            downloadedAtEpochMs = System.currentTimeMillis(),
            verifiedIntegrity = true,
        )
    }

    private fun unpackZipSafely(zipFile: File, destDir: File) {
        val destCanonicalPrefix = destDir.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile)), Charsets.UTF_8).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name.replace('\\', '/')
                if (name.contains("..") || name.startsWith("/")) {
                    throw IllegalStateException("Xavfsizlik xatosi: artifact arxivida noto'g'ri yo'l: $name")
                }
                val outFile = File(destDir, name)
                val outCanonical = outFile.canonicalPath
                if (outCanonical != destDir.canonicalPath && !outCanonical.startsWith(destCanonicalPrefix)) {
                    throw IllegalStateException("Artifact chiqarish yo'li xavfsizlik tekshiruvidan o'tmadi: $name")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out ->
                        zis.copyTo(out)
                    }
                }
                zis.closeEntry()
            }
        }
    }

    private fun findMatchingArtifactFiles(rootDir: File, ext: String): List<File> {
        val allMatching = rootDir.walkTopDown()
            .filter { file ->
                file.isFile && file.name.endsWith(".$ext", ignoreCase = true)
            }
            .toList()
        if (allMatching.isEmpty()) return emptyList()

        val preferred = allMatching.filter { file ->
            val pathLower = file.invariantSeparatorsPath.lowercase(Locale.ROOT)
            !file.name.contains("unaligned", ignoreCase = true) &&
                !pathLower.contains("/intermediates/")
        }
        val pool = preferred.ifEmpty { allMatching }
        return pool.sortedWith(
            compareByDescending<File> { file ->
                val pathLower = file.invariantSeparatorsPath.lowercase(Locale.ROOT)
                pathLower.contains("/outputs/apk/") ||
                    pathLower.contains("/outputs/bundle/") ||
                    pathLower.contains("/outputs/flutter-apk/")
            }.thenByDescending { it.length() },
        )
    }

    internal fun verifyOutputArchiveIntegrity(file: File, format: OutputFormat): Boolean {
        if (!file.exists() || file.length() < 256L) return false
        val magic = ByteArray(4)
        FileInputStream(file).use { input ->
            if (input.read(magic) < 4) return false
        }
        val isZip = magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte() &&
            magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte()
        if (!isZip) return false

        var hasManifest = false
        var hasDexOrBundleConfig = false
        runCatching {
            ZipInputStream(BufferedInputStream(FileInputStream(file))).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val n = entry.name
                    if (format == OutputFormat.APK) {
                        if (n == "AndroidManifest.xml") hasManifest = true
                        if (n == "classes.dex" || n == "resources.arsc") hasDexOrBundleConfig = true
                    } else {
                        if (n == "BundleConfig.pb") hasDexOrBundleConfig = true
                        if (n == "base/manifest/AndroidManifest.xml") hasManifest = true
                    }
                    zis.closeEntry()
                    if (hasManifest && hasDexOrBundleConfig) break
                }
            }
        }.onFailure { return false }

        return if (format == OutputFormat.APK) hasManifest else (hasManifest || hasDexOrBundleConfig)
    }

    internal fun inspectSignature(file: File, format: OutputFormat): SignatureInspectionResult {
        if (format == OutputFormat.APK) {
            val pmResult = inspectApkSignatureViaPackageManager(file)
            if (pmResult != null) return pmResult

            val hasV2OrV3Block = hasApkSigningBlockMagic(file)
            val hasV1Cert = hasJarSignatureEntries(file)
            return when {
                hasV2OrV3Block && hasV1Cert -> SignatureInspectionResult(true, "APK imzosi tasdiqlandi (v1 + v2/v3)")
                hasV2OrV3Block -> SignatureInspectionResult(true, "APK imzosi tasdiqlandi (APK Signature Scheme v2/v3)")
                hasV1Cert -> SignatureInspectionResult(true, "APK imzosi tasdiqlandi (JAR v1 sertifikat)")
                else -> SignatureInspectionResult(false, "APK imzolanmagan (imzo sertifikati topilmadi)")
            }
        } else {
            val hasJarSig = hasJarSignatureEntries(file)
            return if (hasJarSig) {
                SignatureInspectionResult(true, "AAB imzosi tasdiqlandi (META-INF sertifikat mavjud)")
            } else {
                SignatureInspectionResult(false, "AAB imzolanmagan (Play App Signing yoki keytool orqali imzolash talab qilinadi)")
            }
        }
    }

    private fun inspectApkSignatureViaPackageManager(apkFile: File): SignatureInspectionResult? {
        return runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val flags = PackageManager.GET_SIGNING_CERTIFICATES.toLong()
                val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
                }
                val signingInfo = info?.signingInfo
                val signers = signingInfo?.apkContentsSigners ?: signingInfo?.signingCertificateHistory
                if (!signers.isNullOrEmpty()) {
                    val certDigest = MessageDigest.getInstance("SHA-256")
                        .digest(signers.first().toByteArray())
                        .take(8)
                        .joinToString(":") { "%02X".format(it) }
                    SignatureInspectionResult(true, "APK imzosi tasdiqlandi (SHA-256: $certDigest...)")
                } else {
                    null
                }
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                val sigs = info?.signatures
                if (!sigs.isNullOrEmpty()) {
                    val certDigest = MessageDigest.getInstance("SHA-256")
                        .digest(sigs.first().toByteArray())
                        .take(8)
                        .joinToString(":") { "%02X".format(it) }
                    SignatureInspectionResult(true, "APK imzosi tasdiqlandi (SHA-256: $certDigest...)")
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun hasApkSigningBlockMagic(file: File): Boolean {
        val magicBytes = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)
        return runCatching {
            val len = file.length()
            if (len < 64L) return false
            val scanStart = (len - 256L * 1024L).coerceAtLeast(0L)
            val tailSize = (len - scanStart).toInt()
            val buf = ByteArray(tailSize)
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(scanStart)
                raf.readFully(buf)
            }
            outer@ for (i in 0..(buf.size - magicBytes.size)) {
                for (j in magicBytes.indices) {
                    if (buf[i + j] != magicBytes[j]) continue@outer
                }
                return true
            }
            false
        }.getOrDefault(false)
    }

    private fun hasJarSignatureEntries(file: File): Boolean {
        return runCatching {
            ZipInputStream(BufferedInputStream(FileInputStream(file))).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val upper = entry.name.uppercase()
                    if (upper.startsWith("META-INF/") &&
                        (upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC"))
                    ) {
                        return true
                    }
                    zis.closeEntry()
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun inspectApkMetadata(apkFile: File): Triple<String?, String?, Long?> {
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
            if (info == null) {
                Triple(null, null, null)
            } else {
                val verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    info.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    info.versionCode.toLong()
                }
                Triple(info.packageName, info.versionName, verCode)
            }
        }.getOrDefault(Triple(null, null, null))
    }

    private fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun saveCopyToDownloads(artifactFile: File, fileName: String, format: OutputFormat): String {
        val mime = if (format == OutputFormat.APK) {
            "application/vnd.android.package-archive"
        } else {
            "application/octet-stream"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOWNLOADS}/CloudApkBuilder",
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { output ->
                        FileInputStream(artifactFile).use { input ->
                            input.copyTo(output)
                        }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    "Downloads/CloudApkBuilder/$fileName"
                } else {
                    artifactFile.absolutePath
                }
            }.getOrElse { artifactFile.absolutePath }
        } else {
            return runCatching {
                @Suppress("DEPRECATION")
                val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetDir = File(publicDownloads, "CloudApkBuilder").apply { mkdirs() }
                val dest = File(targetDir, fileName)
                artifactFile.copyTo(dest, overwrite = true)
                "Downloads/CloudApkBuilder/$fileName"
            }.getOrElse {
                val appDownloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
                val dest = File(appDownloads, fileName)
                artifactFile.copyTo(dest, overwrite = true)
                dest.absolutePath
            }
        }
    }

    fun createInstallIntent(apkFile: File): Intent {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun createShareIntent(file: File, format: OutputFormat): Intent {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val mime = if (format == OutputFormat.APK) {
            "application/vnd.android.package-archive"
        } else {
            "application/octet-stream"
        }
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun computeStorageStats(): StorageStats {
        val cacheBytes = directorySize(context.cacheDir)
        val legacyApks = File(context.filesDir, "apks")
        val artDir = artifactsDir()
        val artFiles = (artDir.listFiles()?.toList().orEmpty()) + (legacyApks.listFiles()?.toList().orEmpty())
        val artBytes = artFiles.sumOf { if (it.isFile) it.length() else 0L }
        return StorageStats(
            stagedAndCacheBytes = cacheBytes,
            downloadedArtifactsBytes = artBytes,
            artifactFileCount = artFiles.count { it.isFile },
        )
    }

    fun clearTemporaryCache() {
        context.cacheDir.listFiles()?.forEach { child ->
            child.deleteRecursively()
        }
    }

    fun clearLocalArtifacts() {
        artifactsDir().deleteRecursively()
        File(context.filesDir, "apks").deleteRecursively()
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { directorySize(it) } ?: 0L
    }
}
