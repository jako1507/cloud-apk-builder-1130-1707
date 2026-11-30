package com.example.data.workflow

import com.example.data.repair.GradleProjectRepairEngine
import com.example.domain.model.BuildConfiguration
import com.example.domain.model.BuildMode
import com.example.domain.model.CpuAbiOption
import com.example.domain.model.EcosystemType
import com.example.domain.model.OutputFormat
import com.example.domain.model.ProjectDetectionResult
import java.util.Locale

enum class StagedSourceLayout {
    DIRECT_FILES,
    SINGLE_ZIP,
    CHUNKED_ZIP,
}

data class GeneratedWorkflow(
    val workflowName: String,
    val fileName: String,
    val yamlContent: String,
    val variantLabel: String,
)

object WorkflowGenerator {

    const val DEFAULT_WORKFLOW_PATH = ".github/workflows/android-build.yml"

    private val safeNameRegex = Regex("""^[A-Za-z0-9._/\-]+$""")
    private val safeModuleRegex = Regex("""^[A-Za-z0-9_.-]+$""")
    private val safeFlavorRegex = Regex("""^[A-Za-z0-9_]+$""")
    private val safeVersionRegex = Regex("""^[0-9]+(?:\.[0-9]+){1,3}$""")
    private val safeFlagTokenRegex = Regex("""^-[A-Za-z0-9._=:/+,@-]+$""")

    fun generate(
        detection: ProjectDetectionResult,
        config: BuildConfiguration,
        layout: StagedSourceLayout,
        hasSigningSecrets: Boolean,
    ): GeneratedWorkflow {
        val ecosystem = config.manualFrameworkOverride ?: detection.ecosystem
        require(
            ecosystem in setOf(
                EcosystemType.KOTLIN_ANDROID,
                EcosystemType.JAVA_ANDROID,
                EcosystemType.FLUTTER,
                EcosystemType.CPP_NDK_ANDROID,
                EcosystemType.REACT_NATIVE,
            ),
        ) {
            "Faqat Kotlin, Java, Flutter, React Native/Expo va C++ NDK Android loyihalari uchun workflow yaratiladi."
        }

        val effectiveRoot = sanitizeRelativeSubdir(config.selectedTargetRoot.ifBlank { detection.projectRoot })
        val safeBranch = sanitizeBranchName(config.branchName)
        val safeModule = sanitizeModuleName(detection.appModuleName)
        val safeFlavor = sanitizeFlavor(config.selectedFlavor)
        val modeLabel = if (config.buildMode == BuildMode.RELEASE) "release" else "debug"
        val flavorCap = safeFlavor?.replaceFirstChar { it.uppercaseChar() }.orEmpty()
        val variantLabel = if (safeFlavor != null) "$safeFlavor-$modeLabel" else modeLabel
        val workflowName = "Cloud APK Builder - ${ecosystem.badge}"
        val artifactName = if (config.outputFormat == OutputFormat.AAB) "tayyor-aab" else "tayyor-apk"
        val toolchain = GradleProjectRepairEngine.selectCompatibleToolchain(
            agpVersion = detection.agpVersion,
            kotlinVersion = detection.kotlinVersion,
            existingGradleVersion = detection.gradleVersion,
            detectedJavaVersion = detection.javaVersion,
            compileSdk = detection.compileSdk,
        )
        val javaVer = selectCompatibleJava(toolchain.recommendedJavaVersion)
        val isSignedBuild = config.buildMode == BuildMode.DEBUG || hasSigningSecrets

        val sb = StringBuilder()
        sb.appendLine("name: $workflowName")
        sb.appendLine()
        sb.appendLine("on:")
        sb.appendLine("  push:")
        sb.appendLine("    branches: [ \"$safeBranch\" ]")
        sb.appendLine("  workflow_dispatch:")
        sb.appendLine()
        sb.appendLine("permissions:")
        sb.appendLine("  contents: read")
        sb.appendLine()
        sb.appendLine("concurrency:")
        sb.appendLine("  group: cloud-apk-builder-\${{ github.ref }}")
        sb.appendLine("  cancel-in-progress: true")
        sb.appendLine()
        sb.appendLine("jobs:")
        sb.appendLine("  build:")
        sb.appendLine("    runs-on: ubuntu-latest")
        sb.appendLine("    timeout-minutes: 45")
        sb.appendLine("    steps:")
        sb.appendLine("      - name: Checkout repository")
        sb.appendLine("        uses: actions/checkout@v4")
        sb.appendLine()

        appendPrepareSourceStep(
            sb = sb,
            layout = layout,
            cleanRoot = effectiveRoot,
            appModule = safeModule,
            attachFirebaseAuto = config.attachFirebaseAuto,
        )

        when (ecosystem) {
            EcosystemType.KOTLIN_ANDROID,
            EcosystemType.JAVA_ANDROID,
            EcosystemType.CPP_NDK_ANDROID,
            -> appendNativeAndroidSteps(
                sb = sb,
                detection = detection,
                config = config,
                ecosystem = ecosystem,
                javaVer = javaVer,
                compatGradleVer = toolchain.recommendedGradleVersion,
                appModule = safeModule,
                flavorCap = flavorCap,
                hasSigningSecrets = hasSigningSecrets,
            )

            EcosystemType.FLUTTER -> appendFlutterSteps(
                sb = sb,
                detection = detection,
                config = config,
                javaVer = javaVer,
                compatGradleVer = toolchain.recommendedGradleVersion,
                safeFlavor = safeFlavor,
                hasSigningSecrets = hasSigningSecrets,
            )

            EcosystemType.REACT_NATIVE -> appendReactNativeSteps(
                sb = sb,
                detection = detection,
                config = config,
                javaVer = javaVer,
                compatGradleVer = toolchain.recommendedGradleVersion,
                appModule = safeModule,
                hasSigningSecrets = hasSigningSecrets,
            )

            EcosystemType.UNSUPPORTED -> Unit
        }

        appendLocateAndVerifyStep(
            sb = sb,
            format = config.outputFormat,
            expectSigned = isSignedBuild,
            artifactName = artifactName,
        )
        appendCleanupStep(sb)

        val yaml = sb.toString().replace("\t", "  ")
        val validationErrors = validateYamlStructure(yaml)
        require(validationErrors.isEmpty()) {
            "Workflow YAML tekshiruvida xato: ${validationErrors.joinToString("; ")}"
        }

        return GeneratedWorkflow(
            workflowName = workflowName,
            fileName = DEFAULT_WORKFLOW_PATH,
            yamlContent = yaml,
            variantLabel = variantLabel,
        )
    }

