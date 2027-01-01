import java.security.MessageDigest
import java.util.zip.ZipFile
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// App version with one decimal place. CI passes the next number (-PappVersion=1.1);
// local builds default to 1.0.
val appVersion = (findProperty("appVersion") as String?) ?: "1.0"
require(Regex("""\d+\.\d""").matches(appVersion)) { "appVersion must look like 1.0, got $appVersion" }
val appVersionCode = appVersion.split(".").let { (major, minor) -> major.toInt() * 10 + minor.toInt() }

android {
    namespace = "com.netspeed.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "com.netspeed.app"
        minSdk = 26
        targetSdk = 37
        // One decimal place: 1.0, 1.1 … 1.9, 2.0. versionCode 1.4 -> 14 (always goes up).
        versionName = appVersion + ((findProperty("appVersionSuffix") as String?) ?: "")
        versionCode = (findProperty("appVersionCode") as String?)?.toIntOrNull() ?: appVersionCode
    }


    buildTypes {
        getByName("debug") { versionNameSuffix = "-debug" }
        getByName("release") {
            // R8 removes unused code (most of Compose) and resources: tens of MB -> a few MB.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Left unsigned here: CI signs it with the private key (see .github/workflows/build.yml).
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    // Material 3 Expressive (MaterialExpressiveTheme, expressive shapes/motion/components)
    implementation("androidx.compose.material3:material3:1.6.0-alpha03")
    // Icons used by the app bar and Updates menu.
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}

 // Opt-in compile-only shared library evaluation; no production runtime cutover.
dependencies {
    // Official provider is present at runtime via updater; pin it on the
    // host compile classpath too for the explicitly declared provider.
    implementation("dev.rikka.shizuku:provider:13.1.5") {
        version { strictly("13.1.5") }
    }
    implementation("dev.n2k02:theme:0.1.0-exp-bbf520932885") {
        version { strictly("0.1.0-exp-bbf520932885") }
    }
    implementation("dev.n2k02:updater:0.1.0-exp-11a68d0c2f74") {
        version { strictly("0.1.0-exp-11a68d0c2f74") }
    }
    implementation("dev.n2k02:networkcore:0.1.0-exp-0da0bf8b156e")
    testImplementation("junit:junit:4.13.2")
}

 
// Shared updater compatibility contract: every Android build must use a pinned
// dev.n2k02:updater stable >= 0.1.19 or the single verified immutable experimental pin.
// This task is also available standalone.
val verifySharedUpdaterVersion = tasks.register("verifySharedUpdaterVersion") {
    group = "verification"
    description = "Reject missing, dynamic, or outdated shared Android updater dependencies"
    doLast {
        val updaterDependencies = configurations
            .filter { it.name == "implementation" || it.name == "api" || it.name.endsWith("Implementation") }
            .flatMap { it.dependencies }
            .filter { it.group == "dev.n2k02" && it.name == "updater" }
        check(updaterDependencies.isNotEmpty()) {
            "Missing dev.n2k02:updater dependency. Require a pinned version >= 0.1.19."
        }
        updaterDependencies.forEach { dependency ->
            val version = dependency.version ?: error("dev.n2k02:updater must have a pinned version >= 0.1.19")
            // Only the independently verified immutable experimental artifact is exempt;
            // verifyUpdaterArtifact still checks its SHA and all resolved classpaths.
            if (version == "0.1.0-exp-11a68d0c2f74") return@forEach
            check(Regex("""\d+(?:\.\d+){2,}""").matches(version)) { "Updater must be a pinned numeric release or the exact verified experiment." }
            val segments = version.split('.').map { it.toIntOrNull() }
            check(segments.size >= 3 && segments.all { it != null }) {
                "dev.n2k02:updater:$version is not a pinned numeric release version."
            }
            val different = segments.filterNotNull().zip(listOf(0, 1, 19))
                .firstOrNull { (actual, minimum) -> actual != minimum }
            check(different == null || different.first > different.second) {
                "dev.n2k02:updater:$version is outdated; require >= 0.1.19."
            }
        }
    }
}
// preBuild precedes both release and debug APK builds; check covers verification.
tasks.matching { it.name == "preBuild" || it.name == "check" }.configureEach {
    dependsOn(verifySharedUpdaterVersion)
}


// Material3's expressive APIs are alpha ABI. Check the selected module, not
// merely the declaration: a BOM or transitive dependency can silently change it.
val verifyComposeMaterial3RuntimeAbi by tasks.registering {
    group = "verification"
    doLast {
        val expected = "1.6.0-alpha03"
        for (name in listOf("debugCompileClasspath", "debugRuntimeClasspath", "releaseCompileClasspath", "releaseRuntimeClasspath")) {
            val selected = configurations.getByName(name).incoming.resolutionResult.allComponents
                .mapNotNull { it.moduleVersion }
            val shizukuProviders = selected.filter { it.group == "dev.rikka.shizuku" && it.name == "provider" }.map { it.version }.toSet()
            check(shizukuProviders == setOf("13.1.5")) { "$name resolved unexpected Shizuku provider $shizukuProviders" }
            val shared = selected.filter { it.group == "dev.n2k02" && it.name in setOf("theme", "updater") }
                .associate { it.name to it.version }
            check(shared == mapOf("theme" to "0.1.0-exp-bbf520932885", "updater" to "0.1.0-exp-11a68d0c2f74")) {
                "$name resolved shared packages $shared; expected published theme 0.1.0-exp-bbf520932885 and updater 0.1.0-exp-11a68d0c2f74."
            }
            val versions = selected.filter { it.group == "androidx.compose.material3" && it.name in setOf("material3", "material3-android") }
            check(versions.any { it.name == "material3" } && versions.all { it.version == expected }) {
                "$name resolved Material3 $versions; expected $expected. Review expressive ABI before changing the pin."
            }
        }
    }
}
tasks.matching { it.name == "preBuild" || it.name == "check" }.configureEach {
    dependsOn(verifyComposeMaterial3RuntimeAbi)
}

// Set these only from the exact independently verified shared ARNE package.
val networkCoreVersion = "0.1.0-exp-0da0bf8b156e"
val networkCoreChecksum = "274d5549e4918b3be87618b368bcd51a68c9b189e5e4a87ead7b5eaf1c52bcb7"
val verifyNetworkCoreArtifact = tasks.register("verifyNetworkCoreArtifact") {
    group = "verification"
    doLast {
        val dep = dependencies.create("dev.n2k02:networkcore:$networkCoreVersion@aar")
        val original = configurations.detachedConfiguration(dep).apply { isTransitive = false }.singleFile
        val digest = MessageDigest.getInstance("SHA-256")
        original.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        check(sha == networkCoreChecksum) { "ARNE AAR checksum mismatch" }
        for (name in listOf("debugCompileClasspath", "debugRuntimeClasspath", "releaseCompileClasspath", "releaseRuntimeClasspath")) {
            val versions = configurations.getByName(name).incoming.resolutionResult.allComponents
                .mapNotNull { it.moduleVersion }.filter { it.group == "dev.n2k02" && it.name == "networkcore" }
                .map { it.version }.distinct()
            check(versions == listOf(networkCoreVersion)) { "$name must resolve the verified ARNE version: $versions" }
        }
    }
}
tasks.matching { it.name == "preBuild" || it.name == "check" }.configureEach { dependsOn(verifyNetworkCoreArtifact) }

// Verified exact immutable Maven artifact; no dynamic or general experimental version exception.
val verifiedUpdaterVersion = "0.1.0-exp-11a68d0c2f74"
val verifiedUpdaterChecksum = "163ef0ec28efa79f458cea2901d2da613fb25ce2d61aad7d2fc956963621f698"
val verifyUpdaterArtifact = tasks.register("verifyUpdaterArtifact") {
    group = "verification"
    doLast {
        val dep = dependencies.create("dev.n2k02:updater:$verifiedUpdaterVersion@aar")
        val original = configurations.detachedConfiguration(dep).apply { isTransitive = false }.singleFile
        val digest = MessageDigest.getInstance("SHA-256")
        original.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        check(sha == verifiedUpdaterChecksum) { "Updater AAR checksum mismatch" }
        ZipFile(original).use { aar ->
            for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64"))
                check(aar.getEntry("jni/$abi/libn2k02_updater_metadata.so") != null) { "Updater native metadata ABI missing: $abi" }
        }
        for (name in listOf("debugCompileClasspath", "debugRuntimeClasspath", "releaseCompileClasspath", "releaseRuntimeClasspath")) {
            val result = configurations.getByName(name).incoming.resolutionResult
            val components = result.allComponents.mapNotNull { it.moduleVersion }
            val up = components.filter { it.group == "dev.n2k02" && it.name == "updater" }.map { it.version }.distinct()
            val core = components.filter { it.group == "dev.n2k02" && it.name == "networkcore" }.map { it.version }.distinct()
            check(up == listOf(verifiedUpdaterVersion)) { "$name must resolve exact verified updater: $up" }
            check(core == listOf(networkCoreVersion)) { "$name must resolve exact verified NetworkCore: $core" }
            // Updater declares implementation(networkcore), so its edge is exposed at runtime.
            if (name.endsWith("RuntimeClasspath")) {
                val edges = result.allDependencies.filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>()
                    .filter { edge ->
                        val from = edge.from.moduleVersion
                        val requested = edge.requested as? org.gradle.api.artifacts.component.ModuleComponentSelector
                        from?.let { it.group == "dev.n2k02" && it.name == "updater" } == true &&
                            requested != null && requested.group == "dev.n2k02" && requested.module == "networkcore"
                    }
                check(edges.isNotEmpty() && edges.all { edge ->
                    val requested = edge.requested as org.gradle.api.artifacts.component.ModuleComponentSelector
                    requested.version == networkCoreVersion && edge.selected.moduleVersion?.version == networkCoreVersion
                }) { "$name must resolve updater's exact declared NetworkCore edge" }
                logger.lifecycle("$name verified updater's declared NetworkCore edge $networkCoreVersion")
            }
            logger.lifecycle("$name verified updater $verifiedUpdaterVersion and NetworkCore $networkCoreVersion")
        }
    }
}
tasks.matching { it.name == "preBuild" || it.name == "check" }.configureEach {
    dependsOn(verifyUpdaterArtifact, verifyNetworkCoreArtifact)
}

verifySharedUpdaterVersion.configure { dependsOn(verifyUpdaterArtifact, verifyNetworkCoreArtifact) }

/** Register generated JNI sources with AGP, so debug/release builds both package the exact native output. */
abstract class BuildRustMeter @Inject constructor(private val execOps: ExecOperations) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nativeSource: DirectoryProperty

    @get:Internal
    abstract val sdkDirectory: DirectoryProperty

    @get:Internal
    abstract val cargoTargetDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun buildLibraries() {
        execOps.exec {
            commandLine("bash", nativeSource.file("build.sh").get().asFile.absolutePath,
                "android", outputDirectory.get().asFile.absolutePath,
                cargoTargetDirectory.get().asFile.absolutePath, sdkDirectory.get().asFile.absolutePath)
        }
    }
}

