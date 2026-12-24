plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/** The first heading of CHANGELOG.md. Each APK gets its own version, so that phones see it as newer. */
val version = Regex("^## (\\d+)\\.(\\d+)\\.(\\d+)$", RegexOption.MULTILINE).find(providers.fileContents(rootProject.layout.projectDirectory.file("CHANGELOG.md")).asText.get())!!.destructured.toList().map(String::toInt)

val cargoHost = tasks.register<Exec>("cargoHost") {
    workingDir = rootProject.file("rust")
    commandLine("cargo", "build", "-q", "--profile", "host", "--lib")
}

android {
    namespace = "app.nazowser"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "app.nazowser"
        minSdk = 30
        targetSdk = 37
        versionCode = version[0] * 10_000 + version[1] * 100 + version[2]
        versionName = version.joinToString(".")
    }

    // Phones take an update only when it has the same key as what they have.
    val key = providers.environmentVariable("NAZO_KEYSTORE").orNull
    if (key == null && providers.environmentVariable("CI").isPresent) logger.warn("NAZO_KEYSTORE is not set: phones will refuse this APK as an update.")
    if (key != null) signingConfigs.create("release") {
        storeFile = file(key)
        storePassword = "android"
        keyAlias = "androiddebugkey"
        keyPassword = "android"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (key != null) "release" else "debug")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Compressed code makes the APK smaller; Android unpacks it on install.
    packaging {
        jniLibs.useLegacyPackaging = true
        dex.useLegacyPackaging = true
        resources.excludes += listOf("META-INF/*.version", "META-INF/androidx/**", "META-INF/**/LICENSE*", "kotlin/**", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
    }
    androidResources { localeFilters += listOf("ms", "en") }
    dependenciesInfo { includeInApk = false }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The unit tests run the real app, Rust core included, on this machine.
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.dependsOn(cargoHost)
            it.systemProperty("java.library.path", rootProject.file("rust/target/host").path)
            it.systemProperty("nazo.shots", layout.buildDirectory.dir("shots").get().asFile.path)
            it.maxHeapSize = "3g"
            // A process can load the Rust core for one test class only.
            it.setForkEvery(1)
            it.maxParallelForks = 2
        }
    }
}

/** Builds the Rust core for each ABI. Limit it with -Pnazo.abis=arm64-v8a while developing. */
abstract class CargoNdk @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val crate: DirectoryProperty
    @get:Input abstract val abis: ListProperty<String>
    @get:Input abstract val ndk: Property<String>
    @get:Input abstract val minSdk: Property<Int>
    @get:Internal abstract val sdk: DirectoryProperty
    @get:Input abstract val profile: Property<String>
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun run() {
        out.get().asFile.deleteRecursively()
        exec.exec {
            workingDir = crate.get().asFile
            environment("ANDROID_NDK_HOME", sdk.get().dir("ndk/${ndk.get()}").asFile.path)
            commandLine(
                listOf("cargo", "ndk") + abis.get().flatMap { listOf("-t", it) } +
                    listOf("-P", minSdk.get().toString(), "-o", out.get().asFile.path, "build", "--profile", profile.get())
            )
        }
    }
}

androidComponents.onVariants { variant ->
    val name = variant.name.replaceFirstChar(Char::uppercase)
    val cargo = tasks.register<CargoNdk>("cargoNdk$name") {
        val rust = rootProject.layout.projectDirectory.dir("rust")
        crate = rust
        sources.from(rust.dir("src"), rust.file("Cargo.toml"), rust.file("Cargo.lock"))
        abis = providers.gradleProperty("nazo.abis").orElse("arm64-v8a,armeabi-v7a,x86_64").map { it.split(',') }
        ndk = android.ndkVersion
        minSdk = 30
        // `host` is optimised too, but skips the slow link-time step.
        profile = if (variant.debuggable) "host" else "release"
        sdk = androidComponents.sdkComponents.sdkDirectory
    }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(cargo, CargoNdk::out)
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.compose)
    implementation(libs.webkit)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test)
}