    fun validateYamlStructure(yaml: String): List<String> {
        val errors = mutableListOf<String>()
        val lines = yaml.lines()
        if (lines.any { it.contains('\t') }) {
            errors.add("YAML ichida tab belgisi bo'lmasligi kerak")
        }
        for (requiredKey in listOf("name:", "on:", "permissions:", "jobs:")) {
            if (lines.none { it.trimStart().startsWith(requiredKey) }) {
                errors.add("Majburiy kalit topilmadi: $requiredKey")
            }
        }
        if (yaml.contains("|| true")) {
            errors.add("Xatolarni yashiruvchi '|| true' konstruksiyasi taqiqlangan")
        }
        val secretPatterns = listOf("ghp_", "github_pat_", "AIzaSy", "-----BEGIN ")
        for (pattern in secretPatterns) {
            if (yaml.contains(pattern)) {
                errors.add("Workflow YAML ichida maxfiy kalit izi aniqlandi")
            }
        }
        return errors
    }

    fun sanitizeCustomBuildArgs(rawArgs: String): List<String> {
        if (rawArgs.isBlank()) return emptyList()
        val tokens = rawArgs.trim().split(Regex("""\s+"""))
        val sanitized = mutableListOf<String>()
        for (token in tokens) {
            require(safeFlagTokenRegex.matches(token)) {
                "Ruxsat etilmagan build argumenti: '$token'. Faqat xavfsiz '-' bayroqlariga ruxsat beriladi."
            }
            val lower = token.lowercase()
            require(!lower.startsWith("-pandroid.injected.signing")) {
                "Imzolash parametrlari faqat GitHub Secrets orqali uzatiladi."
            }
            sanitized.add(token)
        }
        return sanitized
    }

    private fun appendPrepareSourceStep(
        sb: StringBuilder,
        layout: StagedSourceLayout,
        cleanRoot: String,
        appModule: String,
        attachFirebaseAuto: Boolean,
    ) {
        sb.appendLine("      - name: Prepare Project Workspace")
        sb.appendLine("        id: prepare")
        sb.appendLine("        shell: bash")
        sb.appendLine("        env:")
        sb.appendLine("          TARGET_SUBDIR: \"$cleanRoot\"")
        sb.appendLine("          ANDROID_APP_MODULE: \"$appModule\"")
        sb.appendLine("        run: |")
        sb.appendLine("          set -euo pipefail")
        sb.appendLine("          mkdir -p work_root")
        when (layout) {
            StagedSourceLayout.DIRECT_FILES -> {
                sb.appendLine("          shopt -s dotglob nullglob")
                sb.appendLine("          for item in *; do")
                sb.appendLine("            if [ \"\$item\" != \"work_root\" ] && [ \"\$item\" != \".github\" ] && [ \"\$item\" != \".git\" ] && [ \"\$item\" != \"firebase-config.json\" ]; then")
                sb.appendLine("              mv \"\$item\" work_root/")
                sb.appendLine("            fi")
                sb.appendLine("          done")
            }

            StagedSourceLayout.SINGLE_ZIP -> {
                sb.appendLine("          unzip -q -o project.zip -d work_root")
            }

            StagedSourceLayout.CHUNKED_ZIP -> {
                sb.appendLine("          cat project.zip.* > combined_project.zip")
                sb.appendLine("          unzip -q -o combined_project.zip -d work_root")
                sb.appendLine("          rm -f combined_project.zip")
            }
        }
        sb.appendLine("          rm -rf work_root/__MACOSX")
        sb.appendLine("          mkdir -p src_project")
        sb.appendLine("          shopt -s dotglob nullglob")
        sb.appendLine("          if [ -n \"\$TARGET_SUBDIR\" ] && [ -d \"work_root/\$TARGET_SUBDIR\" ]; then")
        sb.appendLine("            mv \"work_root/\$TARGET_SUBDIR\"/* src_project/")
        sb.appendLine("          else")
        sb.appendLine("            mv work_root/* src_project/")
        sb.appendLine("          fi")
        sb.appendLine("          rm -rf work_root")
        appendRunnerPreflightRepairScript(sb)
        sb.appendLine("          PROJECT_DIR=\"src_project\"")
        sb.appendLine("          if [ ! -f \"src_project/pubspec.yaml\" ] && [ ! -f \"src_project/package.json\" ] && [ ! -f \"src_project/settings.gradle\" ] && [ ! -f \"src_project/settings.gradle.kts\" ] && [ ! -f \"src_project/build.gradle\" ] && [ ! -f \"src_project/build.gradle.kts\" ]; then")
        sb.appendLine("            DETECTED_MARKER=\$({ find src_project -maxdepth 4 -type f \\( -name \"pubspec.yaml\" -o -name \"package.json\" -o -name \"settings.gradle.kts\" -o -name \"settings.gradle\" -o -name \"build.gradle.kts\" -o -name \"build.gradle\" \\) ! -path \"*/.*\" ! -path \"*/node_modules/*\" ! -path \"*/build/*\" | awk -F/ '{print NF, \$0}' | sort -n | head -n 1 | cut -d' ' -f2-; } || :)")
        sb.appendLine("            if [ -n \"\$DETECTED_MARKER\" ]; then")
        sb.appendLine("              CAND_DIR=\$(dirname \"\$DETECTED_MARKER\")")
        sb.appendLine("              CAND_BASE=\$(basename \"\$CAND_DIR\")")
        sb.appendLine("              if [ \"\$CAND_BASE\" = \"app\" ] || [ \"\$CAND_BASE\" = \"androidApp\" ]; then")
        sb.appendLine("                CAND_DIR=\$(dirname \"\$CAND_DIR\")")
        sb.appendLine("              fi")
        sb.appendLine("              if [ -d \"\$CAND_DIR\" ]; then")
        sb.appendLine("                PROJECT_DIR=\"\$CAND_DIR\"")
        sb.appendLine("              fi")
        sb.appendLine("            fi")
        sb.appendLine("          fi")
        sb.appendLine("          echo \"Detected project root: \$PROJECT_DIR\"")
        sb.appendLine("          echo \"project_dir=\$PROJECT_DIR\" >> \"\$GITHUB_OUTPUT\"")

        if (attachFirebaseAuto) {
            sb.appendLine("          if [ -f firebase-config.json ]; then")
            sb.appendLine("            FIREBASE_PROJECT_DIR=\"\$PROJECT_DIR\" python3 - << 'PYEOF'")
            sb.appendLine("          import json, os, re, shutil")
            sb.appendLine("          with open('firebase-config.json', 'r', encoding='utf-8') as f:")
            sb.appendLine("              cfg = json.load(f)")
            sb.appendLine("          clients = cfg.get('client', [])")
            sb.appendLine("          pkg_name = clients[0].get('client_info', {}).get('android_client_info', {}).get('package_name', '') if clients else ''")
            sb.appendLine("          proj_root = os.environ.get('FIREBASE_PROJECT_DIR', 'src_project') or 'src_project'")
            sb.appendLine("          mod_name = os.environ.get('ANDROID_APP_MODULE', 'app').strip() or 'app'")
            sb.appendLine("          candidates = [os.path.join(proj_root, mod_name), os.path.join(proj_root, 'app'), os.path.join(proj_root, 'android/app'), proj_root]")
            sb.appendLine("          app_dir = next((d for d in candidates if os.path.isdir(d)), os.path.join(proj_root, mod_name))")
            sb.appendLine("          os.makedirs(app_dir, exist_ok=True)")
            sb.appendLine("          shutil.copyfile('firebase-config.json', os.path.join(app_dir, 'google-services.json'))")
            sb.appendLine("          if pkg_name:")
            sb.appendLine("              for gname in ('build.gradle.kts', 'build.gradle'):")
            sb.appendLine("                  gpath = os.path.join(app_dir, gname)")
            sb.appendLine("                  if os.path.isfile(gpath):")
            sb.appendLine("                      with open(gpath, 'r', encoding='utf-8') as gf:")
            sb.appendLine("                          c = gf.read()")
            sb.appendLine("                      c = re.sub(r'(applicationId\\s*(?:=|\\s)\\s*[\"\\x27])[^\"\\x27]+([\"\\x27])', rf'\\g<1>{pkg_name}\\g<2>', c)")
            sb.appendLine("                      c = re.sub(r'(namespace\\s*(?:=|\\s)\\s*[\"\\x27])[^\"\\x27]+([\"\\x27])', rf'\\g<1>{pkg_name}\\g<2>', c)")
            sb.appendLine("                      with open(gpath, 'w', encoding='utf-8') as gf:")
            sb.appendLine("                          gf.write(c)")
            sb.appendLine("          PYEOF")
            sb.appendLine("          fi")
        }
        sb.appendLine()
    }