val buildRustMeter = tasks.register<BuildRustMeter>("buildRustMeter") {
    nativeSource.set(rootProject.layout.projectDirectory.dir("native/meter"))
    sdkDirectory.set(androidComponents.sdkComponents.sdkDirectory)
    cargoTargetDirectory.set(layout.buildDirectory.dir("rust-meter-target"))
    outputDirectory.set(layout.buildDirectory.dir("generated/rust-meter-jni"))
}
androidComponents.onVariants { variant ->
    requireNotNull(variant.sources.jniLibs).addGeneratedSourceDirectory(
        buildRustMeter, BuildRustMeter::outputDirectory)
}

// A real JNI parity and timing test runs whenever the host library is supplied by CI.
// Normal JVM-only unit tests retain a tested Kotlin fallback without requiring a host compiler.
tasks.withType<Test>().configureEach {
    providers.environmentVariable("NETSPEED_NATIVE_TEST_LIB_DIR").orNull?.let { dir ->
        systemProperty("java.library.path", dir)
        systemProperty("netspeed.requireNative", "true")
        testLogging.showStandardStreams = true
    }
}


// Independently verified publication and signed consumer (Theme PR #26, run 53113117843).
// Only the reviewed theme and updater modules are forced; the NetworkCore/Material3 guards remain.
val dashboardThemeVersion = "0.1.0-exp-bbf520932885"
val dashboardThemeSha256 = "dcb9757972cdc9c35683446157456371b9269a3ceb307e1c4f830e2b3878b812"
configurations.configureEach {
    resolutionStrategy.force("dev.n2k02:theme:$dashboardThemeVersion", "dev.n2k02:updater:0.1.0-exp-11a68d0c2f74")
}
val verifyDashboardThemeArtifact = tasks.register("verifyDashboardThemeArtifact") {
    group = "verification"
    doLast {
        val artifact = configurations.detachedConfiguration(
            dependencies.create("dev.n2k02:theme:$dashboardThemeVersion@aar")
        ).apply { isTransitive = false }.singleFile
        val digest = MessageDigest.getInstance("SHA-256").digest(artifact.readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        check(digest == dashboardThemeSha256) { "Shared dashboard Theme AAR checksum mismatch" }
        println("Verified immutable dashboard Theme AAR $dashboardThemeVersion")
    }
}
tasks.matching { it.name == "preBuild" || it.name == "check" }.configureEach {
    dependsOn(verifyDashboardThemeArtifact)
}
