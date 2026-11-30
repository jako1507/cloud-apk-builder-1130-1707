package com.example.data.zip

import com.example.data.repair.GradleProjectRepairEngine
import com.example.domain.model.CandidateTarget
import com.example.domain.model.CompatibilityRecommendation
import com.example.domain.model.EcosystemType
import com.example.domain.model.IssueSeverity
import com.example.domain.model.PackageManagerType
import com.example.domain.model.ProjectAnalysisIssue
import com.example.domain.model.ProjectDetectionResult

data class ScannedProjectFiles(
    val filePaths: List<String>,
    val configTexts: Map<String, String>,
)

object ProjectDetector {

    fun detect(
        scanned: ScannedProjectFiles,
        preferredRoot: String? = null,
    ): ProjectDetectionResult {
        val normalizedPaths = scanned.filePaths
            .map { it.trimStart('/').replace('\\', '/') }
            .filter { it.isNotBlank() }
            .distinct()

        if (normalizedPaths.isEmpty()) {
            return unsupported("Arxiv ichida birorta ham haqiqiy manba fayl topilmadi.")
        }

        val candidates = discoverCandidates(normalizedPaths, scanned.configTexts)
        if (candidates.isEmpty()) {
            val hasPython = normalizedPaths.any { it.endsWith(".py", true) || it.endsWith("buildozer.spec", true) }
            val hasJsOrTs = normalizedPaths.any {
                it.endsWith("package.json", true) || it.endsWith(".js", true) || it.endsWith(".ts", true) || it.endsWith(".tsx", true)
            }
            val hasStandaloneCpp = normalizedPaths.any {
                it.endsWith(".cpp", true) || it.endsWith(".c", true) || it.endsWith("CMakeLists.txt", true)
            }
            val hasRustOrDotNet = normalizedPaths.any {
                it.endsWith("Cargo.toml", true) || it.endsWith(".csproj", true) || it.endsWith(".sln", true)
            }
            val hasWebHtml = normalizedPaths.any { it.endsWith("index.html", true) }

            val reason = when {
                hasStandaloneCpp ->
                    "C/C++ fayllari topildi, lekin haqiqiy Android ilova moduli (app/build.gradle va AndroidManifest.xml) mavjud emas. Mustaqil C++ fayllari to'g'ridan-to'g'ri APK bo'lmaydi."
                hasPython ->
                    "Python loyiha aniqlandi. Ushbu ilova faqat Kotlin, Java, Flutter (Dart), React Native/Expo va Android C++ NDK loyihalarini qo'llab-quvvatlaydi."
                hasJsOrTs ->
                    "Veb yoki umumiy JS/TS loyiha aniqlandi (react-native yoki expo bog'liqligi topilmadi). Mobil ilova uchun package.json ichida 'react-native' yoki 'expo' bo'lishi kerak."
                hasRustOrDotNet ->
                    "Rust yoki .NET loyiha aniqlandi. Faqat Kotlin, Java, Flutter (Dart), React Native/Expo va Android C++ NDK qo'llab-quvvatlanadi."
                hasWebHtml ->
                    "Veb-loyiha (HTML) aniqlandi. Faqat nativ Kotlin, Java, Flutter (Dart), React Native/Expo va Android C++ NDK loyihalari qo'llab-quvvatlanadi."
                else ->
                    "Mos Android loyiha tuzilmasi (Kotlin/Java Gradle, Flutter pubspec.yaml, React Native/Expo package.json yoki C++/NDK Android moduli) aniqlanmadi."
            }
            return unsupported(reason)
        }

        val chosen = if (!preferredRoot.isNullOrBlank()) {
            candidates.firstOrNull { it.rootPath == preferredRoot } ?: candidates.first()
        } else {
            candidates.first()
        }

        return inspectCandidate(
            chosen = chosen,
            allCandidates = candidates,
            allPaths = normalizedPaths,
            configTexts = scanned.configTexts,
        )
    }