    private fun appendRunnerPreflightRepairScript(sb: StringBuilder) {
        sb.appendLine("          python3 - << 'REPAIR_PY'")
        sb.appendLine("          import os, re")
        sb.appendLine("          def strip_block(text, header):")
        sb.appendLine("              pat = re.compile(r'(?m)^[ \\t]*' + re.escape(header) + r'\\s*\\{')")
        sb.appendLine("              while True:")
        sb.appendLine("                  m = pat.search(text)")
        sb.appendLine("                  if not m:")
        sb.appendLine("                      break")
        sb.appendLine("                  i = m.end() - 1")
        sb.appendLine("                  depth = 0")
        sb.appendLine("                  end_idx = -1")
        sb.appendLine("                  while i < len(text):")
        sb.appendLine("                      if text[i] == '{':")
        sb.appendLine("                          depth += 1")
        sb.appendLine("                      elif text[i] == '}':")
        sb.appendLine("                          depth -= 1")
        sb.appendLine("                          if depth == 0:")
        sb.appendLine("                              end_idx = i + 1")
        sb.appendLine("                              break")
        sb.appendLine("                      i += 1")
        sb.appendLine("                  if end_idx < 0:")
        sb.appendLine("                      break")
        sb.appendLine("                  if end_idx < len(text) and text[end_idx] == '\\n':")
        sb.appendLine("                      end_idx += 1")
        sb.appendLine("                  text = text[:m.start()] + text[end_idx:]")
        sb.appendLine("              return text")
        sb.appendLine("          for root, dirs, files in os.walk('src_project'):")
        sb.appendLine("              dirs[:] = [d for d in dirs if d not in ('.git', 'build', 'node_modules', '.dart_tool', '.cxx')]")
        sb.appendLine("              for fn in files:")
        sb.appendLine("                  full = os.path.join(root, fn)")
        sb.appendLine("                  if fn.lower() == 'local.properties':")
        sb.appendLine("                      with open(full, 'r', encoding='utf-8', errors='ignore') as f:")
        sb.appendLine("                          lines = f.read().splitlines()")
        sb.appendLine("                      kept = [ln for ln in lines if not (ln.strip().lower().startswith('sdk.dir') or ln.strip().lower().startswith('ndk.dir') or ':\\\\' in ln or '/Users/' in ln)]")
        sb.appendLine("                      if len(kept) != len(lines):")
        sb.appendLine("                          meaningful = any(ln.strip() and not ln.strip().startswith('#') for ln in kept)")
        sb.appendLine("                          if meaningful:")
        sb.appendLine("                              with open(full, 'w', encoding='utf-8') as wf:")
        sb.appendLine("                                  wf.write('\\n'.join(kept) + '\\n')")
        sb.appendLine("                          else:")
        sb.appendLine("                              os.remove(full)")
        sb.appendLine("                          print('Cloud APK Builder auto-repaired local.properties:', full)")
        sb.appendLine("                  elif fn in ('build.gradle', 'build.gradle.kts'):")
        sb.appendLine("                      with open(full, 'r', encoding='utf-8', errors='ignore') as f:")
        sb.appendLine("                          orig = f.read()")
        sb.appendLine("                      if 'debugConfig' in orig or 'debug.keystore' in orig:")
        sb.appendLine("                          has_debug_ks = os.path.isfile('src_project/debug.keystore') or os.path.isfile(os.path.join(root, 'debug.keystore'))")
        sb.appendLine("                          if 'debugConfig' in orig and not has_debug_ks:")
        sb.appendLine("                              txt = orig")
        sb.appendLine("                              for hdr in ('create(\"debugConfig\")', \"create('debugConfig')\", 'register(\"debugConfig\")', \"register('debugConfig')\", 'debugConfig'):")
        sb.appendLine("                                  txt = strip_block(txt, hdr)")
        sb.appendLine("                              repl = 'signingConfigs.getByName(\"debug\")' if fn.endswith('.kts') else 'signingConfigs.debug'")
        sb.appendLine("                              txt = re.sub(r'signingConfigs\\.(?:getByName|findByName)\\(\\s*[\"\\x27]debugConfig[\"\\x27]\\s*\\)', repl, txt)")
        sb.appendLine("                              txt = re.sub(r'signingConfigs\\.debugConfig\\b', repl, txt)")
        sb.appendLine("                              txt = re.sub(r'\\n{3,}', '\\n\\n', txt)")
        sb.appendLine("                              if txt != orig:")
        sb.appendLine("                                  with open(full, 'w', encoding='utf-8') as wf:")
        sb.appendLine("                                      wf.write(txt)")
        sb.appendLine("                                  print('Cloud APK Builder auto-repaired debug signing:', full)")
        sb.appendLine("          REPAIR_PY")
    }

