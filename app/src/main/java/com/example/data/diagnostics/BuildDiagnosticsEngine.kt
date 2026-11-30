package com.example.data.diagnostics

import com.example.domain.model.DiagnosticReport
import com.example.domain.model.ErrorCategory
import com.example.domain.model.ErrorSource
import com.example.domain.model.RepairKind

object BuildDiagnosticsEngine {

    private val filePathRegex = Regex(
        """(?:file://)?((?:[A-Za-z0-9_.\-/]+/)?[A-Za-z0-9_.\-]+\.(?:kt|kts|java|dart|js|jsx|ts|tsx|cpp|cc|cxx|c|h|hpp|gradle|xml|yaml|yml|json)|CMakeLists\.txt)""",
        RegexOption.IGNORE_CASE,
    )

    fun analyze(
        rawLog: String,
        failedStepName: String? = null,
        conclusion: String? = null,
    ): DiagnosticReport {
        val cleanLines = rawLog.lines().map { stripTimestampAndAnsi(it) }
        val cleanText = cleanLines.joinToString("\n")
        val lower = cleanText.lowercase()

        val failingTask = extractFailingTask(cleanLines) ?: failedStepName
        val rootMsg = extractRootErrorLines(cleanLines, conclusion)
        val affectedFiles = extractAffectedFiles(cleanLines)

        val spec = when {
            lower.contains("validatesigningdebug") ||
                lower.contains("debugconfig") ||
                (lower.contains("debug.keystore") && (lower.contains("not found") || lower.contains("does not exist") || lower.contains("missing"))) -> DiagnosisSpec(
                category = ErrorCategory.SIGNING,
                source = ErrorSource.CONFIG_OR_SIGNING,
                explanation = "Loyihada debugConfig yoki mavjud bo'lmagan debug.keystore fayli ko'rsatilgani sababli :app:validateSigningDebug xatosi yuz berdi.",
                suggestions = listOf(
                    "Cloud APK Builder ushbu xavfsiz xatolikni build.gradle(.kts) ichidan avtomatik tuzatadi va AGP standart Debug kalitiga o'tkazadi.",
                    "Agar qo'lda tuzatsangiz, signingConfigs.debugConfig blokini o'chiring yoki haqiqiy debug.keystore faylini biriktiring.",
                ),
                retryable = true,
                autoFixSafe = true,
                autoRepairKind = RepairKind.DEBUG_SIGNING_CONFIG,
            )

            lower.contains("keystore") ||
                lower.contains("signingconfig") ||
                lower.contains("mac verify failed") ||
                lower.contains("key password") ||
                lower.contains("failed to read key") ||
                lower.contains("apksigner") ||
                lower.contains("jarsigner") -> DiagnosisSpec(
                category = ErrorCategory.SIGNING,
                source = ErrorSource.CONFIG_OR_SIGNING,
                explanation = "Release imzolash kaliti (Keystore), parol, key alias yoki imzo tekshiruvi mos kelmadi.",
                suggestions = listOf(
                    "Sozlamalar -> Release Imzolash bo'limida Keystore fayli, Store paroli, Key Alias va Key parolini qayta tekshiring.",
                    "Agar faqat test o'rnatish kerak bo'lsa, Build rejimini Debug qilib tanlang.",
                ),
                retryable = false,
                autoFixSafe = false,
            )

            lower.contains("sdk location not found") -> DiagnosisSpec(
                category = ErrorCategory.ANDROID_SDK,
                source = ErrorSource.BUILD_ENVIRONMENT,
                explanation = "Loyihadagi mahalliy local.properties fayli bulut serveridagi ANDROID_HOME bilan to'qnashdi.",
                suggestions = listOf(
                    "Ilova local.properties faylini avtomatik olib tashlaydi va qayta build qiladi.",
                ),
                retryable = true,
                autoFixSafe = true,
                autoRepairKind = RepairKind.STRAY_LOCAL_PROPERTIES,
            )

            lower.contains("permission denied") && lower.contains("gradlew") -> DiagnosisSpec(
                category = ErrorCategory.GRADLE,
                source = ErrorSource.BUILD_ENVIRONMENT,
                explanation = "gradlew skriptiga bajarish huquqi (chmod +x) berilmagan.",
                suggestions = listOf(
                    "Workflow avtomatik 'chmod +x gradlew' bajaradi; qayta build qilib ko'ring.",
                ),
                retryable = true,
                autoFixSafe = true,
                autoRepairKind = RepairKind.GRADLE_WRAPPER_PERMISSION,
            )

            (lower.contains("gradlew: not found") ||
                lower.contains("./gradlew: no such file") ||
                lower.contains("gradle-wrapper.jar") && lower.contains("not found")) -> DiagnosisSpec(
                category = ErrorCategory.GRADLE,
                source = ErrorSource.BUILD_ENVIRONMENT,
                explanation = "Loyihada Gradle Wrapper (gradlew / gradle-wrapper.jar) yetishmayapti.",
                suggestions = listOf(
                    "Cloud APK Builder mos Gradle versiyasi bilan wrapperni avtomatik yaratib qayta build qiladi.",
                ),
                retryable = true,
                autoFixSafe = true,
                autoRepairKind = RepairKind.MISSING_GRADLE_WRAPPER,
            )

            lower.contains("bad credentials") ||
                lower.contains("401") ||
                lower.contains("resource not accessible by personal access token") ||
                (lower.contains("workflow") && lower.contains("permission")) -> DiagnosisSpec(
                category = ErrorCategory.PERMISSIONS,
                source = ErrorSource.CONFIG_OR_SIGNING,
                explanation = "GitHub token huquqlari (scopes) yetarli emas yoki token muddati tugagan.",
                suggestions = listOf(
                    "GitHub PAT tokeningizda 'repo' va 'workflow' huquqlari yoqilganini tekshiring.",
                    "Sozlamalar bo'limidan yangi token kiritib, Ulanishni tekshirish tugmasini bosing.",
                ),
                retryable = false,
                autoFixSafe = false,
            )

            lower.contains("rate limit") ||
                lower.contains("429") ||
                lower.contains("timed out") ||
                lower.contains("connection reset") ||
                lower.contains("could not resolve host") ||
                lower.contains("502") ||
                lower.contains("503") ||
                lower.contains("504") -> DiagnosisSpec(
                category = ErrorCategory.NETWORK,
                source = ErrorSource.GITHUB_API_OR_NETWORK,
                explanation = "Tarmoq uzilishi, DNS xatosi yoki GitHub API / server vaqtincha cheklovi yuz berdi.",
                suggestions = listOf(
                    "Bir necha daqiqa kutib qayta urinib ko'ring (loyiha kodini o'zgartirish shart emas).",
                    "Agar API limiti tugagan bo'lsa, birozdan keyin qayta build bosing.",
                ),
                retryable = true,
                autoFixSafe = false,
            )

            lower.contains("cmakelists.txt") ||
                lower.contains("cmake error") ||
                lower.contains("ninja: build stopped") ||
                lower.contains("undefined reference to") ||
                lower.contains("clang++: error") ||
                lower.contains("clang: error") ||
                lower.contains("ld.lld: error") ||
                (lower.contains("ndk") && (lower.contains("not found") || lower.contains("error") || lower.contains("failed"))) ||
                (lower.contains("jni") && lower.contains("error")) -> DiagnosisSpec(
                category = ErrorCategory.CPP_NDK,
                source = if (lower.contains("ndk") && lower.contains("not found")) ErrorSource.BUILD_ENVIRONMENT else ErrorSource.USER_SOURCE,
                explanation = "C++ / NDK / CMake nativ kompilyatsiya yoki ulanish (linker) bosqichida xatolik yuz berdi.",
                suggestions = listOf(
                    "CMakeLists.txt, Android.mk va C++ sarlavha fayllari (#include) to'g'riligini tekshiring.",
                    "build.gradle ichidagi ndkVersion, cmake.version va abiFilters mosligini tekshiring.",
                ),
                retryable = false,
                autoFixSafe = false,
            )

            lower.contains("flutter") ||
                lower.contains("pubspec.yaml") ||
                lower.contains("pub get failed") ||
                lower.contains("target of uri doesn't exist") ||
                (lower.contains(".dart:") && lower.contains("error:")) -> DiagnosisSpec(
                category = ErrorCategory.FLUTTER,
                source = if (lower.contains("could not find") && lower.contains("flutter")) ErrorSource.BUILD_ENVIRONMENT else ErrorSource.USER_SOURCE,
                explanation = "Flutter / Dart kodida, pubspec.yaml bog'liqliklarida yoki android/ Gradle qismida xatolik aniqlandi.",
                suggestions = listOf(
                    "pubspec.yaml dagi paket versiyalari va environment.sdk chegarasini tekshiring.",
                    "android/build.gradle va android/gradle-wrapper.properties versiyalari Flutter SDK bilan mosligini tekshiring.",
                ),
                retryable = lower.contains("pub get") && lower.contains("socketexception"),
                autoFixSafe = false,
            )

            lower.contains("expo prebuild") ||
                lower.contains("metro") ||
                lower.contains("react-native") ||
                lower.contains("npm error") ||
                lower.contains("npm err!") ||
                lower.contains("cannot find module") ||
                (lower.contains("yarn") && lower.contains("error")) ||
                (lower.contains("pnpm") && lower.contains("err_")) -> DiagnosisSpec(
                category = ErrorCategory.REACT_NATIVE,
                source = ErrorSource.USER_SOURCE,
                explanation = "React Native / Expo JavaScript bog'liqliklari, Metro bundler yoki prebuild bosqichida xatolik yuz berdi.",
                suggestions = listOf(
                    "package.json, lock fayl (package-lock.json/yarn.lock) va Node.js versiyasi mosligini tekshiring.",
                    "Expo loyihalarida app.json / app.config.js ichidagi android.package qiymatini tekshiring.",
                ),
                retryable = lower.contains("econnreset") || lower.contains("etimedout"),
                autoFixSafe = false,
            )

            lower.contains("e: file://") ||
                lower.contains("kotlinc") ||
                lower.contains("unresolved reference") ||
                (lower.contains("kotlin") && lower.contains("compilation")) -> DiagnosisSpec(
                category = ErrorCategory.KOTLIN,
                source = ErrorSource.USER_SOURCE,
                explanation = "Kotlin kompilyatori manba kodida sintaksis, tip mos kelmasligi yoki topilmagan identifikator aniqladi.",
                suggestions = listOf(
                    "Pastda ko'rsatilgan .kt fayl va qator raqamini tekshiring.",
                    "Yetishmayotgan importlar yoki Kotlin / Compose compiler versiyasi mosligini ko'rib chiqing.",
                ),
                retryable = false,
                autoFixSafe = false,
            )

            lower.contains("javac") ||
                lower.contains("unsupported class file major version") ||
                lower.contains("incompatible source/target") ||
                (lower.contains("java.lang.") && lower.contains("compilation")) -> DiagnosisSpec(
                category = ErrorCategory.JAVA,
                source = if (lower.contains("major version")) ErrorSource.BUILD_ENVIRONMENT else ErrorSource.USER_SOURCE,
                explanation = "Java kompilyatsiyasi yoki JDK versiyasi (sourceCompatibility / jvmToolchain) mos kelmadi.",
                suggestions = listOf(
                    "build.gradle ichidagi sourceCompatibility / targetCompatibility va jvmToolchain versiyalarini JDK 17/21 bilan moslang.",
                    "Java sintaksis xatolari bo'lsa, tegishli .java faylini tuzating.",
                ),
                retryable = false,
                autoFixSafe = false,
            )

            lower.contains("could not find ") ||
                lower.contains("could not resolve all") ||
                lower.contains("failed to resolve:") ||
                lower.contains("could not resolve ") -> DiagnosisSpec(
                category = ErrorCategory.DEPENDENCY,
                source = ErrorSource.USER_SOURCE,
                explanation = "Gradle yoki Dart Pub kerakli kutubxonani (Google Maven / Maven Central / Pub.dev) topa olmadi.",
                suggestions = listOf(
                    "settings.gradle(.kts) ichida google() va mavenCentral() omborlari borligini tekshiring.",
                    "Kutubxona nomi, guruhi va versiyasi to'g'riligini tekshiring.",
                ),
                retryable = lower.contains("502") || lower.contains("timeout"),
                autoFixSafe = false,
            )

            lower.contains("compilesdk") ||
                lower.contains("failed to find target with hash string") ||
                lower.contains("failed to find build tools") ||
                lower.contains("aapt2") -> DiagnosisSpec(
                category = ErrorCategory.ANDROID_SDK,
                source = ErrorSource.BUILD_ENVIRONMENT,
                explanation = "Loyihada talab qilingan Android SDK, Build Tools yoki AAPT2 resurs kompilyatsiyasida mos kelmaslik bor.",
                suggestions = listOf(
                    "compileSdk / targetSdk qiymatlarini zamonaviy standart versiyaga (34, 35 yoki 36) moslang.",
                    "local.properties faylini ZIP ichiga qo'shmang — bulut muhiti ANDROID_HOME ni avtomatik sozlaydi.",
                ),
                retryable = false,
                autoFixSafe = false,
            )

            lower.contains("invalid workflow file") ||
                lower.contains("workflow is not valid") ||
                lower.contains("no .apk build output found") ||
                lower.contains("no .aab build output found") -> DiagnosisSpec(
                category = ErrorCategory.WORKFLOW,
                source = ErrorSource.CONFIG_OR_SIGNING,
                explanation = "GitHub Actions workflow qadami yakunida kutilgan APK/AAB chiqish fayli topilmadi yoki workflow konfiguratsiyasi xato.",
                suggestions = listOf(
                    "Tanlangan modul (app), build flavor va Debug/Release rejimi loyiha Gradle konfiguratsiyasida mavjudligini tekshiring.",
                    "Workflow logidagi oxirgi build task natijasini ko'zdan kechiring.",
                ),
                retryable = false,
                autoFixSafe = false,
            )

            lower.contains("execution failed for task") ||
                lower.contains("failure: build failed with an exception") ||
                lower.contains("gradle") -> DiagnosisSpec(
                category = ErrorCategory.GRADLE,
                source = ErrorSource.USER_SOURCE,
                explanation = "Gradle build vazifasi (task) bajarilishida xatolik yuz berdi.",
                suggestions = listOf(
                    "Xato bergan Gradle task nomini va * What went wrong bo'limini tekshiring.",
                    "AGP, Gradle wrapper va Kotlin versiyalari o'zaro mos ekanligini tekshiring.",
                ),
                retryable = false,
                autoFixSafe = false,
            )

            conclusion == "cancelled" -> DiagnosisSpec(
                category = ErrorCategory.GITHUB_RUNNER,
                source = ErrorSource.GITHUB_API_OR_NETWORK,
                explanation = "Build jarayoni foydalanuvchi yoki concurrency qoidasi tomonidan bekor qilindi.",
                suggestions = listOf(
                    "Kerak bo'lsa buildni qayta ishga tushiring.",
                ),
                retryable = true,
                autoFixSafe = false,
            )

            else -> DiagnosisSpec(
                category = ErrorCategory.UNKNOWN,
                source = ErrorSource.GITHUB_API_OR_NETWORK,
                explanation = "Build kutilmagan xatolik bilan yakunlandi.",
                suggestions = listOf(
                    "To'liq logni nusxalab xato qatorini ko'rib chiqing.",
                    "Agar server vaqtincha uzilgan bo'lsa, qayta urinib ko'ring.",
                ),
                retryable = true,
                autoFixSafe = false,
            )
        }

        return DiagnosticReport(
            category = spec.category,
            source = spec.source,
            failingTaskOrStep = failingTask,
            rootErrorMessage = rootMsg,
            explanationUz = spec.explanation,
            affectedFiles = affectedFiles,
            suggestionsUz = spec.suggestions,
            isRetryable = spec.retryable,
            autoFixSafe = spec.autoFixSafe,
            autoRepairKind = spec.autoRepairKind,
        )
    }

