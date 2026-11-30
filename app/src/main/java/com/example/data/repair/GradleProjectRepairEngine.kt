package com.example.data.repair

import com.example.domain.model.RepairKind
import com.example.domain.model.RepairRecord
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ToolchainCompatibility(
    val recommendedGradleVersion: String,
    val recommendedJavaVersion: String,
    val reasonUz: String,
)

data class DebugSigningInspection(
    val hasBrokenDebugSigning: Boolean,
    val affectedFiles: List<String>,
    val reasons: List<String>,
)

object GradleProjectRepairEngine {

    private val gradleFileNames = setOf("build.gradle", "build.gradle.kts")
    private val skipDirs = setOf(".git", "build", "node_modules", ".dart_tool", ".cxx", ".idea")

    fun selectCompatibleToolchain(
        agpVersion: String?,
        kotlinVersion: String?,
        existingGradleVersion: String?,
        detectedJavaVersion: String?,
        compileSdk: String? = null,
    ): ToolchainCompatibility {
        val agpParts = parseMajorMinor(agpVersion)
        val agpMajor = agpParts.first
        val agpMinor = agpParts.second
        val compileSdkInt = compileSdk?.trim()?.toIntOrNull()

        val minGradle = when {
            agpMajor == null -> if (compileSdkInt != null && compileSdkInt >= 35) "8.11.1" else "8.7"
            agpMajor >= 9 -> "9.3.1"
            agpMajor == 8 && agpMinor >= 9 -> "8.11.1"
            agpMajor == 8 && agpMinor >= 7 -> "8.9"
            agpMajor == 8 && agpMinor >= 4 -> "8.7"
            agpMajor == 8 -> "8.4"
            agpMajor == 7 -> "7.6.4"
            else -> "8.7"
        }

        val effectiveGradle = if (!existingGradleVersion.isNullOrBlank() &&
            compareSemVer(existingGradleVersion.trim(), minGradle) >= 0
        ) {
            existingGradleVersion.trim()
        } else {
            minGradle
        }

        val requiresJava21 = detectedJavaVersion?.trim() == "21" ||
            (agpMajor != null && agpMajor >= 9) ||
            (compileSdkInt != null && compileSdkInt >= 35) ||
            compareSemVer(effectiveGradle, "9.0") >= 0

        val recommendedJava = when {
            requiresJava21 -> "21"
            detectedJavaVersion?.trim() == "17" -> "17"
            detectedJavaVersion?.trim() == "11" && (agpMajor == null || agpMajor < 8) -> "11"
            else -> "17"
        }

        val kotlinNote = if (!kotlinVersion.isNullOrBlank()) " va Kotlin $kotlinVersion" else ""
        val reason = if (!agpVersion.isNullOrBlank()) {
            "AGP $agpVersion$kotlinNote uchun Gradle $effectiveGradle va JDK $recommendedJava mos keladi."
        } else {
            "Android build uchun Gradle $effectiveGradle va JDK $recommendedJava tavsiya etiladi."
        }
        return ToolchainCompatibility(
            recommendedGradleVersion = effectiveGradle,
            recommendedJavaVersion = recommendedJava,
            reasonUz = reason,
        )
    }

    fun inspectDebugSigningIssues(
        configTexts: Map<String, String>,
        allProjectPaths: List<String>,
    ): DebugSigningInspection {
        val normalizedPaths = allProjectPaths.map { it.trimStart('/').replace('\\', '/') }
        val affected = mutableListOf<String>()
        val reasons = mutableListOf<String>()

        configTexts.entries
            .filter { (path, _) ->
                val name = path.substringAfterLast('/').lowercase(Locale.ROOT)
                name in gradleFileNames
            }
            .sortedBy { it.key }
            .forEach { (path, text) ->
                val fileDir = path.substringBeforeLast('/', "")
                val assessment = assessGradleText(text) { relKeystore ->
                    hasKeystorePathInList(normalizedPaths, fileDir, relKeystore)
                }
                if (assessment.isBroken) {
                    affected.add(path)
                    reasons.addAll(assessment.reasons)
                }
            }

        return DebugSigningInspection(
            hasBrokenDebugSigning = affected.isNotEmpty(),
            affectedFiles = affected.distinct(),
            reasons = reasons.distinct(),
        )
    }

