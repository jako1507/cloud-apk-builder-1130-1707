package com.example.domain.model

import com.squareup.moshi.JsonClass

enum class EcosystemType(
    val displayName: String,
    val badge: String,
    val supportsAab: Boolean,
    val supportsApk: Boolean,
    val supportsFlavors: Boolean,
    val notesUz: String,
) {
    KOTLIN_ANDROID(
        displayName = "Native Android (Kotlin / Compose)",
        badge = "Kotlin",
        supportsAab = true,
        supportsApk = true,
        supportsFlavors = true,
        notesUz = "Kotlin / Jetpack Compose / XML loyihasi Gradle orqali APK va AAB qilib yig'iladi",
    ),
    JAVA_ANDROID(
        displayName = "Native Android (Java)",
        badge = "Java",
        supportsAab = true,
        supportsApk = true,
        supportsFlavors = true,
        notesUz = "Java Android SDK loyihasi Gradle orqali APK va AAB qilib yig'iladi",
    ),
    FLUTTER(
        displayName = "Flutter (Dart)",
        badge = "Flutter",
        supportsAab = true,
        supportsApk = true,
        supportsFlavors = true,
        notesUz = "Flutter Android loyihasi flutter build apk / appbundle orqali yig'iladi",
    ),
    CPP_NDK_ANDROID(
        displayName = "Android C++ / NDK (CMake / JNI)",
        badge = "C++ / NDK",
        supportsAab = true,
        supportsApk = true,
        supportsFlavors = true,
        notesUz = "NDK, CMake va JNI nativ kutubxonalari Android ilova moduli bilan birga yig'iladi",
    ),
    REACT_NATIVE(
        displayName = "React Native / Expo (JS / TS)",
        badge = "React Native",
        supportsAab = true,
        supportsApk = true,
        supportsFlavors = false,
        notesUz = "React Native va Expo (TypeScript / JavaScript) loyihalari Gradle orqali APK va AAB qilib yig'iladi",
    ),
    UNSUPPORTED(
        displayName = "Qo'llab-quvvatlanmaydigan loyiha",
        badge = "Noma'lum",
        supportsAab = false,
        supportsApk = false,
        supportsFlavors = false,
        notesUz = "Faqat Kotlin, Java, Flutter (Dart), React Native/Expo va C++ NDK Android loyihalari qo'llab-quvvatlanadi",
    ),
}

enum class PackageManagerType(val label: String) {
    NONE("Yo'q"),
    GRADLE("Gradle"),
    PUB("Dart Pub"),
    NPM("npm / Yarn / pnpm"),
}

enum class OutputFormat(val label: String, val extension: String) {
    APK("APK (.apk)", "apk"),
    AAB("App Bundle (.aab)", "aab"),
}

enum class BuildMode(val label: String) {
    DEBUG("Debug"),
    RELEASE("Release"),
}

enum class CpuAbiOption(val label: String, val abiFilter: String?) {
    UNIVERSAL("Universal (Barchasi)", null),
    ARM64_V8A("arm64-v8a (64-bit)", "arm64-v8a"),
    ARMEABI_V7A("armeabi-v7a (32-bit)", "armeabi-v7a"),
    X86_64("x86_64 (Emulator)", "x86_64"),
}

enum class SigningStatus(val labelUz: String, val isSigned: Boolean) {
    DEBUG_KEY("Debug kaliti bilan imzolangan", true),
    SIGNED_RELEASE("Release Keystore bilan imzolangan", true),
    UNSIGNED_RELEASE("Imzolanmagan Release (Unsigned)", false),
}

enum class RepoTargetMode(val labelUz: String) {
    CREATE_NEW_PUBLIC("Yangi Public repozitoriy ochish"),
    REUSE_EXISTING_PUBLIC("Mavjud Public repozitoriydan foydalanish"),
}

enum class IssueSeverity(val labelUz: String) {
    INFO("Ma'lumot"),
    WARNING("Ogohlantirish"),
    ERROR("Xatolik"),
}

@JsonClass(generateAdapter = true)
data class ProjectAnalysisIssue(
    val severity: IssueSeverity,
    val titleUz: String,
    val detailUz: String,
    val filePath: String? = null,
    val suggestionUz: String? = null,
    val autoFixSafe: Boolean = false,
)

@JsonClass(generateAdapter = true)
data class CompatibilityRecommendation(
    val toolName: String,
    val detectedVersion: String? = null,
    val recommendedVersion: String,
    val reasonUz: String,
)

