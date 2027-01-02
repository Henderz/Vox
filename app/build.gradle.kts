import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationVariant

plugins {
    id("com.android.application")
    kotlin("plugin.serialization") version "2.4.0"
    kotlin("plugin.compose") version "2.4.0"
}

android {
    compileSdk = 37

    defaultConfig {
        applicationId = "com.vox.keyboard" // the code namespace below stays helium314.keyboard, native code depends on it
        minSdk = 21
        targetSdk = 37
        versionCode = 4301
        versionName = "4.3-beta2"
        ndk {
            abiFilters.clear()
            // all ABIs by default, use e.g. -PabiFilters=arm64-v8a to build only some of them
            abiFilters.addAll(providers.gradleProperty("abiFilters").orNull?.split(",")
                ?: listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64"))
        }
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }

    signingConfigs {
        // CI provides the test key from GitHub secrets, so that its debug builds install over each other
        // without it, the default debug key of the machine is used. Never commit a key, the repository is public
        getByName("debug") {
            val keystore = providers.environmentVariable("KEYSTORE_FILE").orNull
            if (!keystore.isNullOrEmpty()) {
                storeFile = file(keystore)
                storePassword = providers.environmentVariable("KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
        }
        create("nouserlib") { // same as release, but does not allow the user to provide a library
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
        }
        debug {
            // "normal" debug has minify for smaller APK to fit the GitHub 25 MB limit when zipped
            // and for better performance in case users want to install a debug APK
            isMinifyEnabled = true
            isJniDebuggable = false
        }
        create("runTests") { // build variant for running tests on CI that skips tests known to fail
            isMinifyEnabled = false
            isJniDebuggable = false
        }
        create("debugNoMinify") { // for faster builds in IDE
            isDebuggable = true
            isMinifyEnabled = false
            isJniDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            //isDefault = true // would be nice as default, but breaks unit test handling in Android Studio
        }

        androidComponents.onVariants { variant: ApplicationVariant ->
            if (variant.buildType == "debug") {
                // got a little too big for GitHub after some dependency upgrades, so we remove the largest dictionary
                variant.androidResources.ignoreAssetsPatterns = listOf("main_ro.dict")
                variant.proguardFiles = emptyList()
                //noinspection ProguardAndroidTxtUsage we intentionally use the "normal" file here
                variant.proguardFiles.add(project.layout.buildDirectory.file(project.buildFile.parent + "/dontoptimize.pro"))
                variant.proguardFiles.add(project.layout.buildDirectory.file(project.buildFile.parent + "/proguard-rules.pro"))
            }
            variant.outputs.forEach { output ->
                if (output is com.android.build.api.variant.impl.VariantOutputImpl) {
                    output.outputFileName = "VoxKeyboard_${defaultConfig.versionName}-${variant.buildType}.apk"
                }
            }
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        compose = true
    }

    externalNativeBuild {
        ndkBuild {
            path = File("src/main/jni/Android.mk")
        }
    }
    ndkVersion = "28.0.13004108"

    packaging {
        jniLibs {
            // shrinks APK by 3 MB, zipped size unchanged
            useLegacyPackaging = true
            // dictation only needs the JNI library and ONNX Runtime of sherpa-onnx, and only supports arm64
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
            excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap {
                listOf("lib/$it/libsherpa-onnx-jni.so", "lib/$it/libonnxruntime.so")
            }
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { // show failure messages in the CI log
                it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // see https://github.com/HeliBorg/HeliBoard/issues/477
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    namespace = "helium314.keyboard.latin"
    lint {
        abortOnError = true
    }
}

// Privacy rule: the app must never be able to access the network, see CLAUDE.md
abstract class CheckNoInternetPermission : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun check() {
        if ("android.permission.INTERNET" in mergedManifest.get().asFile.readText())
            throw GradleException("The merged manifest contains android.permission.INTERNET, which is not allowed in this app. "
                + "If a dependency adds it, app/build/outputs/logs/manifest-merger-*-report.txt shows which one.")
    }
}

// Privacy rule: every permission in the merged manifest must be listed and explained here, see CLAUDE.md
val allowedPermissions = setOf(
    "android.permission.READ_USER_DICTIONARY", // suggest words from Android's personal dictionary
    "android.permission.WRITE_USER_DICTIONARY", // add words to it
    "android.permission.READ_CONTACTS", // suggest contact names, off by default
    "android.permission.VIBRATE", // key and dictation vibrations
    "android.permission.RECEIVE_BOOT_COMPLETED", // restore the launcher icon choice, only has an effect before Android 10
    "android.permission.RECORD_AUDIO", // offline dictation
    // added by androidx.core under our own name: protects internal broadcasts from other apps, gives no access to anything
    "com.vox.keyboard.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
)

abstract class CheckPermissionAllowlist : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:Input
    abstract val allowed: SetProperty<String>

    @TaskAction
    fun check() {
        val document = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(mergedManifest.get().asFile)
        val requested = listOf("uses-permission", "uses-permission-sdk-23", "uses-permission-sdk-m").flatMap { tag ->
            val nodes = document.getElementsByTagName(tag)
            (0 until nodes.length).map { nodes.item(it).attributes.getNamedItem("android:name").nodeValue }
        }
        val unexpected = requested.toSet() - allowed.get()
        if (unexpected.isNotEmpty())
            throw GradleException("The merged manifest requests permissions that are not in allowedPermissions: $unexpected. "
                + "If a dependency adds them, app/build/outputs/logs/manifest-merger-*-report.txt shows which one.")
    }
}

androidComponents.onVariants { variant ->
    val variantName = variant.name.replaceFirstChar { it.uppercase() }
    val checkTask = tasks.register<CheckNoInternetPermission>("check${variantName}NoInternetPermission") {
        mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
    }
    val allowlistTask = tasks.register<CheckPermissionAllowlist>("check${variantName}PermissionAllowlist") {
        mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
        allowed.set(allowedPermissions)
    }
    tasks.matching { it.name == "assemble$variantName" }.configureEach { dependsOn(checkTask, allowlistTask) }
}

dependencies {
    // androidx
    implementation("androidx.core:core-ktx:1.17.0") // 1.18.0 requires minSdk 23
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.autofill:autofill:1.3.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")

    // kotlin
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    // compose
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2025.11.01")) // newer requires minSdk 23
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    "debugNoMinifyImplementation"("androidx.compose.ui:ui-tooling")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("sh.calvin.reorderable:reorderable:3.1.0") // for easier re-ordering
    implementation("com.github.skydoves:colorpicker-compose:1.1.3") // for user-defined colors, newer requires minSdk 23

    // offline speech recognition, downloaded from the GitHub release and pinned by checksum, see build.gradle.kts of the root project
    implementation("com.k2fsa.sherpa.onnx:sherpa-onnx:2.0.4@aar")

    // lets AI mode use the separate app Via Link, needs no permission. Also pinned by checksum
    implementation("com.via.link:client:1.0.0@aar")

    // test
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit")
    testImplementation("org.mockito:mockito-core:5.23.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.test:runner:1.7.0")
    testImplementation("androidx.test:core:1.7.0")
}