    private fun discoverCandidates(
        paths: List<String>,
        configTexts: Map<String, String>,
    ): List<CandidateTarget> {
        val result = mutableListOf<CandidateTarget>()
        val seenRoots = mutableSetOf<String>()

        fun addCandidate(target: CandidateTarget) {
            if (seenRoots.add(target.rootPath)) {
                result.add(target)
            }
        }

        // 1. Flutter projects: detected when pubspec.yaml or .dart files exist
        paths.filter { it.endsWith("pubspec.yaml") }
            .sortedBy { depthOf(it) }
            .forEach { marker ->
                val root = parentDir(marker)
                val pubspec = configTexts[marker].orEmpty()
                val hasFlutterMarker = pubspec.contains("flutter", ignoreCase = true)
                val hasMainDart = hasUnderRoot(paths, root, "lib/main.dart") ||
                    filesUnderRoot(paths, root).any { it.endsWith(".dart", ignoreCase = true) }
                val hasAndroidDir = hasDirPrefix(paths, root, "android/")
                if (hasFlutterMarker || hasMainDart || hasAndroidDir) {
                    val name = extractYamlName(pubspec) ?: rootDisplayName(root, "Flutter App")
                    addCandidate(
                        CandidateTarget(
                            rootPath = root,
                            displayName = name,
                            ecosystem = EcosystemType.FLUTTER,
                            moduleName = "app",
                            hasAndroidPlatform = hasAndroidDir,
                        ),
                    )
                }
            }

        // Fallback Flutter detection when .dart files exist without pubspec.yaml
        if (result.none { it.ecosystem == EcosystemType.FLUTTER }) {
            val dartFiles = paths.filter { it.endsWith(".dart", ignoreCase = true) }.sortedBy { depthOf(it) }
            val firstDart = dartFiles.firstOrNull()
            if (firstDart != null) {
                val root = when {
                    firstDart == "lib/main.dart" || firstDart.startsWith("lib/") -> ""
                    firstDart.contains("/lib/") -> firstDart.substringBefore("/lib/")
                    else -> parentDir(firstDart)
                }
                val hasAndroidDir = hasDirPrefix(paths, root, "android/")
                addCandidate(
                    CandidateTarget(
                        rootPath = root,
                        displayName = rootDisplayName(root, "Flutter App"),
                        ecosystem = EcosystemType.FLUTTER,
                        moduleName = "app",
                        hasAndroidPlatform = hasAndroidDir,
                    ),
                )
            }
        }

        // 1b. React Native / Expo projects: package.json containing "react-native" or "expo"
        paths.filter { it.endsWith("package.json") && !it.contains("node_modules/") }
            .sortedBy { depthOf(it) }
            .forEach { marker ->
                val root = parentDir(marker)
                if (seenRoots.any { claimed -> root == claimed || isDescendant(root, claimed) }) {
                    return@forEach
                }
                val pkgText = configTexts[marker].orEmpty()
                val rnMeta = parseReactNativePackageJson(pkgText)
                val hasExpoFiles = hasAnyUnderRoot(paths, root, "app.json", "app.config.js", "app.config.ts")
                val hasAndroidDir = hasDirPrefix(paths, root, "android/")
                val isReactNativeOrExpo = rnMeta.hasReactNative || rnMeta.hasExpo
                if (isReactNativeOrExpo && (hasAndroidDir || rnMeta.hasExpo || hasExpoFiles)) {
                    val name = rnMeta.appName ?: rootDisplayName(root, "React Native App")
                    addCandidate(
                        CandidateTarget(
                            rootPath = root,
                            displayName = name,
                            ecosystem = EcosystemType.REACT_NATIVE,
                            moduleName = "app",
                            hasAndroidPlatform = hasAndroidDir,
                        ),
                    )
                }
            }

        // 2. Native Android (Kotlin / Java / C++ NDK): require multi-signal Gradle + Android application structure
        val gradleRoots = mutableSetOf<String>()
        paths.filter {
            it.endsWith("settings.gradle.kts") || it.endsWith("settings.gradle")
        }.sortedBy { depthOf(it) }.forEach { marker ->
            val root = parentDir(marker)
            if (seenRoots.any { claimed ->
                    val androidSub = if (claimed.isEmpty()) "android" else "$claimed/android"
                    root == androidSub || root == claimed
                }
            ) {
                return@forEach
            }
            gradleRoots.add(root)
        }

        // Fallback when settings.gradle* is omitted: look for root build.gradle* or nested app/build.gradle*
        if (gradleRoots.isEmpty()) {
            paths.filter {
                it.endsWith("build.gradle.kts") || it.endsWith("build.gradle")
            }.sortedBy { depthOf(it) }.forEach { marker ->
                val rawParent = parentDir(marker)
                val root = when {
                    rawParent == "app" || rawParent == "androidApp" -> ""
                    rawParent.endsWith("/app") -> rawParent.removeSuffix("/app")
                    rawParent.endsWith("/androidApp") -> rawParent.removeSuffix("/androidApp")
                    else -> rawParent
                }
                if (seenRoots.none { isDescendant(root, it) || root == it }) {
                    gradleRoots.add(root)
                }
            }
        }

        gradleRoots.sortedBy { if (it.isEmpty()) 0 else it.count { c -> c == '/' } + 1 }.forEach { root ->
            val rootFiles = filesUnderRoot(paths, root)
            val appGradleKey = findFirstKey(
                rootFiles,
                root,
                listOf("app/build.gradle.kts", "app/build.gradle", "androidApp/build.gradle.kts", "androidApp/build.gradle", "build.gradle.kts", "build.gradle"),
            )
            val rootBuildKey = findFirstKey(rootFiles, root, listOf("build.gradle.kts", "build.gradle"))
            val combinedGradle = listOfNotNull(
                appGradleKey?.let { configTexts[it] },
                rootBuildKey?.let { configTexts[it] },
            ).joinToString("\n")

            val hasManifest = rootFiles.any { it.endsWith("AndroidManifest.xml", ignoreCase = true) }
            val hasAndroidAppPlugin = combinedGradle.contains("com.android.application") ||
                combinedGradle.contains("libs.plugins.android.application") ||
                (combinedGradle.contains("android {") && hasManifest)
            val hasSourceFiles = rootFiles.any {
                it.endsWith(".kt", true) || it.endsWith(".java", true) ||
                    it.endsWith(".cpp", true) || it.endsWith(".c", true) || it.endsWith(".cc", true) || it.endsWith(".cxx", true)
            }

            // Require real Android app configuration + manifest or plugin, not just a single file
            if (!hasAndroidAppPlugin || (!hasManifest && !hasSourceFiles)) return@forEach

            val hasCppNdk = combinedGradle.contains("externalNativeBuild") ||
                combinedGradle.contains("ndkVersion") ||
                rootFiles.any {
                    it.endsWith("CMakeLists.txt", true) ||
                        it.endsWith("Android.mk", true) ||
                        it.endsWith(".cpp", true) ||
                        it.endsWith(".cc", true) ||
                        it.endsWith(".cxx", true) ||
                        it.endsWith(".c", true)
                }

            val hasKotlin = rootFiles.any { it.endsWith(".kt") } ||
                combinedGradle.contains("org.jetbrains.kotlin.android") ||
                combinedGradle.contains("kotlin-android") ||
                combinedGradle.contains("compose = true")

            val eco = when {
                hasCppNdk -> EcosystemType.CPP_NDK_ANDROID
                hasKotlin -> EcosystemType.KOTLIN_ANDROID
                else -> EcosystemType.JAVA_ANDROID
            }
            val moduleName = when {
                appGradleKey?.contains("androidApp/") == true -> "androidApp"
                appGradleKey?.contains("app/") == true -> "app"
                else -> "app"
            }
            val settingsKey = findFirstKey(rootFiles, root, listOf("settings.gradle.kts", "settings.gradle"))
            val projName = settingsKey?.let { extractGradleRootName(configTexts[it].orEmpty()) }
                ?: rootDisplayName(root, "Android App")
            addCandidate(
                CandidateTarget(
                    rootPath = root,
                    displayName = projName,
                    ecosystem = eco,
                    moduleName = moduleName,
                    hasAndroidPlatform = true,
                ),
            )
        }

        return result
    }