    fun repairDirectory(rootDir: File): List<RepairRecord> {
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()
        val repairs = mutableListOf<RepairRecord>()

        // 1. Inspect and repair all *.gradle / *.gradle.kts files across root, modules, buildSrc, android/
        val gradleFiles = rootDir.walkTopDown()
            .onEnter { dir -> dir.name.lowercase(Locale.ROOT) !in skipDirs }
            .filter { it.isFile && it.name.lowercase(Locale.ROOT) in gradleFileNames }
            .toList()

        for (file in gradleFiles) {
            val original = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
            val projectRoot = inferProjectRootForGradleFile(rootDir, file)
            val isKotlinDsl = file.name.endsWith(".kts", ignoreCase = true)
            val repaired = repairGradleText(
                content = original,
                isKotlinDsl = isKotlinDsl,
                keystoreExists = { ref -> keystoreExistsOnDisk(projectRoot, file.parentFile ?: rootDir, ref) },
            )
            if (repaired != original) {
                file.writeText(repaired, Charsets.UTF_8)
                val relPath = file.relativeTo(rootDir).invariantSeparatorsPath
                repairs.add(
                    RepairRecord(
                        kind = RepairKind.DEBUG_SIGNING_CONFIG,
                        filePath = relPath,
                        descriptionUz = "$relPath ichidagi yo'q debug.keystore / debugConfig imzolash sozlamasi standart AGP debug imzolashga almashtirildi.",
                    ),
                )
            }
        }

        // 2. Strip hardcoded local machine paths (sdk.dir / ndk.dir / Windows or macOS paths) from local.properties
        val localPropsFiles = rootDir.walkTopDown()
            .onEnter { dir -> dir.name.lowercase(Locale.ROOT) !in skipDirs }
            .filter { it.isFile && it.name.equals("local.properties", ignoreCase = true) }
            .toList()
        for (lp in localPropsFiles) {
            val originalLines = runCatching { lp.readLines(Charsets.UTF_8) }.getOrNull() ?: continue
            val filteredLines = originalLines.filterNot { line ->
                val trimmed = line.trim()
                trimmed.startsWith("sdk.dir", ignoreCase = true) ||
                    trimmed.startsWith("ndk.dir", ignoreCase = true) ||
                    trimmed.contains(":\\") ||
                    trimmed.contains("/Users/")
            }
            if (filteredLines.size != originalLines.size) {
                val relPath = lp.relativeTo(rootDir).invariantSeparatorsPath
                val meaningfulRemaining = filteredLines.any { it.isNotBlank() && !it.trim().startsWith("#") }
                val changed = if (!meaningfulRemaining) {
                    lp.delete()
                } else {
                    lp.writeText(filteredLines.joinToString("\n") + "\n", Charsets.UTF_8)
                    true
                }
                if (changed) {
                    repairs.add(
                        RepairRecord(
                            kind = RepairKind.STRAY_LOCAL_PROPERTIES,
                            filePath = relPath,
                            descriptionUz = "Mahalliy kompyuter SDK/NDK yo'lini ko'rsatuvchi $relPath tozalandi (bulutda ANDROID_HOME ishlatiladi).",
                        ),
                    )
                }
            }
        }

        return repairs
    }

