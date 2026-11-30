package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ApkStorageManager
import com.example.data.local.BuildHistoryRepository
import com.example.data.local.ProjectRepository
import com.example.data.zip.ZipProjectProcessor
import com.example.domain.model.BuildMode
import com.example.domain.model.BuildRecord
import com.example.domain.model.BuildStage
import com.example.domain.model.DiagnosticReport
import com.example.domain.model.EcosystemType
import com.example.domain.model.ErrorCategory
import com.example.domain.model.ErrorSource
import com.example.domain.model.ImportedProjectRecord
import com.example.domain.model.OutputFormat
import com.example.domain.model.RepairKind
import com.example.domain.model.RepairRecord
import com.example.domain.model.SigningStatus
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun readStringFromContext_returnsCloudApkBuilder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Cloud APK Builder", appName)
    }

    @Test
    fun roomPersistence_savesProjectsAndBuildRecords() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempRoot = Files.createTempDirectory("robo_room_test").toFile()
        try {
            val sampleZip = File(tempRoot, "kotlin_demo.zip")
            ZipOutputStream(FileOutputStream(sampleZip)).use { zos ->
                zos.putNextEntry(ZipEntry("settings.gradle.kts"))
                zos.write("rootProject.name = \"Demo\"".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("app/build.gradle.kts"))
                zos.write("plugins { id(\"com.android.application\") }".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("app/src/main/MainActivity.kt"))
                zos.write("class MainActivity".toByteArray())
                zos.closeEntry()
            }

            val inspection = ZipProjectProcessor.inspectAndStageFile(
                sourceZip = sampleZip,
                displayFileName = "kotlin_demo.zip",
                stagingWorkDir = File(tempRoot, "stage"),
            )

            val projectRepo = ProjectRepository(context)
            val project = ImportedProjectRecord(
                id = "proj-1",
                name = "Demo",
                sourceFileName = "kotlin_demo.zip",
                zipSha256 = inspection.zipSha256,
                stagingWorkDir = tempRoot.absolutePath,
                inspection = inspection,
            )
            projectRepo.saveProject(project)
            val loadedProject = projectRepo.getProject("proj-1")
            assertNotNull(loadedProject)
            assertEquals(EcosystemType.KOTLIN_ANDROID, loadedProject?.inspection?.detection?.ecosystem)

            val historyRepo = BuildHistoryRepository(context)
            val record = BuildRecord(
                id = "build-1",
                projectId = "proj-1",
                projectName = "Demo",
                ecosystem = EcosystemType.KOTLIN_ANDROID,
                outputFormat = OutputFormat.APK,
                buildMode = BuildMode.DEBUG,
                signingStatus = SigningStatus.DEBUG_KEY,
                stage = BuildStage.READY,
                statusTitle = "Tayyor",
                statusDetail = "APK tekshirildi",
                retryCount = 1,
                repairHistory = listOf(
                    RepairRecord(
                        kind = RepairKind.DEBUG_SIGNING_CONFIG,
                        filePath = "app/build.gradle.kts",
                        descriptionUz = "debugConfig olib tashlandi",
                    ),
                ),
                diagnostic = DiagnosticReport(
                    category = ErrorCategory.SIGNING,
                    source = ErrorSource.CONFIG_OR_SIGNING,
                    rootErrorMessage = "validateSigningDebug",
                    explanationUz = "Debug signing",
                    suggestionsUz = listOf("Auto fix"),
                    isRetryable = true,
                    autoFixSafe = true,
                    autoRepairKind = RepairKind.DEBUG_SIGNING_CONFIG,
                ),
            )
            historyRepo.saveBuild(record)
            val loadedBuild = historyRepo.getBuild("build-1")
            assertNotNull(loadedBuild)
            assertEquals("proj-1", loadedBuild?.projectId)
            assertEquals(BuildStage.READY, loadedBuild?.stage)
            assertEquals(1, loadedBuild?.retryCount)
            assertEquals(1, loadedBuild?.repairHistory?.size)
            assertEquals(RepairKind.DEBUG_SIGNING_CONFIG, loadedBuild?.repairHistory?.first()?.kind)
            assertEquals(RepairKind.DEBUG_SIGNING_CONFIG, loadedBuild?.diagnostic?.autoRepairKind)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun apkStorageManager_verifiesSignaturePresenceAccurately() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = ApkStorageManager(context)
        val tempRoot = Files.createTempDirectory("sig_inspect_test").toFile()
        try {
            val signedLikeApk = File(tempRoot, "signed.apk")
            ZipOutputStream(FileOutputStream(signedLikeApk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(ByteArray(300) { 1 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("META-INF/CERT.RSA"))
                zos.write(ByteArray(64) { 2 })
                zos.closeEntry()
            }
            val unsignedApk = File(tempRoot, "unsigned.apk")
            ZipOutputStream(FileOutputStream(unsignedApk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(ByteArray(300) { 1 })
                zos.closeEntry()
            }

            val signedRes = storage.inspectSignature(signedLikeApk, OutputFormat.APK)
            assertTrue(signedRes.verified)

            val unsignedRes = storage.inspectSignature(unsignedApk, OutputFormat.APK)
            assertFalse(unsignedRes.verified)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun apkStorageManager_extractsDeeplyNestedAabArtifact() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = ApkStorageManager(context)
        val tempRoot = Files.createTempDirectory("nested_aab_test").toFile()
        try {
            val aabBytes = java.io.ByteArrayOutputStream().use { baos ->
                ZipOutputStream(baos).use { zos ->
                    zos.putNextEntry(ZipEntry("BundleConfig.pb"))
                    zos.write(ByteArray(300) { 3 })
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("base/manifest/AndroidManifest.xml"))
                    zos.write(ByteArray(120) { 4 })
                    zos.closeEntry()
                }
                baos.toByteArray()
            }
            val artifactZip = File(tempRoot, "tayyor-aab.zip")
            ZipOutputStream(FileOutputStream(artifactZip)).use { zos ->
                zos.putNextEntry(ZipEntry("app/build/outputs/bundle/release/app-release.aab"))
                zos.write(aabBytes)
                zos.closeEntry()
            }

            val details = storage.extractAndVerifyArtifact(
                artifactZipFile = artifactZip,
                repoName = "demo-aab",
                expectedFormat = OutputFormat.AAB,
                signingStatus = SigningStatus.DEBUG_KEY,
                artifactId = 42L,
                expiresAtIso = null,
            )
            assertEquals(OutputFormat.AAB, details.format)
            assertTrue(details.verifiedIntegrity)
            assertTrue(details.fileName.endsWith(".aab"))
            assertTrue(File(details.filePath).exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