    private fun inspectCandidate(
        chosen: CandidateTarget,
        allCandidates: List<CandidateTarget>,
        allPaths: List<String>,
        configTexts: Map<String, String>,
    ): ProjectDetectionResult {
        val root = chosen.rootPath
        val rootFiles = filesUnderRoot(allPaths, root)
        val warnings = mutableListOf<String>()
        val missingFiles = mutableListOf<String>()
        val issues = mutableListOf<ProjectAnalysisIssue>()
        val recommendations = mutableListOf<CompatibilityRecommendation>()

        val wrapperKey = findFirstKey(
            rootFiles,
            root,
            listOf("gradle/wrapper/gradle-wrapper.properties", "android/gradle/wrapper/gradle-wrapper.properties"),
        )
        val hasGradleWrapper = hasAnyUnderRoot(rootFiles, root, "gradlew", "android/gradlew")
        val hasGradleWrapperJar = hasAnyUnderRoot(
            rootFiles,
            root,
            "gradle/wrapper/gradle-wrapper.jar",
            "android/gradle/wrapper/gradle-wrapper.jar",
        )
        val gradleVersion = wrapperKey?.let { parseGradleVersion(configTexts[it].orEmpty()) }

        val tomlKey = findFirstKey(rootFiles, root, listOf("gradle/libs.versions.toml", "android/gradle/libs.versions.toml"))
        val tomlText = tomlKey?.let { configTexts[it] }.orEmpty()

        val gradleFileConfigs = rootFiles
            .filter { it.endsWith("build.gradle.kts") || it.endsWith("build.gradle") }
            .associateWith { configTexts[it].orEmpty() }
        val gradleTexts = gradleFileConfigs.values.joinToString("\n")
        val gradlePropsText = findFirstKey(rootFiles, root, listOf("gradle.properties", "android/gradle.properties"))
            ?.let { configTexts[it] }.orEmpty()

        val javaVersion = parseJavaVersion(gradleTexts, gradlePropsText)
        val agpVersion = parseVersionFromGradleOrToml(gradleTexts, tomlText, listOf("agp", "com.android.application"))
        val kotlinVersion = parseVersionFromGradleOrToml(gradleTexts, tomlText, listOf("kotlin", "org.jetbrains.kotlin.android"))
        val applicationId = Regex("""applicationId\s*(?:=|\s)\s*["']([^"']+)["']""").find(gradleTexts)?.groupValues?.get(1)
            ?: extractExpoAndroidPackage(rootFiles, root, configTexts)
        val minSdk = Regex("""minSdk(?:Version)?\s*(?:=|\s)\s*(\d+)""").find(gradleTexts)?.groupValues?.get(1)
        val compileSdk = Regex("""compileSdk(?:Version)?\s*(?:=|\s)\s*(\d+)""").find(gradleTexts)?.groupValues?.get(1)
        val targetSdk = Regex("""targetSdk(?:Version)?\s*(?:=|\s)\s*(\d+)""").find(gradleTexts)?.groupValues?.get(1)

        val ndkVersion = Regex("""ndkVersion\s*(?:=|\s)\s*["']([^"']+)["']""").find(gradleTexts)?.groupValues?.get(1)
        val cmakeVersion = Regex("""cmake\s*\{[^}]*version\s*(?:=|\s)\s*["']([^"']+)["']""", RegexOption.DOT_MATCHES_ALL)
            .find(gradleTexts)?.groupValues?.get(1)
        val hasCmake = gradleTexts.contains("cmake", ignoreCase = true) || rootFiles.any { it.endsWith("CMakeLists.txt") }
        val hasCompose = gradleTexts.contains("compose = true") || gradleTexts.contains("composeOptions")
        val hasXmlLayouts = rootFiles.any { it.contains("/res/layout/") && it.endsWith(".xml", true) }
        val hasSigningConfig = gradleTexts.contains("signingConfigs")
        val debugSigningCheck = GradleProjectRepairEngine.inspectDebugSigningIssues(gradleFileConfigs, allPaths)
        val flavors = parseProductFlavors(gradleTexts)
        val abis = parseAbiFilters(gradleTexts)

        val packageJsonText = findFirstKey(rootFiles, root, listOf("package.json"))?.let { configTexts[it] }.orEmpty()
        val rnPkg = parseReactNativePackageJson(packageJsonText)
        val hasExpoConfig = chosen.ecosystem == EcosystemType.REACT_NATIVE &&
            (rnPkg.hasExpo || hasAnyUnderRoot(rootFiles, root, "app.json", "app.config.js", "app.config.ts"))
        val jsPackageManager = when {
            chosen.ecosystem != EcosystemType.REACT_NATIVE -> null
            hasAnyUnderRoot(rootFiles, root, "pnpm-lock.yaml") -> "pnpm"
            hasAnyUnderRoot(rootFiles, root, "yarn.lock") -> "Yarn"
            else -> "npm"
        }
        val nodeVersion = if (chosen.ecosystem == EcosystemType.REACT_NATIVE) {
            findFirstKey(rootFiles, root, listOf(".nvmrc"))?.let { configTexts[it]?.trim() }
                ?.takeIf { Regex("""^\d+(?:\.\d+){0,2}$""").matches(it.removePrefix("v")) }
                ?.removePrefix("v")
                ?: "20"
        } else {
            null
        }

        val jniDirs = rootFiles
            .filter { it.contains("/jni/") || it.contains("/cpp/") }
            .map { path ->
                val rel = if (root.isEmpty()) path else path.removePrefix("$root/")
                rel.substringBeforeLast('/')
            }
            .distinct()
            .take(8)

        val nativeLibraries = parseNativeLibraries(rootFiles, configTexts)

        val lockInfo = detectLockfileAndPackageManager(chosen.ecosystem, rootFiles, root)
        val packageManager = lockInfo.first
        val lockfileName = lockInfo.second

        val pubspecText = findFirstKey(rootFiles, root, listOf("pubspec.yaml"))?.let { configTexts[it] }.orEmpty()
        val fvmrcText = findFirstKey(rootFiles, root, listOf(".fvmrc", ".fvm/fvm_config.json"))?.let { configTexts[it] }.orEmpty()
        val flutterConstraint = parseFlutterVersion(pubspecText, fvmrcText)

        if (debugSigningCheck.hasBrokenDebugSigning) {
            issues.add(
                ProjectAnalysisIssue(
                    severity = IssueSeverity.WARNING,
                    titleUz = "Debug imzolash (debugConfig / debug.keystore) xatosi aniqlandi",
                    detailUz = "Gradle faylda mavjud bo'lmagan debug.keystore ga bog'langan 'debugConfig' bor (${debugSigningCheck.affectedFiles.joinToString()}). Bu ':app:validateSigningDebug' bosqichini to'xtatib qo'yadi.",
                    filePath = debugSigningCheck.affectedFiles.firstOrNull(),
                    suggestionUz = "Build boshlanishida avtomatik ravishda standart AGP debug imzolashga tuzatiladi.",
                    autoFixSafe = true,
                ),
            )
            warnings.add("Loyihadagi yo'q debug.keystore / debugConfig imzolash sozlamasi avtomatik tuzatiladi.")
        }

        // Check missing critical files honestly
        val hasManifest = rootFiles.any { it.endsWith("AndroidManifest.xml", true) }
        if (!hasManifest && chosen.ecosystem != EcosystemType.FLUTTER && chosen.ecosystem != EcosystemType.REACT_NATIVE) {
            missingFiles.add("${chosen.moduleName}/src/main/AndroidManifest.xml")
            issues.add(
                ProjectAnalysisIssue(
                    severity = IssueSeverity.WARNING,
                    titleUz = "AndroidManifest.xml topilmadi",
                    detailUz = "Ilova modulida AndroidManifest.xml fayli aniqlanmadi.",
                    filePath = "${chosen.moduleName}/src/main/AndroidManifest.xml",
                    suggestionUz = "Asosiy AndroidManifest.xml fayli arxivga kiritilganligini tekshiring.",
                ),
            )
        }

        val toolchain = GradleProjectRepairEngine.selectCompatibleToolchain(
            agpVersion = agpVersion,
            kotlinVersion = kotlinVersion,
            existingGradleVersion = gradleVersion,
            detectedJavaVersion = javaVersion,
            compileSdk = compileSdk,
        )

        val expectsGradleFiles = chosen.ecosystem != EcosystemType.FLUTTER &&
            (chosen.ecosystem != EcosystemType.REACT_NATIVE || chosen.hasAndroidPlatform)

        if (expectsGradleFiles) {
            val hasSettings = hasAnyUnderRoot(rootFiles, root, "settings.gradle", "settings.gradle.kts", "android/settings.gradle", "android/settings.gradle.kts")
            if (!hasSettings) {
                missingFiles.add(if (chosen.ecosystem == EcosystemType.REACT_NATIVE) "android/settings.gradle" else "settings.gradle(.kts)")
                issues.add(
                    ProjectAnalysisIssue(
                        severity = IssueSeverity.WARNING,
                        titleUz = "settings.gradle topilmadi",
                        detailUz = "Ko'p modulli yoki standart Gradle tuzilmasi uchun settings.gradle(.kts) tavsiya etiladi.",
                        filePath = "settings.gradle.kts",
                    ),
                )
            }
            if (!hasGradleWrapper || !hasGradleWrapperJar) {
                if (!hasGradleWrapper) missingFiles.add("gradlew")
                if (!hasGradleWrapperJar) missingFiles.add("gradle/wrapper/gradle-wrapper.jar")
                issues.add(
                    ProjectAnalysisIssue(
                        severity = IssueSeverity.INFO,
                        titleUz = "Gradle Wrapper to'liq emas (avtomatik yaratiladi)",
                        detailUz = "Arxivda gradlew yoki gradle-wrapper.jar yo'q; bulutda 'gradle wrapper --gradle-version ${toolchain.recommendedGradleVersion}' bilan avtomatik yaratiladi.",
                        filePath = "gradle/wrapper/gradle-wrapper.properties",
                        suggestionUz = "Ilova build davomida mos Gradle Wrapper ni o'zi sozlaydi.",
                        autoFixSafe = true,
                    ),
                )
                recommendations.add(
                    CompatibilityRecommendation(
                        toolName = "Gradle Wrapper",
                        detectedVersion = gradleVersion,
                        recommendedVersion = toolchain.recommendedGradleVersion,
                        reasonUz = toolchain.reasonUz,
                    ),
                )
            }
        }

        if (chosen.ecosystem == EcosystemType.REACT_NATIVE && !chosen.hasAndroidPlatform) {
            if (hasExpoConfig) {
                issues.add(
                    ProjectAnalysisIssue(
                        severity = IssueSeverity.INFO,
                        titleUz = "Expo Prebuild avtomatik bajariladi",
                        detailUz = "Arxivda 'android/' papkasi yo'q, lekin Expo loyihasi aniqlandi. Bulutda 'npx expo prebuild --platform android --no-install' orqali yaratiladi.",
                        filePath = "app.json",
                        autoFixSafe = true,
                    ),
                )
            } else {
                missingFiles.add("android/ (React Native Android platformasi)")
                issues.add(
                    ProjectAnalysisIssue(
                        severity = IssueSeverity.ERROR,
                        titleUz = "React Native 'android/' papkasi topilmadi",
                        detailUz = "Bare React Native loyihasida 'android/' papkasi yo'q va Expo konfiguratsiyasi ham aniqlanmadi.",
                        filePath = "android/",
                        suggestionUz = "Bare React Native loyihasining 'android/' papkasini qo'shing yoki Expo app.json bilan yuklang.",
                    ),
                )
                warnings.add("Bare React Native loyihasida 'android/' papkasi mavjud emas.")
            }
        }

        val hasFlutterAndroidGradlew = chosen.ecosystem == EcosystemType.FLUTTER &&
            chosen.hasAndroidPlatform &&
            hasAnyUnderRoot(rootFiles, root, "android/gradlew")

        if (chosen.ecosystem == EcosystemType.FLUTTER && (!chosen.hasAndroidPlatform || !hasFlutterAndroidGradlew)) {
            if (!chosen.hasAndroidPlatform) missingFiles.add("android/ (avtomatik yaratiladi)")
            issues.add(
                ProjectAnalysisIssue(
                    severity = IssueSeverity.INFO,
                    titleUz = "Flutter Android wrapper avtomatik yaratiladi",
                    detailUz = "Arxivda 'android/' papkasi yoki 'android/gradlew' yo'q; build jarayonida 'flutter create --platforms=android .' bilan avtomatik yaratiladi.",
                    filePath = "android/",
                    suggestionUz = "Build jarayoni Android wrapper fayllarini o'zi tiklaydi.",
                    autoFixSafe = true,
                ),
            )
            warnings.add("Flutter loyihasida 'android/' papkasi bulutda avtomatik yaratiladi.")
        }

        if (chosen.ecosystem == EcosystemType.CPP_NDK_ANDROID) {
            val hasBuildScript = rootFiles.any { it.endsWith("CMakeLists.txt", true) || it.endsWith("Android.mk", true) }
            if (!hasBuildScript) {
                missingFiles.add("CMakeLists.txt")
                issues.add(
                    ProjectAnalysisIssue(
                        severity = IssueSeverity.WARNING,
                        titleUz = "CMakeLists.txt topilmadi",
                        detailUz = "C++ manba fayllari mavjud, lekin CMakeLists.txt yoki Android.mk fayli ko'rinmadi.",
                    ),
                )
            }
            recommendations.add(
                CompatibilityRecommendation(
                    toolName = "Android NDK & CMake",
                    detectedVersion = ndkVersion,
                    recommendedVersion = ndkVersion ?: "26.1.10909125",
                    reasonUz = "C++/JNI kutubxonalarini kompilyatsiya qilish uchun NDK (${ndkVersion ?: "26.1.10909125"}) va CMake 3.22.1 o'rnatiladi.",
                ),
            )
        }

        val recJava = toolchain.recommendedJavaVersion
        if (javaVersion == null || javaVersion != recJava) {
            recommendations.add(
                CompatibilityRecommendation(
                    toolName = "JDK",
                    detectedVersion = javaVersion,
                    recommendedVersion = recJava,
                    reasonUz = toolchain.reasonUz,
                ),
            )
        }

        if (allCandidates.size > 1) {
            warnings.add("Arxivda ${allCandidates.size} ta alohida loyiha ildizi topildi. Kerakli loyihani tanlang.")
        }

        val blockingReason = when {
            chosen.ecosystem == EcosystemType.REACT_NATIVE && !chosen.hasAndroidPlatform && !hasExpoConfig ->
                "React Native loyihasida 'android/' papkasi ham, Expo (app.json / expo) konfiguratsiyasi ham topilmadi."
            else -> null
        }

        return ProjectDetectionResult(
            ecosystem = chosen.ecosystem,
            projectRoot = chosen.rootPath,
            projectName = chosen.displayName,
            appModuleName = chosen.moduleName,
            packageManager = packageManager,
            lockfileName = lockfileName,
            candidateTargets = allCandidates,
            applicationId = applicationId,
            minSdk = minSdk,
            compileSdk = compileSdk,
            targetSdk = targetSdk,
            gradleVersion = gradleVersion ?: toolchain.recommendedGradleVersion.takeIf { expectsGradleFiles },
            hasGradleWrapper = hasGradleWrapper,
            hasGradleWrapperJar = hasGradleWrapperJar,
            javaVersion = javaVersion ?: recJava,
            agpVersion = agpVersion,
            kotlinVersion = kotlinVersion,
            flutterConstraint = flutterConstraint,
            ndkVersion = ndkVersion,
            cmakeVersion = cmakeVersion,
            hasCmake = hasCmake,
            hasCompose = hasCompose,
            hasXmlLayouts = hasXmlLayouts,
            hasSigningConfigInGradle = hasSigningConfig,
            hasBrokenDebugSigningConfig = debugSigningCheck.hasBrokenDebugSigning,
            brokenDebugSigningFiles = debugSigningCheck.affectedFiles,
            hasAndroidPlatform = chosen.hasAndroidPlatform,
            hasExpoConfig = hasExpoConfig,
            jsPackageManager = jsPackageManager,
            nodeVersion = nodeVersion,
            jniDirs = jniDirs,
            nativeLibraries = nativeLibraries,
            detectedFlavors = flavors,
            detectedAbis = abis,
            missingFiles = missingFiles,
            issues = issues,
            recommendations = recommendations,
            warnings = warnings,
            blockingReason = blockingReason,
            isSupported = blockingReason == null && chosen.ecosystem != EcosystemType.UNSUPPORTED,
        )
    }