    fun repairStagedZip(
        stagedZipFile: File,
        stagingWorkDir: File,
        chunkSizeBytes: Long,
    ): Pair<List<RepairRecord>, List<String>> {
        if (!stagedZipFile.exists()) return emptyList<RepairRecord>() to emptyList()
        val tempExtract = File(stagingWorkDir, "repair_tmp_${System.nanoTime()}").apply {
            deleteRecursively()
            mkdirs()
        }
        return try {
            extractZipSafe(stagedZipFile, tempExtract)
            val repairs = repairDirectory(tempExtract)
            if (repairs.isNotEmpty()) {
                val updatedZip = File(stagingWorkDir, "project.repaired.zip")
                repackZip(tempExtract, updatedZip)
                if (!updatedZip.renameTo(stagedZipFile)) {
                    updatedZip.copyTo(stagedZipFile, overwrite = true)
                    updatedZip.delete()
                }
            }
            val updatedChunks = if (stagedZipFile.length() > chunkSizeBytes) {
                cleanupOldChunks(stagingWorkDir)
                splitIntoChunks(stagedZipFile, stagingWorkDir, chunkSizeBytes)
            } else {
                emptyList()
            }
            repairs to updatedChunks
        } finally {
            tempExtract.deleteRecursively()
        }
    }

    internal fun repairGradleText(
        content: String,
        isKotlinDsl: Boolean,
        keystoreExists: (String) -> Boolean,
    ): String {
        val assessment = assessGradleText(content, keystoreExists)
        if (!assessment.isBroken) return content

        var updated = content
        val defaultDebugRef = if (isKotlinDsl) "signingConfigs.getByName(\"debug\")" else "signingConfigs.debug"

        // 1. Inside signingConfigs { ... }, strip broken debugConfig blocks and broken debug overrides pointing to missing debug.keystore
        updated = transformNamedBlock(updated, "signingConfigs") { body ->
            var inner = body
            inner = removeNamedBlock(inner, """create("debugConfig")""")
            inner = removeNamedBlock(inner, """create('debugConfig')""")
            inner = removeNamedBlock(inner, """register("debugConfig")""")
            inner = removeNamedBlock(inner, """register('debugConfig')""")
            inner = removeNamedBlock(inner, "debugConfig")

            if (assessment.hasBrokenCustomDebugBlock) {
                inner = removeNamedBlockIfMatches(inner, """create("debug")""") { blk ->
                    blockReferencesMissingDebugKeystore(blk, keystoreExists)
                }
                inner = removeNamedBlockIfMatches(inner, """create('debug')""") { blk ->
                    blockReferencesMissingDebugKeystore(blk, keystoreExists)
                }
                inner = removeNamedBlockIfMatches(inner, "debug") { blk ->
                    blockReferencesMissingDebugKeystore(blk, keystoreExists)
                }
            }
            inner
        }

        // If signingConfigs { ... } became completely empty (only whitespace/comments), remove the whole block cleanly
        updated = removeEmptyNamedBlock(updated, "signingConfigs")

        // 2. Replace debugConfig references with standard AGP debug signing
        updated = updated
            .replace(Regex("""signingConfigs\.getByName\(\s*["']debugConfig["']\s*\)"""), defaultDebugRef)
            .replace(Regex("""signingConfigs\.findByName\(\s*["']debugConfig["']\s*\)"""), defaultDebugRef)
            .replace(Regex("""signingConfigs\.named\(\s*["']debugConfig["']\s*\)\.get\(\)"""), defaultDebugRef)
            .replace(Regex("""signingConfigs\.debugConfig\b"""), defaultDebugRef)

        // 3. Inside buildTypes -> debug, remove any direct storeFile = file("...debug.keystore") pointing to missing keystore
        if (assessment.hasMissingDebugStoreFile) {
            updated = transformNamedBlock(updated, "buildTypes") { btBody ->
                transformNamedBlock(btBody, "debug") { dbgBody ->
                    dbgBody.replace(
                        Regex("""(?m)^[ \t]*signingConfig\s*(?:=|\s)\s*signingConfigs\.(?:getByName|findByName)\(\s*["'][^"']*debugConfig["']\s*\)\s*$"""),
                        if (isKotlinDsl) "            signingConfig = signingConfigs.getByName(\"debug\")" else "            signingConfig signingConfigs.debug",
                    )
                }
            }
        }

        // Normalize excess blank lines introduced by block removal
        updated = updated.replace(Regex("""\n{3,}"""), "\n\n")
        return updated
    }

    private data class GradleAssessment(
        val isBroken: Boolean,
        val hasBrokenCustomDebugBlock: Boolean,
        val hasMissingDebugStoreFile: Boolean,
        val reasons: List<String>,
    )