    private fun appendSetupJavaStep(sb: StringBuilder, javaVersion: String) {
        sb.appendLine("      - name: Set up JDK $javaVersion")
        sb.appendLine("        uses: actions/setup-java@v4")
        sb.appendLine("        with:")
        sb.appendLine("          java-version: '$javaVersion'")
        sb.appendLine("          distribution: 'temurin'")
        sb.appendLine()
    }

    private fun appendSetupAndroidSdkStep(sb: StringBuilder) {
        sb.appendLine("      - name: Set up Android SDK")
        sb.appendLine("        uses: android-actions/setup-android@v3")
        sb.appendLine()
    }

    private fun appendGradleWrapperRecoveryBlock(sb: StringBuilder, indent: String = "          ") {
        sb.appendLine("${indent}if [ ! -f \"gradle/wrapper/gradle-wrapper.jar\" ] || ! unzip -t -q \"gradle/wrapper/gradle-wrapper.jar\" >/dev/null 2>&1 || [ ! -f ./gradlew ]; then")
        sb.appendLine("${indent}  echo \"gradle-wrapper.jar not found, generating automatically...\"")
        sb.appendLine("${indent}  echo \"Cloud APK Builder auto-repaired Gradle Wrapper\"")
        sb.appendLine("${indent}  gradle wrapper --gradle-version \"\$COMPAT_GRADLE_VER\" --distribution-type bin")
        sb.appendLine("${indent}fi")
        sb.appendLine("${indent}chmod +x gradlew")
    }