    private fun detectLockfileAndPackageManager(
        ecosystem: EcosystemType,
        rootFiles: List<String>,
        root: String,
    ): Pair<PackageManagerType, String?> {
        return when (ecosystem) {
            EcosystemType.FLUTTER -> PackageManagerType.PUB to if (hasAnyUnderRoot(rootFiles, root, "pubspec.lock")) "pubspec.lock" else null
            EcosystemType.REACT_NATIVE -> {
                val lock = when {
                    hasAnyUnderRoot(rootFiles, root, "pnpm-lock.yaml") -> "pnpm-lock.yaml"
                    hasAnyUnderRoot(rootFiles, root, "yarn.lock") -> "yarn.lock"
                    hasAnyUnderRoot(rootFiles, root, "package-lock.json") -> "package-lock.json"
                    else -> null
                }
                PackageManagerType.NPM to lock
            }
            EcosystemType.KOTLIN_ANDROID, EcosystemType.JAVA_ANDROID, EcosystemType.CPP_NDK_ANDROID ->
                PackageManagerType.GRADLE to if (hasAnyUnderRoot(rootFiles, root, "gradle/libs.versions.toml")) "libs.versions.toml" else null
            EcosystemType.UNSUPPORTED -> PackageManagerType.NONE to null
        }
    }