@JsonClass(generateAdapter = true)
data class CandidateTarget(
    val rootPath: String,
    val displayName: String,
    val ecosystem: EcosystemType,
    val moduleName: String = "app",
    val hasAndroidPlatform: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class ProjectDetectionResult(
    val ecosystem: EcosystemType,
    val projectRoot: String,
    val projectName: String,
    val appModuleName: String = "app",
    val packageManager: PackageManagerType = PackageManagerType.NONE,
    val lockfileName: String? = null,
    val candidateTargets: List<CandidateTarget> = emptyList(),
    val applicationId: String? = null,
    val minSdk: String? = null,
    val compileSdk: String? = null,
    val targetSdk: String? = null,
    val gradleVersion: String? = null,
    val hasGradleWrapper: Boolean = false,
    val hasGradleWrapperJar: Boolean = false,
    val javaVersion: String? = null,
    val agpVersion: String? = null,
    val kotlinVersion: String? = null,
    val flutterConstraint: String? = null,
    val ndkVersion: String? = null,
    val cmakeVersion: String? = null,
    val hasCmake: Boolean = false,
    val hasCompose: Boolean = false,
    val hasXmlLayouts: Boolean = false,
    val hasSigningConfigInGradle: Boolean = false,
    val hasBrokenDebugSigningConfig: Boolean = false,
    val brokenDebugSigningFiles: List<String> = emptyList(),
    val hasAndroidPlatform: Boolean = true,
    val hasExpoConfig: Boolean = false,
    val jsPackageManager: String? = null,
    val nodeVersion: String? = null,
    val jniDirs: List<String> = emptyList(),
    val nativeLibraries: List<String> = emptyList(),
    val detectedFlavors: List<String> = emptyList(),
    val detectedAbis: List<String> = emptyList(),
    val missingFiles: List<String> = emptyList(),
    val issues: List<ProjectAnalysisIssue> = emptyList(),
    val recommendations: List<CompatibilityRecommendation> = emptyList(),
    val warnings: List<String> = emptyList(),
    val blockingReason: String? = null,
    val isSupported: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class ArchiveInspectionSummary(
    val sourceFileName: String,
    val rawZipBytes: Long,
    val zipSha256: String,
    val totalRawEntries: Int,
    val cleanedFileCount: Int,
    val cleanedUncompressedBytes: Long,
    val skippedGeneratedEntries: Int,
    val stagedZipPath: String,
    val stagedZipBytes: Long,
    val chunkPaths: List<String> = emptyList(),
    val useDirectGitTree: Boolean = false,
    val stagedRootDir: String = "",
    val detection: ProjectDetectionResult,
)

@JsonClass(generateAdapter = true)
data class ImportedProjectRecord(
    val id: String,
    val name: String,
    val sourceFileName: String,
    val zipSha256: String,
    val stagingWorkDir: String,
    val inspection: ArchiveInspectionSummary,
    val linkedRepoFullName: String? = null,
    val preferredBranch: String = "main",
    val importedAtEpochMs: Long = System.currentTimeMillis(),
    val lastAnalyzedAtEpochMs: Long = System.currentTimeMillis(),
    val lastBuildId: String? = null,
)

data class BuildConfiguration(
    val projectId: String? = null,
    val outputFormat: OutputFormat = OutputFormat.APK,
    val buildMode: BuildMode = BuildMode.DEBUG,
    val selectedTargetRoot: String = "",
    val selectedFlavor: String? = null,
    val selectedAbi: CpuAbiOption = CpuAbiOption.UNIVERSAL,
    val manualFrameworkOverride: EcosystemType? = null,
    val customBuildArgs: String = "",
    val attachFirebaseAuto: Boolean = false,
    val repoTargetMode: RepoTargetMode = RepoTargetMode.CREATE_NEW_PUBLIC,
    val targetRepoName: String = "",
    val existingRepoFullName: String? = null,
    val branchName: String = "main",
    val useReleaseSigning: Boolean = false,
)

enum class BuildStage(val labelUz: String) {
    IDLE("Tayyor emas"),
    PREPARING("Tayyorlanmoqda"),
    QUEUED("Navbatda"),
    BUILDING("Yig'ilmoqda"),
    DOWNLOADING("Yuklab olinmoqda"),
    READY("Tayyor"),
    FAILED("Xatolik"),
    CANCELLED("Bekor qilindi"),
}

@JsonClass(generateAdapter = true)
data class BuildStepSnapshot(
    val number: Int,
    val name: String,
    val translatedName: String,
    val status: String,
    val conclusion: String? = null,
)

@JsonClass(generateAdapter = true)
data class BuildJobSnapshot(
    val jobId: Long,
    val name: String,
    val status: String,
    val conclusion: String? = null,
    val startedAt: String? = null,
    val completedAt: String? = null,
    val steps: List<BuildStepSnapshot> = emptyList(),
)

enum class ErrorCategory(val labelUz: String) {
    GRADLE("Gradle / AGP"),
    KOTLIN("Kotlin"),
    JAVA("Java / JDK"),
    FLUTTER("Flutter / Dart"),
    REACT_NATIVE("React Native / Expo / Node"),
    CPP_NDK("C++ / NDK / CMake"),
    DEPENDENCY("Kutubxonalar (Dependencies)"),
    ANDROID_SDK("Android SDK / Build Tools"),
    PERMISSIONS("Ruxsatlar / GitHub Token"),
    SIGNING("Imzolash (Signing / Keystore)"),
    NETWORK("Tarmoq / Rate Limit"),
    GITHUB_API("GitHub API"),
    GITHUB_RUNNER("GitHub Actions Muhiti"),
    WORKFLOW("Workflow Konfiguratsiyasi"),
    UNKNOWN("Umumiy Xatolik"),
}

enum class RepairKind(val labelUz: String) {
    DEBUG_SIGNING_CONFIG("Debug imzolash (debugConfig / debug.keystore) tuzatish"),
    MISSING_GRADLE_WRAPPER("Gradle Wrapper (gradlew) yaratish"),
    GRADLE_WRAPPER_PERMISSION("gradlew bajarish huquqini berish"),
    STRAY_LOCAL_PROPERTIES("Ortiqcha local.properties faylini tozalash"),
}

@JsonClass(generateAdapter = true)
data class RepairRecord(
    val kind: RepairKind,
    val filePath: String,
    val descriptionUz: String,
    val appliedAtEpochMs: Long = System.currentTimeMillis(),
)

enum class ErrorSource(val labelUz: String) {
    USER_SOURCE("Loyiha kodi / konfiguratsiyasida"),
    BUILD_ENVIRONMENT("Build muhiti / toolchainda"),
    CONFIG_OR_SIGNING("Imzolash / GitHub sozlamasida"),
    GITHUB_API_OR_NETWORK("Tarmoq / GitHub infratuzilmasida"),
}

@JsonClass(generateAdapter = true)
data class DiagnosticReport(
    val category: ErrorCategory,
    val source: ErrorSource,
    val failingTaskOrStep: String? = null,
    val rootErrorMessage: String,
    val explanationUz: String,
    val affectedFiles: List<String> = emptyList(),
    val suggestionsUz: List<String>,
    val isRetryable: Boolean,
    val autoFixSafe: Boolean = false,
    val autoRepairKind: RepairKind? = null,
)

@JsonClass(generateAdapter = true)
data class ArtifactDetails(
    val filePath: String,
    val fileName: String,
    val format: OutputFormat,
    val sizeBytes: Long,
    val sha256: String,
    val packageName: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val signingStatus: SigningStatus,
    val signatureVerified: Boolean = false,
    val signerSummary: String? = null,
    val downloadsLocationLabel: String,
    val artifactId: Long? = null,
    val artifactExpiresAtIso: String? = null,
    val downloadedAtEpochMs: Long = System.currentTimeMillis(),
    val verifiedIntegrity: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class BuildRecord(
    val id: String,
    val projectId: String? = null,
    val projectName: String,
    val zipSha256: String = "",
    val ecosystem: EcosystemType,
    val projectRoot: String = "",
    val outputFormat: OutputFormat,
    val buildMode: BuildMode,
    val variantLabel: String = "debug",
    val abiFilter: String? = null,
    val signingStatus: SigningStatus,
    val firebaseAttached: Boolean = false,
    val repoFullName: String = "",
    val repoUrl: String = "",
    val workflowName: String = "",
    val workflowRunId: Long? = null,
    val workflowHtmlUrl: String? = null,
    val stage: BuildStage = BuildStage.IDLE,
    val statusTitle: String = "",
    val statusDetail: String = "",
    val githubRunStatus: String? = null,
    val githubConclusion: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val startedAtIso: String? = null,
    val completedAtIso: String? = null,
    val completedAtEpochMs: Long? = null,
    val durationSeconds: Long? = null,
    val jobs: List<BuildJobSnapshot> = emptyList(),
    val artifact: ArtifactDetails? = null,
    val diagnostic: DiagnosticReport? = null,
    val fullLog: String? = null,
    val targetBranch: String = "main",
    val headCommitSha: String? = null,
    val retryCount: Int = 0,
    val maxRetries: Int = 2,
    val repairHistory: List<RepairRecord> = emptyList(),
)

data class ReleaseSigningSummary(
    val isConfigured: Boolean,
    val keystoreFileName: String = "",
    val keyAlias: String = "",
    val keystoreSizeBytes: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
)

data class BuildDefaults(
    val defaultOutputFormat: OutputFormat = OutputFormat.APK,
    val defaultBuildMode: BuildMode = BuildMode.DEBUG,
    val defaultAbi: CpuAbiOption = CpuAbiOption.UNIVERSAL,
    val defaultFirebaseAuto: Boolean = false,
)

data class StorageStats(
    val stagedAndCacheBytes: Long,
    val downloadedArtifactsBytes: Long,
    val artifactFileCount: Int,
)