    private fun assessGradleText(
        text: String,
        keystoreExists: (String) -> Boolean,
    ): GradleAssessment {
        val reasons = mutableListOf<String>()
        var hasBrokenDebugConfig = false
        var hasBrokenCustomDebug = false
        var hasMissingDebugStoreFile = false

        val hasDebugConfigKeyword = Regex("""\bdebugConfig\b""").containsMatchIn(text)
        val signingConfigsBody = extractNamedBlockBody(text, "signingConfigs")

        if (hasDebugConfigKeyword) {
            val debugConfigBlock = signingConfigsBody?.let {
                extractNamedBlockBody(it, """create("debugConfig")""")
                    ?: extractNamedBlockBody(it, """create('debugConfig')""")
                    ?: extractNamedBlockBody(it, "debugConfig")
            }
            val storeRef = debugConfigBlock?.let { extractStoreFileRef(it) }
            if (storeRef == null || !keystoreExists(storeRef)) {
                hasBrokenDebugConfig = true
                hasMissingDebugStoreFile = true
                reasons.add("debugConfig imzolash konfiguratsiyasi mavjud bo'lmagan '${storeRef ?: "debug.keystore"}' fayliga bog'langan.")
            }
        }

        if (signingConfigsBody != null) {
            val customDebugBlock = extractNamedBlockBody(signingConfigsBody, """create("debug")""")
                ?: extractNamedBlockBody(signingConfigsBody, """create('debug')""")
                ?: extractNamedBlockBody(signingConfigsBody, "debug")
            if (customDebugBlock != null && blockReferencesMissingDebugKeystore(customDebugBlock, keystoreExists)) {
                hasBrokenCustomDebug = true
                hasMissingDebugStoreFile = true
                reasons.add("signingConfigs.debug mavjud bo'lmagan debug.keystore faylini ko'rsatmoqda.")
            }
        }

        return GradleAssessment(
            isBroken = hasBrokenDebugConfig || hasBrokenCustomDebug,
            hasBrokenCustomDebugBlock = hasBrokenCustomDebug,
            hasMissingDebugStoreFile = hasMissingDebugStoreFile,
            reasons = reasons,
        )
    }

    private fun blockReferencesMissingDebugKeystore(
        blockBody: String,
        keystoreExists: (String) -> Boolean,
    ): Boolean {
        val ref = extractStoreFileRef(blockBody) ?: return false
        if (!ref.contains("debug.keystore", ignoreCase = true) && !blockBody.contains("debug", ignoreCase = true)) {
            return false
        }
        return !keystoreExists(ref)
    }

    private fun extractStoreFileRef(blockBody: String): String? {
        val m = Regex("""storeFile\s*(?:=|\s)\s*(?:rootProject\.)?file\(\s*["']([^"']+)["']\s*\)""").find(blockBody)
        if (m != null) return m.groupValues[1]
        val m2 = Regex("""storeFile\s*(?:=|\s)\s*File\(\s*[^,)]+,\s*["']([^"']+)["']\s*\)""").find(blockBody)
        return m2?.groupValues?.get(1)
    }

    private fun inferProjectRootForGradleFile(baseDir: File, gradleFile: File): File {
        var cur: File? = gradleFile.parentFile
        while (cur != null && cur.canonicalPath.startsWith(baseDir.canonicalPath)) {
            if (File(cur, "settings.gradle.kts").exists() || File(cur, "settings.gradle").exists()) {
                return cur
            }
            if (cur == baseDir) break
            cur = cur.parentFile
        }
        return baseDir
    }

    private fun keystoreExistsOnDisk(projectRoot: File, moduleDir: File, rawRef: String): Boolean {
        val cleaned = rawRef
            .replace("\${rootDir}/", "")
            .replace("\$rootDir/", "")
            .replace("\${project.rootDir}/", "")
            .replace("\$projectDir/", "")
            .replace('\\', '/')
            .trimStart('/')
        return File(projectRoot, cleaned).exists() || File(moduleDir, cleaned).exists()
    }