    private fun parseNativeLibraries(
        rootFiles: List<String>,
        configTexts: Map<String, String>,
    ): List<String> {
        val libs = mutableSetOf<String>()
        rootFiles.filter { it.endsWith("CMakeLists.txt") }.forEach { key ->
            val text = configTexts[key].orEmpty()
            Regex("""add_library\(\s*([A-Za-z0-9_.-]+)""").findAll(text).forEach { m ->
                libs.add(m.groupValues[1])
            }
        }
        rootFiles.filter { it.endsWith("Android.mk") }.forEach { key ->
            val text = configTexts[key].orEmpty()
            Regex("""(?m)^\s*LOCAL_MODULE\s*:=\s*([A-Za-z0-9_.-]+)""").findAll(text).forEach { m ->
                libs.add(m.groupValues[1])
            }
        }
        return libs.toList().take(10)
    }

    private fun selectRecommendedJava(detectedJava: String?, agpVersion: String?): String {
        val agpMajor = agpVersion?.substringBefore('.')?.toIntOrNull()
        return when {
            detectedJava == "21" -> "21"
            detectedJava == "17" -> "17"
            agpMajor != null && agpMajor >= 8 -> "17"
            else -> "17"
        }
    }

    private fun parseGradleVersion(props: String): String? {
        return Regex("""distributionUrl=.*gradle-([0-9]+\.[0-9]+(?:\.[0-9]+)?)-""")
            .find(props)?.groupValues?.get(1)
    }