    private fun appendNativeAndroidSteps(
        sb: StringBuilder,
        detection: ProjectDetectionResult,
        config: BuildConfiguration,
        ecosystem: EcosystemType,
        javaVer: String,
        compatGradleVer: String,
        appModule: String,
        flavorCap: String,
        hasSigningSecrets: Boolean,
    ) {
        appendSetupJavaStep(sb, javaVer)
        appendSetupAndroidSdkStep(sb)

        if (ecosystem == EcosystemType.CPP_NDK_ANDROID || !detection.ndkVersion.isNullOrBlank() || detection.hasCmake) {
            val safeNdkVer = detection.ndkVersion?.trim()?.takeIf { safeVersionRegex.matches(it) } ?: "26.1.10909125"
            val safeCmakeVer = detection.cmakeVersion?.trim()?.takeIf { safeVersionRegex.matches(it) } ?: "3.22.1"
            sb.appendLine("      - name: Install Android NDK and CMake")
            sb.appendLine("        working-directory: \${{ steps.prepare.outputs.project_dir }}")
            sb.appendLine("        shell: bash")
            sb.appendLine("        env:")
            sb.appendLine("          NDK_VER: \"$safeNdkVer\"")
            sb.appendLine("          NDK_PKG: \"ndk;$safeNdkVer\"")
            sb.appendLine("          CMAKE_PKG: \"cmake;$safeCmakeVer\"")
            sb.appendLine("        run: |")
            sb.appendLine("          set -euo pipefail")
            sb.appendLine("          SDK_ROOT=\"\${ANDROID_HOME:-\${ANDROID_SDK_ROOT:-}}\"")
            sb.appendLine("          if [ -z \"\$SDK_ROOT\" ]; then")
            sb.appendLine("            echo \"ERROR: ANDROID_HOME is not set on runner.\" >&2")
            sb.appendLine("            exit 1")
            sb.appendLine("          fi")
            sb.appendLine("          SDKMANAGER_BIN=\"\"")
        sb.appendLine("          if command -v sdkmanager >/dev/null 2>&1; then")
        sb.appendLine("            SDKMANAGER_BIN=\$(command -v sdkmanager)")
        sb.appendLine("          fi")
            sb.appendLine("          if [ -z \"\$SDKMANAGER_BIN\" ] && [ -x \"\$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager\" ]; then")
            sb.appendLine("            SDKMANAGER_BIN=\"\$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager\"")
            sb.appendLine("          fi")
            sb.appendLine("          if [ -z \"\$SDKMANAGER_BIN\" ]; then")
            sb.appendLine("            echo \"ERROR: sdkmanager not found.\" >&2")
            sb.appendLine("            exit 1")
            sb.appendLine("          fi")
            sb.appendLine("          set +o pipefail")
            sb.appendLine("          yes | \"\$SDKMANAGER_BIN\" --licenses >/dev/null 2>&1")
            sb.appendLine("          yes | \"\$SDKMANAGER_BIN\" \"\$NDK_PKG\" \"\$CMAKE_PKG\"")
            sb.appendLine("          set -o pipefail")
            sb.appendLine("          export ANDROID_HOME=\"\$SDK_ROOT\"")
            sb.appendLine("          if [ -d \"\$ANDROID_HOME/ndk/\$NDK_VER\" ]; then")
            sb.appendLine("            echo \"ndk.dir=\$ANDROID_HOME/ndk/\$NDK_VER\" >> local.properties")
            sb.appendLine("          fi")
            sb.appendLine()
        }

        val gradleVersion = detection.gradleVersion?.trim()?.takeIf { safeVersionRegex.matches(it) } ?: compatGradleVer
        val useWrapper = detection.hasGradleWrapper && detection.hasGradleWrapperJar
        sb.appendLine("      - name: Set up Gradle $gradleVersion")
        sb.appendLine("        uses: gradle/actions/setup-gradle@v4")
        sb.appendLine("        with:")
        if (!useWrapper) {
            sb.appendLine("          gradle-version: '$gradleVersion'")
        }
        sb.appendLine("          cache-read-only: false")
        sb.appendLine()

        val taskPrefix = if (config.outputFormat == OutputFormat.AAB) "bundle" else "assemble"
        val modeCap = if (config.buildMode == BuildMode.RELEASE) "Release" else "Debug"
        val gradleTask = ":$appModule:$taskPrefix$flavorCap$modeCap"
        val extraArgsList = sanitizeCustomBuildArgs(config.customBuildArgs).toMutableList()
        config.selectedAbi.abiFilter?.let { filter ->
            extraArgsList.add("-Pandroid.injected.build.abi=$filter")
        }
        val extraArgs = extraArgsList.joinToString(" ")

        sb.appendLine("      - name: Ensure Gradle Wrapper & Build ($gradleTask)")
        sb.appendLine("        working-directory: \${{ steps.prepare.outputs.project_dir }}")
        sb.appendLine("        shell: bash")
        sb.appendLine("        env:")
        sb.appendLine("          GRADLE_TASK: \"$gradleTask\"")
        sb.appendLine("          ANDROID_APP_MODULE: \"$appModule\"")
        sb.appendLine("          COMPAT_GRADLE_VER: \"$gradleVersion\"")
        sb.appendLine("          CUSTOM_GRADLE_ARGS: \"$extraArgs\"")
        if (config.buildMode == BuildMode.RELEASE && hasSigningSecrets) {
            sb.appendLine("          KEYSTORE_B64: \${{ secrets.KEYSTORE_BASE64 }}")
            sb.appendLine("          KEYSTORE_PASS: \${{ secrets.KEYSTORE_PASSWORD }}")
            sb.appendLine("          KEY_ALIAS_NAME: \${{ secrets.KEY_ALIAS }}")
            sb.appendLine("          KEY_PASS: \${{ secrets.KEY_PASSWORD }}")
        }
        sb.appendLine("        run: |")
        sb.appendLine("          set -euo pipefail")
        sb.appendLine("          EXTRA_ARR=()")
        sb.appendLine("          if [ -n \"\${CUSTOM_GRADLE_ARGS:-}\" ]; then")
        sb.appendLine("            read -r -a EXTRA_ARR <<< \"\$CUSTOM_GRADLE_ARGS\"")
        sb.appendLine("          fi")
        sb.appendLine("          SIGN_ARR=()")
        if (config.buildMode == BuildMode.RELEASE && hasSigningSecrets) {
            sb.appendLine("          if [ -n \"\${KEYSTORE_B64:-}\" ]; then")
            sb.appendLine("            echo \"\$KEYSTORE_B64\" | base64 -d > /tmp/release_upload.keystore")
            sb.appendLine("            SIGN_ARR=(")
            sb.appendLine("              \"-Pandroid.injected.signing.store.file=/tmp/release_upload.keystore\"")
            sb.appendLine("              \"-Pandroid.injected.signing.store.password=\$KEYSTORE_PASS\"")
            sb.appendLine("              \"-Pandroid.injected.signing.key.alias=\$KEY_ALIAS_NAME\"")
            sb.appendLine("              \"-Pandroid.injected.signing.key.password=\$KEY_PASS\"")
            sb.appendLine("            )")
            sb.appendLine("          fi")
        }
        appendGradleWrapperRecoveryBlock(sb)
        sb.appendLine("          TASK_TO_RUN=\"\$GRADLE_TASK\"")
        sb.appendLine("          if [ ! -d \"\$ANDROID_APP_MODULE\" ] && ! grep -Eq \"include.*:\$ANDROID_APP_MODULE\" settings.gradle settings.gradle.kts 2>/dev/null; then")
        sb.appendLine("            if [ -f build.gradle ] || [ -f build.gradle.kts ]; then")
        sb.appendLine("              TASK_TO_RUN=\"\${GRADLE_TASK#:\$ANDROID_APP_MODULE:}\"")
        sb.appendLine("            fi")
        sb.appendLine("          fi")
        sb.appendLine("          ./gradlew --version")
        sb.appendLine("          ./gradlew \"\$TASK_TO_RUN\" --no-daemon --stacktrace \"\${EXTRA_ARR[@]}\" \"\${SIGN_ARR[@]}\"")
        sb.appendLine()
    }

