# Vox Keyboard

Android keyboard based on [HeliBoard](https://github.com/HeliBorg/HeliBoard). Kotlin/Java in `app/src/main/java`, native C++ in `app/src/main/jni`.

## Privacy rules

- **The app must never have the `android.permission.INTERNET` permission.** Not in our manifest, and not through a dependency.
  Any `./gradlew assemble…` fails if the merged manifest contains it (`CheckNoInternetPermission` in `app/build.gradle.kts`), and the
  build workflow checks the finished APK again. Never remove, weaken or bypass these checks. If a dependency brings the permission in, drop the dependency.
- **This repository is public. Never commit a signing key or password**, not even for testing, and never print them in a workflow.
  Build logs and artifacts are public too. The test key exists only in the GitHub Actions secrets and in the owner's backup.
  The key `app/vox-test.keystore` in the early history is burned: never sign anything with it.

## Building without a computer (GitHub Actions)

`.github/workflows/build-debug-apk.yml` builds an arm64-v8a debug APK on each pull request and on manual runs
(Actions → Build debug APK → Run workflow → choose the branch).
Open the finished run and download the `VoxKeyboard_….apk` artifact. It is not zipped, so it can be installed directly.

`.github/workflows/build-test-auto.yml` runs the unit tests on pull requests that change `app/src/main/java`, and on manual runs.

### Signing key

Builds are signed with a test key from two repository secrets (Settings → Secrets and variables → Actions):

- `VOX_KEYSTORE_PASSWORD`: the password of the keystore, at least 6 characters
- `VOX_KEYSTORE_BASE64`: the keystore file, encoded as base64. The key alias must be `vox`

Without them, which includes pull requests from forks, the workflow still builds and checks the app, but then fails without uploading an APK.
To create a key (needs Java, asks for the new password):

```sh
keytool -genkeypair -keystore vox.keystore -storetype PKCS12 -alias vox -keyalg RSA -keysize 2048 -validity 36500 -dname "CN=Vox Keyboard Test Key"
base64 -w0 vox.keystore
```

GitHub never shows a secret again, so the owner must keep a private backup of the keystore and password.

## Building locally

Needs JDK 17 (21 for the unit tests) and the Android SDK. The SDK platform and NDK versions are set in `app/build.gradle.kts`.

```sh
./gradlew assembleDebug -PabiFilters=arm64-v8a   # same as CI, APK is in app/build/outputs/apk/debug
./gradlew assembleDebug                          # all ABIs
./gradlew testRunTestsUnitTest                   # unit tests, same as CI
```

Local debug builds use the machine's own debug key, unless `VOX_KEYSTORE_FILE` and `VOX_KEYSTORE_PASSWORD` are set in the environment.
Changing the key, or lowering `versionCode`, means the app has to be uninstalled first, which deletes its settings and learned words.
Release builds are not signed.

## Naming

- The application ID is `com.vox.keyboard`, for debug builds too, and the visible name is "Vox Keyboard".
- **Don't rename the `helium314.keyboard` packages or the `namespace`.** The native code registers its JNI methods by those class names.
- Content provider authorities (`clip_provider.xml`, `gesture_data.xml`) must start with `com.vox.keyboard`.
  Android refuses to install two apps with the same authority, so HeliBoard's values would break installing beside it.