    private fun parseJavaVersion(gradle: String, gradleProps: String): String? {
        Regex("""jvmToolchain\(\s*(\d+)\s*\)""").find(gradle)?.groupValues?.get(1)?.let { return it }
        Regex("""JavaVersion\.VERSION_(\d+)""").find(gradle)?.groupValues?.get(1)?.let { return it }
        Regex("""jvmTarget\s*(?:=|\s)\s*["'](?:1\.)?(\d+)["']""").find(gradle)?.groupValues?.get(1)?.let { return it }
        Regex("""org\.gradle\.java\.home=.*?(17|21|11)""").find(gradleProps)?.groupValues?.get(1)?.let { return it }
        return null
    }

    private fun parseVersionFromGradleOrToml(gradle: String, toml: String, keys: List<String>): String? {
        for (k in keys) {
            Regex("""(?m)^\s*$k\s*=\s*["']([^"']+)["']""").find(toml)?.groupValues?.get(1)?.let { return it }
            Regex("""id\s*\(?\s*["']$k["']\s*\)?\s*(?:version\s*)?["']([^"']+)["']""")
                .find(gradle)?.groupValues?.get(1)?.let { return it }
        }
        return null
    }

    private fun parseFlutterVersion(pubspec: String, fvmrc: String): String? {
        Regex(""""flutter"\s*:\s*"([^"]+)"""").find(fvmrc)?.groupValues?.get(1)?.let { return it }
        Regex("""(?m)^\s*flutter\s*:\s*["']?([^"'\s]+)["']?""").find(pubspec)?.groupValues?.get(1)?.let { return it }
        return null
    }

    private fun parseProductFlavors(gradle: String): List<String> {
        val idx = gradle.indexOf("productFlavors")
        if (idx < 0) return emptyList()
        val slice = gradle.substring(idx, minOf(gradle.length, idx + 1500))
        val flavors = mutableSetOf<String>()
        Regex("""create\(\s*["']([A-Za-z0-9_]+)["']\s*\)""").findAll(slice).forEach {
            flavors.add(it.groupValues[1])
        }
        Regex("""(?m)^\s*([a-zA-Z][a-zA-Z0-9_]*)\s*\{""").findAll(slice).forEach {
            val name = it.groupValues[1]
            if (name !in setOf("productFlavors", "flavorDimensions", "buildConfigField", "manifestPlaceholders")) {
                flavors.add(name)
            }
        }
        return flavors.toList().take(12)
    }

    private fun parseAbiFilters(gradle: String): List<String> {
        val abis = mutableSetOf<String>()
        listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86").forEach { abi ->
            if (gradle.contains(abi)) abis.add(abi)
        }
        return abis.toList()
    }