    private fun hasKeystorePathInList(
        normalizedPaths: List<String>,
        fileDir: String,
        rawRef: String,
    ): Boolean {
        val cleaned = rawRef
            .replace("\${rootDir}/", "")
            .replace("\$rootDir/", "")
            .replace("\${project.rootDir}/", "")
            .replace("\$projectDir/", "")
            .replace('\\', '/')
            .trimStart('/')
        val moduleCandidate = if (fileDir.isEmpty()) cleaned else "$fileDir/$cleaned"
        val parentDir = fileDir.substringBeforeLast('/', "")
        val parentCandidate = if (parentDir.isEmpty()) cleaned else "$parentDir/$cleaned"
        return normalizedPaths.any { p ->
            p.equals(cleaned, ignoreCase = true) ||
                p.equals(moduleCandidate, ignoreCase = true) ||
                p.equals(parentCandidate, ignoreCase = true) ||
                p.endsWith("/$cleaned", ignoreCase = true)
        }
    }

    // --- Balanced-brace Groovy/Kotlin Gradle DSL Helpers ---

    private fun findBlockRange(text: String, blockHeader: String): IntRange? {
        val escaped = Regex.escape(blockHeader)
        val headerRegex = Regex("""(?m)^[ \t]*$escaped\s*\{""")
        var searchFrom = 0
        while (searchFrom < text.length) {
            val match = headerRegex.find(text, searchFrom) ?: return null
            if (!isInsideCommentOrString(text, match.range.first)) {
                val openBraceIdx = text.indexOf('{', match.range.first)
                if (openBraceIdx >= 0) {
                    val closeBraceIdx = findMatchingBrace(text, openBraceIdx)
                    if (closeBraceIdx > openBraceIdx) {
                        return match.range.first..closeBraceIdx
                    }
                }
            }
            searchFrom = match.range.last + 1
        }
        return null
    }

    private fun extractNamedBlockBody(text: String, blockHeader: String): String? {
        val range = findBlockRange(text, blockHeader) ?: return null
        val openIdx = text.indexOf('{', range.first)
        if (openIdx < 0 || openIdx >= range.last) return null
        return text.substring(openIdx + 1, range.last)
    }

    private fun transformNamedBlock(
        text: String,
        blockHeader: String,
        transformBody: (String) -> String,
    ): String {
        val range = findBlockRange(text, blockHeader) ?: return text
        val openIdx = text.indexOf('{', range.first)
        if (openIdx < 0 || openIdx >= range.last) return text
        val body = text.substring(openIdx + 1, range.last)
        val newBody = transformBody(body)
        if (newBody == body) return text
        return text.substring(0, openIdx + 1) + newBody + text.substring(range.last)
    }

    private fun removeNamedBlock(text: String, blockHeader: String): String {
        return removeNamedBlockIfMatches(text, blockHeader) { true }
    }

    private fun removeNamedBlockIfMatches(
        text: String,
        blockHeader: String,
        predicate: (String) -> Boolean,
    ): String {
        var result = text
        var offset = 0
        while (offset < result.length) {
            val slice = result.substring(offset)
            val range = findBlockRange(slice, blockHeader) ?: break
            val openIdx = slice.indexOf('{', range.first)
            val body = if (openIdx >= 0 && openIdx < range.last) slice.substring(openIdx + 1, range.last) else ""
            if (predicate(body)) {
                val absStart = offset + range.first
                var absEnd = offset + range.last + 1
                if (absEnd < result.length && result[absEnd] == '\r') absEnd++
                if (absEnd < result.length && result[absEnd] == '\n') absEnd++
                result = result.removeRange(absStart, absEnd)
            } else {
                offset += range.last + 1
            }
        }
        return result
    }

    private fun removeEmptyNamedBlock(text: String, blockHeader: String): String {
        val range = findBlockRange(text, blockHeader) ?: return text
        val openIdx = text.indexOf('{', range.first)
        if (openIdx < 0 || openIdx >= range.last) return text
        val body = text.substring(openIdx + 1, range.last)
        val stripped = body
            .replace(Regex("""//[^\n]*"""), "")
            .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .trim()
        if (stripped.isNotEmpty()) return text
        var end = range.last + 1
        if (end < text.length && text[end] == '\r') end++
        if (end < text.length && text[end] == '\n') end++
        return text.removeRange(range.first, end)
    }