    private fun appendFlutterSteps(
        sb: StringBuilder,
        detection: ProjectDetectionResult,
        config: BuildConfiguration,
        javaVer: String,
        compatGradleVer: String,
        safeFlavor: String?,
        hasSigningSecrets: Boolean,
    ) {
        appendSetupJavaStep(sb, javaVer)
        appendSetupAndroidSdkStep(sb)
        sb.appendLine("      - name: Set up Flutter")
        sb.appendLine("        uses: subosito/flutter-action@v2")
        sb.appendLine("        with:")
        val pinned = detection.flutterConstraint?.trim()?.takeIf { Regex("""^\d+\.\d+\.\d+$""").matches(it) }
        if (pinned != null) {
            sb.appendLine("          flutter-version: '$pinned'")
        } else {
            sb.appendLine("          channel: 'stable'")
        }
        sb.appendLine("          cache: true")
        sb.appendLine()

        val cmd = if (config.outputFormat == OutputFormat.AAB) "appbundle" else "apk"
        val modeFlag = if (config.buildMode == BuildMode.RELEASE) "--release" else "--debug"
        val customArgs = sanitizeCustomBuildArgs(config.customBuildArgs).joinToString(" ")
        val targetPlatform = if (config.outputFormat == OutputFormat.APK && config.selectedAbi != CpuAbiOption.UNIVERSAL) {
            "android-${abiToFlutterTarget(config.selectedAbi)}"
        } else {
            ""
        }

        sb.appendLine("      - name: Flutter Diagnostics & Dependencies")
        sb.appendLine("        working-directory: \${{ steps.prepare.outputs.project_dir }}")
        sb.appendLine("        shell: bash")
        sb.appendLine("        env:")
        sb.appendLine("          COMPAT_GRADLE_VER: \"$compatGradleVer\"")
        sb.appendLine("        run: |")
        sb.appendLine("          set -euo pipefail")
        sb.appendLine("          flutter doctor -v")
        sb.appendLine("          if [ ! -d android ] || [ ! -f android/gradlew ]; then")
        sb.appendLine("            echo \"Android platform or android/gradlew missing; generating with flutter create...\"")
        sb.appendLine("            flutter create --platforms=android .")
        sb.appendLine("          fi")
        sb.appendLine("          if [ -d android ]; then")
        sb.appendLine("            if [ ! -f \"android/gradle/wrapper/gradle-wrapper.jar\" ] || ! unzip -t -q \"android/gradle/wrapper/gradle-wrapper.jar\" >/dev/null 2>&1 || [ ! -f \"android/gradlew\" ]; then")
        sb.appendLine("              echo \"gradle-wrapper.jar not found, generating automatically...\"")
        sb.appendLine("              echo \"Cloud APK Builder auto-repaired Gradle Wrapper\"")
        sb.appendLine("              (cd android && gradle wrapper --gradle-version \"\$COMPAT_GRADLE_VER\" --distribution-type bin && chmod +x gradlew)")
        sb.appendLine("            else")
        sb.appendLine("              chmod +x android/gradlew")
        sb.appendLine("            fi")
        sb.appendLine("          fi")
        sb.appendLine("          flutter pub get")
        sb.appendLine()

        sb.appendLine("      - name: Build Flutter ($cmd $modeFlag)")
        sb.appendLine("        working-directory: \${{ steps.prepare.outputs.project_dir }}")
        sb.appendLine("        shell: bash")
        sb.appendLine("        env:")
        sb.appendLine("          FLUTTER_FLAVOR: \"${safeFlavor.orEmpty()}\"")
        sb.appendLine("          FLUTTER_TARGET_PLATFORM: \"$targetPlatform\"")
        sb.appendLine("          CUSTOM_BUILD_ARGS: \"$customArgs\"")
        if (config.buildMode == BuildMode.RELEASE && hasSigningSecrets) {
            sb.appendLine("          KEYSTORE_B64: \${{ secrets.KEYSTORE_BASE64 }}")
            sb.appendLine("          KEYSTORE_PASS: \${{ secrets.KEYSTORE_PASSWORD }}")
            sb.appendLine("          KEY_ALIAS_NAME: \${{ secrets.KEY_ALIAS }}")
            sb.appendLine("          KEY_PASS: \${{ secrets.KEY_PASSWORD }}")
        }
        sb.appendLine("        run: |")
        sb.appendLine("          set -euo pipefail")
        if (config.buildMode == BuildMode.RELEASE && hasSigningSecrets) {
            sb.appendLine("          if [ -n \"\${KEYSTORE_B64:-}\" ] && [ -d android ]; then")
            sb.appendLine("            echo \"\$KEYSTORE_B64\" | base64 -d > /tmp/release_upload.keystore")
            sb.appendLine("            {")
            sb.appendLine("              echo \"storePassword=\$KEYSTORE_PASS\"")
            sb.appendLine("              echo \"keyPassword=\$KEY_PASS\"")
            sb.appendLine("              echo \"keyAlias=\$KEY_ALIAS_NAME\"")
            sb.appendLine("              echo \"storeFile=/tmp/release_upload.keystore\"")
            sb.appendLine("            } > android/key.properties")
            sb.appendLine("          fi")
        }
        sb.appendLine("          BUILD_FLAGS=($cmd $modeFlag)")
        sb.appendLine("          if [ -n \"\${FLUTTER_FLAVOR:-}\" ]; then")
        sb.appendLine("            BUILD_FLAGS+=(--flavor \"\$FLUTTER_FLAVOR\")")
        sb.appendLine("          fi")
        sb.appendLine("          if [ -n \"\${FLUTTER_TARGET_PLATFORM:-}\" ]; then")
        sb.appendLine("            BUILD_FLAGS+=(--target-platform \"\$FLUTTER_TARGET_PLATFORM\")")
        sb.appendLine("          fi")
        sb.appendLine("          if [ -n \"\${CUSTOM_BUILD_ARGS:-}\" ]; then")
        sb.appendLine("            read -r -a EXTRA_ARR <<< \"\$CUSTOM_BUILD_ARGS\"")
        sb.appendLine("            BUILD_FLAGS+=(\"\${EXTRA_ARR[@]}\")")
        sb.appendLine("          fi")
        sb.appendLine("          flutter build \"\${BUILD_FLAGS[@]}\"")
        sb.appendLine()
    }