    private fun extractYamlName(yaml: String): String? =
        Regex("""(?m)^\s*name\s*:\s*["']?([A-Za-z0-9_.-]+)["']?""").find(yaml)?.groupValues?.get(1)

    private fun extractGradleRootName(settings: String): String? =
        Regex("""rootProject\.name\s*=\s*["']([^"']+)["']""").find(settings)?.groupValues?.get(1)

    private fun parentDir(path: String): String {
        val idx = path.lastIndexOf('/')
        return if (idx < 0) "" else path.substring(0, idx)
    }

    private fun depthOf(path: String): Int = path.count { it == '/' }

    private fun isDescendant(childRoot: String, parentRoot: String): Boolean {
        if (parentRoot.isEmpty()) return childRoot.isNotEmpty()
        return childRoot.startsWith("$parentRoot/")
    }

    private fun filesUnderRoot(paths: List<String>, root: String): List<String> {
        return if (root.isEmpty()) paths else paths.filter { it.startsWith("$root/") }
    }

    private fun hasUnderRoot(paths: List<String>, root: String, relPath: String): Boolean {
        val full = if (root.isEmpty()) relPath else "$root/$relPath"
        return paths.any { it == full }
    }

    private fun hasAnyUnderRoot(paths: List<String>, root: String, vararg relPaths: String): Boolean =
        relPaths.any { hasUnderRoot(paths, root, it) }