    private fun findMatchingBrace(text: String, openBraceIdx: Int): Int {
        var depth = 0
        var i = openBraceIdx
        var inSingleQuote = false
        var inDoubleQuote = false
        var inLineComment = false
        var inBlockComment = false
        while (i < text.length) {
            val c = text[i]
            val next = if (i + 1 < text.length) text[i + 1] else '\u0000'
            when {
                inLineComment -> if (c == '\n') inLineComment = false
                inBlockComment -> if (c == '*' && next == '/') {
                    inBlockComment = false
                    i++
                }
                inSingleQuote -> {
                    if (c == '\\') i++
                    else if (c == '\'') inSingleQuote = false
                }
                inDoubleQuote -> {
                    if (c == '\\') i++
                    else if (c == '"') inDoubleQuote = false
                }
                else -> when {
                    c == '/' && next == '/' -> {
                        inLineComment = true
                        i++
                    }
                    c == '/' && next == '*' -> {
                        inBlockComment = true
                        i++
                    }
                    c == '\'' -> inSingleQuote = true
                    c == '"' -> inDoubleQuote = true
                    c == '{' -> depth++
                    c == '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            i++
        }
        return -1
    }

    private fun isInsideCommentOrString(text: String, targetIdx: Int): Boolean {
        var inLineComment = false
        var inBlockComment = false
        var inDoubleQuote = false
        var i = 0
        while (i < targetIdx && i < text.length) {
            val c = text[i]
            val next = if (i + 1 < text.length) text[i + 1] else '\u0000'
            when {
                inLineComment -> if (c == '\n') inLineComment = false
                inBlockComment -> if (c == '*' && next == '/') {
                    inBlockComment = false
                    i++
                }
                inDoubleQuote -> {
                    if (c == '\\') i++
                    else if (c == '"') inDoubleQuote = false
                }
                else -> when {
                    c == '/' && next == '/' -> {
                        inLineComment = true
                        i++
                    }
                    c == '/' && next == '*' -> {
                        inBlockComment = true
                        i++
                    }
                    c == '"' -> inDoubleQuote = true
                }
            }
            i++
        }
        return inLineComment || inBlockComment || inDoubleQuote
    }

    private fun parseMajorMinor(version: String?): Pair<Int?, Int> {
        if (version.isNullOrBlank()) return null to 0
        val parts = version.trim().split('.')
        val major = parts.getOrNull(0)?.toIntOrNull()
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return major to minor
    }

    private fun compareSemVer(a: String, b: String): Int {
        val pa = a.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val max = maxOf(pa.size, pb.size)
        for (i in 0 until max) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun extractZipSafe(zipFile: File, destDir: File) {
        val canonicalRoot = destDir.canonicalPath
        val buffer = ByteArray(32 * 1024)
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile)), Charsets.UTF_8).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory) {
                    val outFile = File(destDir, entry.name)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot + File.separator)) {
                        throw IllegalStateException("ZIP xavfsizlik xatosi: ${entry.name}")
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

    private fun repackZip(sourceDir: File, outZip: File) {
        val buf = ByteArray(32 * 1024)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
            sourceDir.walkTopDown().filter { it.isFile }.sortedBy { it.invariantSeparatorsPath }.forEach { file ->
                val rel = file.relativeTo(sourceDir).invariantSeparatorsPath
                zos.putNextEntry(ZipEntry(rel))
                FileInputStream(file).use { input ->
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        zos.write(buf, 0, r)
                    }
                }
                zos.closeEntry()
            }
        }
    }

    private fun cleanupOldChunks(workDir: File) {
        workDir.listFiles()?.filter { it.name.startsWith("project.zip.") }?.forEach { it.delete() }
    }

    private fun splitIntoChunks(stagedZip: File, workDir: File, chunkSizeBytes: Long): List<String> {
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
