import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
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
        baseName = "Shared"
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
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "com.letsmoe.synapse.shared"
        compileSdk = libs.versions.androidCompileSdk.get().toInt()
        minSdk = libs.versions.androidMinSdk.get().toInt()

        androidResources.enable = true

        withHostTestBuilder {}
    }

    registerIosTarget(iosArm64(), iosSdkName = "iphoneos")
    registerIosTarget(iosSimulatorArm64(), iosSdkName = "iphonesimulator")

    sourceSets {
        commonMain.dependencies {
            implementation(libs.composeRuntime)
            implementation(libs.composeUi)
            implementation(libs.composeFoundation)
            implementation(libs.composeResources)
            implementation(libs.navigationEventCompose)
            implementation(libs.lifecycleRuntimeCompose)
            implementation(libs.kotlinxCoroutinesCore)
            implementation(libs.kotlinxSerializationJson)
        }
        androidMain.dependencies {
            implementation(libs.onnxruntimeAndroid)
        }
        commonTest.dependencies {
            implementation(libs.kotlinTest)
            implementation(libs.kotlinxCoroutinesTest)
        }
    }
}

compose.resources {
    packageOfResClass = "com.letsmoe.synapse.resources"
    publicResClass = false
}
