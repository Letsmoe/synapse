import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
}

val generatorDirectory = rootDir.resolve("../generator")
val isMacHost = System.getProperty("os.name").startsWith("Mac")

// The native generator is a static library per iOS SDK, built with the iOS
// CMake toolchain and embedded into the Kotlin klib through cinterop. Only
// macOS can build it; other hosts skip the iOS targets entirely.
fun registerIosTarget(iosTarget: KotlinNativeTarget, iosSdkName: String) {
    iosTarget.binaries.framework {
        baseName = "ComposeApp"
        isStatic = true
    }

    if (!isMacHost) {
        return
    }

    val libraryDirectory = layout.buildDirectory.dir("iosGenerator/$iosSdkName").get().asFile
    val buildGeneratorTask = tasks.register<Exec>("buildGenerator${iosTarget.name.replaceFirstChar { it.uppercase() }}") {
        inputs.dir(generatorDirectory.resolve("src"))
        inputs.dir(generatorDirectory.resolve("include"))
        inputs.file(generatorDirectory.resolve("CMakeLists.txt"))
        outputs.dir(libraryDirectory)
        commandLine(rootDir.resolve("scripts/buildGeneratorIos.sh").absolutePath, iosSdkName, libraryDirectory.absolutePath)
    }

    iosTarget.compilations.getByName("main").cinterops.create("synapseGenerator") {
        definitionFile.set(file("src/nativeInterop/cinterop/synapseGenerator.def"))
        includeDirs(generatorDirectory.resolve("include"))
        extraOpts("-staticLibrary", "libsynapse_generator.a", "-libraryPath", libraryDirectory.absolutePath)
        tasks.named(interopProcessingTaskName) { dependsOn(buildGeneratorTask) }
    }
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    registerIosTarget(iosArm64(), iosSdkName = "iphoneos")
    registerIosTarget(iosSimulatorArm64(), iosSdkName = "iphonesimulator")

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.ui)
            implementation(compose.foundation)
            implementation(libs.kotlinxCoroutinesCore)
        }
        androidMain.dependencies {
            implementation(libs.androidxActivityCompose)
        }
        commonTest.dependencies {
            implementation(libs.kotlinTest)
        }
    }
}

android {
    namespace = "com.letsmoe.synapse"
    compileSdk = libs.versions.androidCompileSdk.get().toInt()
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.letsmoe.synapse"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/androidMain/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildFeatures {
        prefab = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}