    private fun appendReactNativeSteps(
        sb: StringBuilder,
        detection: ProjectDetectionResult,
        config: BuildConfiguration,
        javaVer: String,
        compatGradleVer: String,
        appModule: String,
        hasSigningSecrets: Boolean,
    ) {
        val nodeVer = detection.nodeVersion?.takeIf { Regex("""^\d+(?:\.\d+){0,2}$""").matches(it) } ?: "20"
        sb.appendLine("      - name: Set up Node.js $nodeVer")
        sb.appendLine("        uses: actions/setup-node@v4")
        sb.appendLine("        with:")
        sb.appendLine("          node-version: '$nodeVer'")
        sb.appendLine()

        appendSetupJavaStep(sb, javaVer)
        appendSetupAndroidSdkStep(sb)

        val pkgManager = (detection.jsPackageManager ?: "npm").trim().lowercase(Locale.ROOT)
        sb.appendLine("      - name: Install JavaScript Dependencies ($pkgManager)")
        sb.appendLine("        working-directory: \${{ steps.prepare.outputs.project_dir }}")
        sb.appendLine("        shell: bash")
        sb.appendLine("        run: |")
        sb.appendLine("          set -euo pipefail")
        when (pkgManager) {
            "pnpm" -> {
                sb.appendLine("          corepack enable")
                sb.appendLine("          pnpm install")
            }
            "yarn" -> {
                sb.appendLine("          corepack enable")
                sb.appendLine("          yarn install")
            }
            else -> {
                sb.appendLine("          if [ -f package-lock.json ]; then")
                sb.appendLine("            npm ci")
                sb.appendLine("          else")
                sb.appendLine("            npm install --legacy-peer-deps")
                sb.appendLine("          fi")
            }
        }
        if (detection.hasExpoConfig) {
            sb.appendLine("          if [ ! -d android ]; then")
            sb.appendLine("            npx --yes expo prebuild --platform android --no-install")
            sb.appendLine("          fi")
        }
        if (config.attachFirebaseAuto) {
            sb.appendLine("          if [ -f \"\${GITHUB_WORKSPACE}/firebase-config.json\" ] && [ -d android ]; then")
            sb.appendLine("            mkdir -p android/app")
            sb.appendLine("            cp \"\${GITHUB_WORKSPACE}/firebase-config.json\" android/app/google-services.json")
            sb.appendLine("          fi")
        }
        sb.appendLine()

        val gradleVersion = detection.gradleVersion?.trim()?.takeIf { safeVersionRegex.matches(it) } ?: compatGradleVer
        val useWrapper = detection.hasGradleWrapper && detection.hasGradleWrapperJar
        sb.appendLine("      - name: Set up Gradle $gradleVersion")
        sb.appendLine("        uses: gradle/actions/setup-gradle@v4")
        sb.appendLine("        with:")
        if (!useWrapper) {
            sb.appendLine("          gradle-version: '$gradleVersion'")
        }
        sb.appendLine("          cache-read-only: false")
        sb.appendLine()

        val taskPrefix = if (config.outputFormat == OutputFormat.AAB) "bundle" else "assemble"
        val modeCap = if (config.buildMode == BuildMode.RELEASE) "Release" else "Debug"
        val gradleTask = ":$appModule:$taskPrefix$modeCap"
        val extraArgsList = sanitizeCustomBuildArgs(config.customBuildArgs).toMutableList()
        config.selectedAbi.abiFilter?.let { filter ->
            extraArgsList.add("-Pandroid.injected.build.abi=$filter")
        }
        val extraArgs = extraArgsList.joinToString(" ")

        sb.appendLine("      - name: Build React Native Android ($gradleTask)")
        sb.appendLine("        working-directory: \${{ steps.prepare.outputs.project_dir }}/android")
        sb.appendLine("        shell: bash")
        sb.appendLine("        env:")
        sb.appendLine("          GRADLE_TASK: \"$gradleTask\"")
        sb.appendLine("          COMPAT_GRADLE_VER: \"$gradleVersion\"")
        sb.appendLine("          CUSTOM_GRADLE_ARGS: \"$extraArgs\"")
        if (config.buildMode == BuildMode.RELEASE && hasSigningSecrets) {
            sb.appendLine("          KEYSTORE_B64: \${{ secrets.KEYSTORE_BASE64 }}")
            sb.appendLine("          KEYSTORE_PASS: \${{ secrets.KEYSTORE_PASSWORD }}")
            sb.appendLine("          KEY_ALIAS_NAME: \${{ secrets.KEY_ALIAS }}")
            sb.appendLine("          KEY_PASS: \${{ secrets.KEY_PASSWORD }}")
        }
        sb.appendLine("        run: |")
        sb.appendLine("          set -euo pipefail")
        sb.appendLine("          EXTRA_ARR=()")
        sb.appendLine("          if [ -n \"\${CUSTOM_GRADLE_ARGS:-}\" ]; then")
        sb.appendLine("            read -r -a EXTRA_ARR <<< \"\$CUSTOM_GRADLE_ARGS\"")
        sb.appendLine("          fi")
        sb.appendLine("          SIGN_ARR=()")
        if (config.buildMode == BuildMode.RELEASE && hasSigningSecrets) {
            sb.appendLine("          if [ -n \"\${KEYSTORE_B64:-}\" ]; then")
            sb.appendLine("            echo \"\$KEYSTORE_B64\" | base64 -d > /tmp/release_upload.keystore")
            sb.appendLine("            SIGN_ARR=(")
            sb.appendLine("              \"-Pandroid.injected.signing.store.file=/tmp/release_upload.keystore\"")
            sb.appendLine("              \"-Pandroid.injected.signing.store.password=\$KEYSTORE_PASS\"")
            sb.appendLine("              \"-Pandroid.injected.signing.key.alias=\$KEY_ALIAS_NAME\"")
            sb.appendLine("              \"-Pandroid.injected.signing.key.password=\$KEY_PASS\"")
            sb.appendLine("            )")
            sb.appendLine("          fi")
        }
        appendGradleWrapperRecoveryBlock(sb)
        sb.appendLine("          ./gradlew --version")
        sb.appendLine("          ./gradlew \"\$GRADLE_TASK\" --no-daemon --stacktrace \"\${EXTRA_ARR[@]}\" \"\${SIGN_ARR[@]}\"")
        sb.appendLine()
    }

