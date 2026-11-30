# Cloud APK Builder

Cloud APK Builder — Kotlin/Jetpack Compose asosida qurilgan mobil Android build platformasi bo'lib, foydalanuvchiga loyiha `.zip` arxivini yuklab, avtomatik tekshirib, tuzatib va **GitHub Actions** bulut serverlarida haqiqiy **APK** yoki **AAB** yig'ish imkonini beradi.

---

## Asosiy imkoniyatlar

### 1. 4 ta mobil ekotizimni avtomatik aniqlash (`ProjectDetector`)
- **Native Android (Kotlin / Java)**: Kotlin, Jetpack Compose, XML layoutlar (`assembleDebug`, `assembleRelease`, `bundleDebug`, `bundleRelease`).
- **Flutter (Dart)**: `pubspec.yaml`, `.fvmrc`, `flutter build apk` / `flutter build appbundle`.
- **React Native / Expo (JS / TS)**: `package.json`, `npm`/`yarn`/`pnpm` lock fayllar, `app.json` / `app.config.*`, boshqariladigan loyihalarda avtomatik `expo prebuild --platform android --no-install`.
- **Android C++ / NDK**: `CMakeLists.txt`, `Android.mk`, `jniLibs/` va `ndkVersion` / ABI filtrlari.

*(Python, oddiy veb-sayt/HTML va Android ilova modulisiz sof C++ loyihalari xavfsiz tarzda rad etiladi.)*

### 2. Avtomatik Debug Signing va Toolchain Tuzatish (`GradleProjectRepairEngine`)
- **Broken `debugConfig` / Yo'q `debug.keystore` tuzatish**: Agar import qilingan `build.gradle` / `build.gradle.kts` ichida `signingConfigs.debugConfig` yoki mavjud bo'lmagan `debug.keystore` ga havola bo'lsa (`:app:validateSigningDebug` xatosi sababchisi), dvigatel bu buzilgan blokni avtomatik olib tashlaydi va standart AGP `debug` imzolashga o'tkazadi.
  - `:app:validateSigningDebug` hech qachon o'chirilmaydi (`enabled = false` qilinmaydi).
  - Mavjud `release` imzolash sozlamalari va haqiqiy mavjud `debug.keystore` fayllari saqlab qolinadi.
- **Mos Gradle & JDK tanlash**: AGP/Kotlin versiyasiga qarab mos Gradle (masalan, AGP 9.x uchun Gradle `9.3.1` va JDK `21`) va JDK tanlanadi.
- **Avtomatik Gradle Wrapper (`gradlew`)**: Loyihada `gradlew` yoki `gradle-wrapper.jar` bo'lmasa, GitHub Actions runnerida `gradle wrapper --gradle-version ... --distribution-type bin` orqali avtomatik yaratiladi.
- **Ortiqcha `local.properties` tozalash**: Mahalliy kompyuter `sdk.dir` yo'lini ko'rsatuvchi `local.properties` avtomatik olib tashlanadi.

### 3. Qattiqlashtirilgan GitHub Actions Workflow Generatori (`WorkflowGenerator`)
- Minimal huquqlar: `permissions: contents: read`.
- Tarmoq/injeksiyadan himoya: `customBuildArgs` qat'iy sanitizatsiya qilinadi; `|| true` orqali xatolar yashirilmaydi.
- Chiqish fayllari (`APK` / `AAB`) haqiqiy `apksigner verify` va `jarsigner -verify` bilan tekshiriladi.
- Vaqtinchalik Release signing fayllari `if: always()` bosqichida tozalanadi.

### 4. Release Imzolash va Qurilmada Upload Keystore Yaratish (`UploadKeystoreGenerator`)
- Mavjud `.jks` / `.keystore` / `.p12` faylini import qilish yoki qurilmaning o'zida 2048-bit RSA **PKCS12** Upload Keystore yaratish.
- Keystore fayllar va parollar `Android Keystore AES-256-GCM` orqali mahalliy shifrlanadi va GitHub'ga **Git repozitoriyga emas**, faqat **GitHub Actions Secrets** (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) orqali uzatiladi.

### 5. Bulutli Diagnostika va Avto-Qayta Urinish (`BuildDiagnosticsEngine` + `GitHubBuildRepository`)
- `:app:validateSigningDebug`, `local.properties`, yetishmayotgan `gradlew`, Kotlin, Java, Flutter, React Native / Expo, C++ NDK va tarmoq xatoliklarini o'zbek tilida tahlil qiladi.
- `autoFixSafe = true` bo'lgan xavfsiz xatolarda loyiha avtomatik tuzatiladi va `maxRetries = 2` chegarasigacha qayta build qilinadi.

---

## Xavfsizlik siyosati
- Faqat **Public** GitHub repozitoriylari qo'llab-quvvatlanadi.
- GitHub Personal Access Token (`repo`, `workflow`, o'chirish uchun `delete_repo`) shifrlangan saqlashda turadi va 302 artifact/log redirectlarida uchinchi tomon domenlariga yuborilmaydi.
- `.env`, `local.properties` va mahalliy kalit fayllar hech qachon kod bazasiga kiritilmaydi.

---

## Testlash
- **Unit & CLI testlar** (`ExampleUnitTest`): ZIP xavfsizligi, 4 ekotizim + React Native/Expo aniqlash, `GradleProjectRepairEngine`, `WorkflowGenerator`, `BuildDiagnosticsEngine`, `GitHubSecretCrypto` (RFC 7748 X25519 + BLAKE2b), `UploadKeystoreGenerator` va haqiqiy `gradle wrapper` + `./gradlew` ijrosi.
- **Robolectric & Room testlar** (`ExampleRobolectricTest`): Room saqlash (`repairHistory`, `retryCount`, `autoRepairKind`) va `ApkStorageManager` imzo tekshiruvi.
- **GitHub API Integratsiya testlari** (`GitHubRepositoryIntegrationTest`): Auth/Scope/Retry, Public repo E2E build, 302 redirect Auth tozalash, diagnostika va `debugConfig` avto-tuzatish qayta urinishi.

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```
