# Vox Keyboard

Android keyboard based on [HeliBoard](https://github.com/HeliBorg/HeliBoard). Kotlin/Java in `app/src/main/java`, native C++ in `app/src/main/jni`.

## Privacy rules

- **The app must never have the `android.permission.INTERNET` permission.** Not in our manifest, and not through a dependency.
  Any `./gradlew assemble…` fails if the merged manifest contains it (`CheckNoInternetPermission` in `app/build.gradle.kts`), and the
  build workflow checks the finished APK again. Never remove, weaken or bypass these checks. If a dependency brings the permission in, drop the dependency.
- **Every permission must be in `allowedPermissions` in `app/build.gradle.kts`**, with the reason, and in the same list in the build workflow.
  Any other permission in the merged manifest fails the build. Don't add one without asking the owner.
- **Audio and dictated text only exist in memory.** Never save or log them, not even in debug builds.
- **Android must not back up app data.** Keep `allowBackup="false"` and both rule files in `res/xml`.
- **This repository is public. Never commit a signing key or password**, not even for testing, and never print them in a workflow.
  Build logs and artifacts are public too. The test key exists only in the GitHub Actions secrets and in the owner's backup.
  The key `app/vox-test.keystore` in the early history is burned: never sign anything with it.

## Building without a computer (GitHub Actions)

`.github/workflows/build-debug-apk.yml` builds an arm64-v8a debug APK on each pull request and on manual runs
(Actions → Build debug APK → Run workflow → choose the branch).
Open the finished run and download the `VoxKeyboard_….apk` artifact. It is not zipped, so it can be installed directly.

`.github/workflows/build-test-auto.yml` runs the unit tests on pull requests that change `app/src/main/java`, and on manual runs.

### Signing key

Builds are signed with a test key from these repository secrets (Settings → Secrets and variables → Actions):

- `KEYSTORE_BASE64`: the PKCS12 keystore file, encoded as base64
- `KEYSTORE_PASSWORD`: the password of the keystore
- `KEY_ALIAS`: the name of the key in the keystore
- `KEY_PASSWORD`: the password of the key. For PKCS12 it is normally the same as `KEYSTORE_PASSWORD`

If one is missing, which includes pull requests from forks, the workflow fails without building an APK. There is no fallback key.
It also fails if the APK is signed with any other key than the one in the secrets, or with the burned key.

GitHub never shows a secret again, so the owner must keep a private backup of the keystore, alias and passwords.

## Building locally

Needs JDK 17 (21 for the unit tests) and the Android SDK. The SDK platform and NDK versions are set in `app/build.gradle.kts`.

```sh
./gradlew assembleDebug -PabiFilters=arm64-v8a   # same as CI, APK is in app/build/outputs/apk/debug
./gradlew assembleDebug                          # all ABIs
./gradlew testRunTestsUnitTest                   # unit tests, same as CI
```

Local debug builds use the machine's own debug key, unless `KEYSTORE_FILE` (a path), `KEYSTORE_PASSWORD`, `KEY_ALIAS`
and `KEY_PASSWORD` are set in the environment.
Changing the key, or lowering `versionCode`, means the app has to be uninstalled first, which deletes its settings and learned words.
Release builds are not signed.

## Dictation

Code is in `helium314.keyboard.latin.dictation`. It uses the official sherpa-onnx library, which Gradle downloads from the GitHub release.
Its checksum is pinned in `gradle/verification-metadata.xml`. Only arm64-v8a is supported.

`DictationController` connects the keyboard, the pad (`DictationPadView`) and `DictationEngine`, which has a thread for recording and
one for everything that uses the model. The pad lies over the keyboard, which stays as it is, so its height never changes.
Dictated text only goes into the app when the user taps Insert. `SessionGuard` erases everything when the phone is locked, and
anything else that holds private text must register there too.

The speech and cleanup models are never committed or bundled. Users import them in Settings → Voice input.
The supported files with size and SHA-256 are in `SpeechModelStore.kt`. The small Silero VAD model is in the assets.

Text rules for finished phrases are in the `text` package, one file for each, and `TextRules` applies them in order.

The optional cleanup model (Hex's "Clean up what I say") is in the `cleanup` package. It runs on the speech thread between the
text rules, and if it fails or is slow the text stays as it is. If it's turned off it must never be loaded.
It's a port of Hex's Rust code in `src/dictation/cleanup/v2`, not of the older iOS port. When changing it, compare the results with Hex.
It uses the ONNX Runtime of sherpa-onnx through `dictation_cleanup.cpp`, so there must be no second copy of that library.
`ModelConverter` changes the model when importing it: less rounding, and weights that Android can remove from memory.

AI mode is in the `ai` package. It rewrites the draft with a language model on the user's own computer. It fills the keyboard's own
window, so the app's text field stays connected. Vox itself never connects to anything: `LlmService` is the interface to the
separate app Via Link (`com.via.link`, other repository), and `ViaLinkLlm` uses its client library. The library checks that Via Link
is signed with the same key before sending anything. It needs no permission. Its checksum is pinned like the one of sherpa-onnx.
The user can change the prompt (`DictationSettings.aiPrompt`), and `AiPrompt` always adds the messages and the instruction after it.
Enhance is hidden if Via Link isn't installed. `FakeLlm` is only for tests, and for debug builds if it's turned on in the debug settings.

Timings and limits are in `DictationConfig` (recommended values) and `DictationOption` (what can be chosen in the settings).
Don't change a recommended value without asking the owner.

Code ported from [Hex](https://github.com/anomalyco/hex) (MIT) needs a note with the original file, and its license stays in `assets/licenses`.

## Appearance

Colors, effects and icons are independent, and every combination must work:

- Themes in `KeyboardTheme` are only colors. Never add an effect to a single theme.
- `EffectColors` draws glossy keys and stars with the colors of any theme, and `EffectPalette` keeps them readable. Both have a switch that
  follows the theme until the user changes it (`EFFECT_THEMES`). They are only for dark themes, the owner doesn't use light ones.
- Icon packs are in `KeyboardIconsSet`. They don't need every icon, and custom icons are more important. Icons must be original artwork,
  one color, and without `fillType` because of Android 5.
- Settings of something that was removed are replaced in `upgradeAppearance`, which also runs after restoring a backup.

## Naming

- The application ID is `com.vox.keyboard`, for debug builds too, and the visible name is "Vox Keyboard".
- **Don't rename the `helium314.keyboard` packages or the `namespace`.** The native code registers its JNI methods by those class names.
- Content provider authorities (`clip_provider.xml`, `gesture_data.xml`) must start with `com.vox.keyboard`.
  Android refuses to install two apps with the same authority, so HeliBoard's values would break installing beside it.
