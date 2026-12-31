# Vox Keyboard

Android keyboard based on [HeliBoard](https://github.com/HeliBorg/HeliBoard). Kotlin/Java in `app/src/main/java`, native C++ in `app/src/main/jni`.

## Privacy rules

- **The app must never have the `android.permission.INTERNET` permission.** Not in our manifest, and not through a dependency.
  Any `./gradlew assemble…` fails if the merged manifest contains it (`CheckNoInternetPermission` in `app/build.gradle.kts`), and the
  build workflow checks the finished APK again. Never remove, weaken or bypass these checks. If a dependency brings the permission in, drop the dependency.
- `app/vox-test.keystore` is a **test-only** key whose password is in `app/build.gradle.kts`. It may be committed only because this repository is private.
  Never use it for a published release, and never commit a real signing key.
  If the repository is ever made public, treat the test key as compromised.

## Building without a computer (GitHub Actions)

`.github/workflows/build-debug-apk.yml` builds an arm64-v8a debug APK on each pull request and on manual runs
(Actions → Build debug APK → Run workflow → choose the branch).
Open the finished run and download the `VoxKeyboard_….apk` artifact. It is not zipped, so it can be installed directly.

`.github/workflows/build-test-auto.yml` runs the unit tests on pull requests that change `app/src/main/java`, and on manual runs.

## Building locally

Needs JDK 17 (21 for the unit tests) and the Android SDK. The SDK platform and NDK versions are set in `app/build.gradle.kts`.

```sh
./gradlew assembleDebug -PabiFilters=arm64-v8a   # same as CI, APK is in app/build/outputs/apk/debug
./gradlew assembleDebug                          # all ABIs
./gradlew testRunTestsUnitTest                   # unit tests, same as CI
```

Debug builds are always signed with the test key, so they install over each other. Changing the key, or lowering `versionCode`,
means the app has to be uninstalled first, which deletes its settings and learned words. Release builds are not signed.

## Naming

- The application ID is `com.vox.keyboard`, for debug builds too, and the visible name is "Vox Keyboard".
- **Don't rename the `helium314.keyboard` packages or the `namespace`.** The native code registers its JNI methods by those class names.
- Content provider authorities (`clip_provider.xml`, `gesture_data.xml`) must start with `com.vox.keyboard`.
  Android refuses to install two apps with the same authority, so HeliBoard's values would break installing beside it.