    private fun extractFailingTask(lines: List<String>): String? {
        lines.firstOrNull { it.contains("Execution failed for task", ignoreCase = true) }?.let { line ->
            val m = Regex("""Execution failed for task '([^']+)'""").find(line)
            if (m != null) return m.groupValues[1]
            return line.trim()
        }
        return lines.lastOrNull { it.contains("##[error]", ignoreCase = true) }
            ?.replace("##[error]", "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private fun extractAffectedFiles(lines: List<String>): List<String> {
        val found = LinkedHashSet<String>()
        for (line in lines) {
            val isErrorContext = line.contains("e: file://", ignoreCase = true) ||
                line.contains("error:", ignoreCase = true) ||
                line.contains("CMake Error", ignoreCase = true) ||
                line.contains(".dart:", ignoreCase = true) ||
                line.contains(".java:", ignoreCase = true) ||
                line.contains(".cpp:", ignoreCase = true) ||
                line.contains(".kt:", ignoreCase = true) ||
                line.contains("Build file '", ignoreCase = true)
            if (!isErrorContext) continue
            for (match in filePathRegex.findAll(line)) {
                val rawPath = match.groupValues[1]
                    .replace('\\', '/')
                    .removePrefix("/home/runner/work/")
                    .trim('/')
                val normalized = normalizeRunnerPath(rawPath)
                if (normalized.isNotBlank()) {
                    found.add(normalized)
                }
                if (found.size >= 8) return found.toList()
            }
        }
        return found.toList()
    }

    private fun normalizeRunnerPath(path: String): String {
        val marker = "src_project/"
        val idx = path.indexOf(marker)
        return if (idx >= 0) path.substring(idx + marker.length) else path
    }

    private fun extractRootErrorLines(lines: List<String>, conclusion: String?): String {
        if (lines.isEmpty() || lines.all { it.isBlank() }) {
            return "Build muvaffaqiyatsiz yakunlandi (holat: ${conclusion ?: "failure"})."
        }

        val failureIdx = lines.indexOfFirst {
            it.contains("FAILURE: Build failed", ignoreCase = true) ||
                it.contains("* What went wrong:", ignoreCase = true)
        }
        if (failureIdx >= 0) {
            val start = (failureIdx - 8).coerceAtLeast(0)
            val end = (failureIdx + 24).coerceAtMost(lines.size)
            return lines.subList(start, end).joinToString("\n").trim()
        }

        val errorLines = lines.filter { line ->
            line.contains("##[error]", ignoreCase = true) ||
                line.contains("Execution failed for task", ignoreCase = true) ||
                line.contains("e: file://", ignoreCase = true) ||
                line.contains("CMake Error", ignoreCase = true) ||
                line.contains("clang++: error", ignoreCase = true) ||
                line.contains("ERROR:", ignoreCase = true) ||
                line.contains("Exception", ignoreCase = false)
        }
        if (errorLines.isNotEmpty()) {
            return errorLines.takeLast(24).joinToString("\n").trim()
        }

        return lines.takeLast(30).joinToString("\n").trim()
    }

    private fun stripTimestampAndAnsi(line: String): String {
        val noAnsi = line.replace(Regex("\u001B\\[[;\\d]*m"), "")
        return noAnsi.replace(Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d+Z\\s?"), "")
    }

    private data class DiagnosisSpec(
        val category: ErrorCategory,
        val source: ErrorSource,
        val explanation: String,
        val suggestions: List<String>,
        val retryable: Boolean,
        val autoFixSafe: Boolean,
        val autoRepairKind: RepairKind? = null,
    )
}