    private fun appendLocateAndVerifyStep(
        sb: StringBuilder,
        format: OutputFormat,
        expectSigned: Boolean,
        artifactName: String,
    ) {
        val ext = format.extension
        sb.appendLine("      - name: Locate & Verify Output ($ext)")
        sb.appendLine("        id: find_output")
        sb.appendLine("        shell: bash")
        sb.appendLine("        env:")
        sb.appendLine("          PROJECT_DIR: \${{ steps.prepare.outputs.project_dir }}")
        sb.appendLine("          OUTPUT_EXT: \"$ext\"")
        sb.appendLine("          EXPECT_SIGNED: \"${if (expectSigned) "true" else "false"}\"")
        sb.appendLine("        run: |")
        sb.appendLine("          set -euo pipefail")
        sb.appendLine("          SEARCH_ROOT=\"\${PROJECT_DIR:-src_project}\"")
        sb.appendLine("          mapfile -t CANDIDATES < <(find \"\$SEARCH_ROOT\" -type f -iname \"*.\$OUTPUT_EXT\" ! -iname \"*unaligned*\" ! -path \"*/intermediates/*\" | sort)")
        sb.appendLine("          if [ \${#CANDIDATES[@]} -eq 0 ]; then")
        sb.appendLine("            echo \"ERROR: No .\$OUTPUT_EXT build output found under \$SEARCH_ROOT!\" >&2")
        sb.appendLine("            exit 1")
        sb.appendLine("          fi")
        sb.appendLine("          OUT_PATH=\"\${CANDIDATES[0]}\"")
        sb.appendLine("          unzip -t -q \"\$OUT_PATH\"")
        if (format == OutputFormat.APK) {
            sb.appendLine("          if [ \"\$EXPECT_SIGNED\" = \"true\" ]; then")
            sb.appendLine("            APKSIGNER_BIN=\$(find \"\${ANDROID_HOME:-/usr/local/lib/android/sdk}/build-tools\" -name apksigner -type f 2>/dev/null | sort -V | tail -n 1)")
            sb.appendLine("            if [ -n \"\$APKSIGNER_BIN\" ]; then")
            sb.appendLine("              \"\$APKSIGNER_BIN\" verify --print-certs \"\$OUT_PATH\"")
            sb.appendLine("            fi")
            sb.appendLine("          fi")
        } else {
            sb.appendLine("          if [ \"\$EXPECT_SIGNED\" = \"true\" ]; then")
            sb.appendLine("            jarsigner -verify \"\$OUT_PATH\"")
            sb.appendLine("          fi")
        }
        sb.appendLine("          sha256sum \"\$OUT_PATH\"")
        sb.appendLine("          echo \"Verified output: \$OUT_PATH\"")
        sb.appendLine("          echo \"output_path=\$OUT_PATH\" >> \"\$GITHUB_OUTPUT\"")
        sb.appendLine()
        sb.appendLine("      - name: Upload Build Artifact")
        sb.appendLine("        uses: actions/upload-artifact@v4")
        sb.appendLine("        with:")
        sb.appendLine("          name: $artifactName")
        sb.appendLine("          path: |")
        sb.appendLine("            **/build/outputs/**/*.apk")
        sb.appendLine("            **/build/outputs/**/*.aab")
        sb.appendLine("            **/build/app/outputs/**/*.apk")
        sb.appendLine("            **/build/app/outputs/**/*.aab")
        sb.appendLine("          retention-days: 14")
        sb.appendLine("          if-no-files-found: error")
        sb.appendLine()
    }

    private fun appendCleanupStep(sb: StringBuilder) {
        sb.appendLine("      - name: Clean Temporary Signing & Build Secrets")
        sb.appendLine("        if: always()")
        sb.appendLine("        shell: bash")
        sb.appendLine("        run: |")
        sb.appendLine("          rm -f /tmp/release_upload.keystore src_project/android/key.properties firebase-config.json")
    }

    private fun selectCompatibleJava(detectedJava: String?): String {
        return when (detectedJava?.trim()) {
            "11" -> "11"
            "17" -> "17"
            "21" -> "21"
            else -> "17"
        }
    }

    private fun abiToFlutterTarget(abi: CpuAbiOption): String = when (abi) {
        CpuAbiOption.ARM64_V8A -> "arm64"
        CpuAbiOption.ARMEABI_V7A -> "arm"
        CpuAbiOption.X86_64 -> "x64"
        CpuAbiOption.UNIVERSAL -> "arm64"
    }

    private fun sanitizeRelativeSubdir(raw: String): String {
        val cleaned = raw.replace('\\', '/').trim().trim('/')
        if (cleaned.isEmpty()) return ""
        require(!cleaned.contains("..") && safeNameRegex.matches(cleaned)) {
            "Noto'g'ri loyiha ichki papka yo'li: '$raw'"
        }
        return cleaned
    }

    private fun sanitizeBranchName(raw: String): String {
        val cleaned = raw.trim().ifEmpty { "main" }
        require(!cleaned.contains("..") && safeNameRegex.matches(cleaned)) {
            "Noto'g'ri branch nomi: '$raw'"
        }
        return cleaned
    }

    private fun sanitizeModuleName(raw: String): String {
        val cleaned = raw.trim().trim(':').ifEmpty { "app" }
        require(safeModuleRegex.matches(cleaned)) {
            "Noto'g'ri modul nomi: '$raw'"
        }
        return cleaned
    }

    private fun sanitizeFlavor(raw: String?): String? {
        val cleaned = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        require(safeFlavorRegex.matches(cleaned)) {
            "Noto'g'ri flavor nomi: '$raw'"
        }
        return cleaned
    }
}