    private fun hasDirPrefix(paths: List<String>, root: String, relDir: String): Boolean {
        val prefix = if (root.isEmpty()) relDir else "$root/$relDir"
        return paths.any { it.startsWith(prefix) }
    }

    private fun findFirstKey(rootFiles: List<String>, root: String, relCandidates: List<String>): String? {
        for (rel in relCandidates) {
            val full = if (root.isEmpty()) rel else "$root/$rel"
            if (rootFiles.any { it == full }) return full
        }
        return null
    }

    private fun rootDisplayName(root: String, fallback: String): String {
        if (root.isEmpty()) return fallback
        return root.substringAfterLast('/').ifBlank { fallback }
    }

    private data class RnPackageMeta(
        val appName: String? = null,
        val hasReactNative: Boolean = false,
        val hasExpo: Boolean = false,
    )

    private fun parseReactNativePackageJson(pkgText: String): RnPackageMeta {
        if (pkgText.isBlank()) return RnPackageMeta()
        val hasRn = Regex(""""react-native"\s*:""").containsMatchIn(pkgText)
        val hasExpo = Regex(""""expo"\s*:""").containsMatchIn(pkgText)
        val name = Regex(""""name"\s*:\s*"([^"]+)"""").find(pkgText)?.groupValues?.get(1)
            ?.takeIf { it.isNotBlank() }
        return RnPackageMeta(appName = name, hasReactNative = hasRn, hasExpo = hasExpo)
    }

    private fun extractExpoAndroidPackage(
        rootFiles: List<String>,
        root: String,
        configTexts: Map<String, String>,
    ): String? {
        val appJsonKey = findFirstKey(rootFiles, root, listOf("app.json")) ?: return null
        val text = configTexts[appJsonKey].orEmpty()
        if (text.isBlank()) return null
        val androidBlock = Regex(""""android"\s*:\s*\{([^}]*)\}""", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
            ?: return null
        return Regex(""""package"\s*:\s*"([^"]+)"""").find(androidBlock)?.groupValues?.get(1)
            ?.takeIf { it.isNotBlank() }
    }

    private fun unsupported(reason: String): ProjectDetectionResult = ProjectDetectionResult(
        ecosystem = EcosystemType.UNSUPPORTED,
        projectRoot = "",
        projectName = "Noma'lum loyiha",
        blockingReason = reason,
        isSupported = false,
    )
}
