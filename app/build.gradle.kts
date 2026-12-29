// SPDX-License-Identifier: GPL-3.0-or-later

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

providers.gradleProperty("ipabox.buildDir").orNull?.takeIf { it.isNotBlank() }?.let {
    layout.buildDirectory.set(rootProject.file(it))
}

val stagedRuntimeDir = layout.buildDirectory.asFile.get().resolve("staged-runtime")

val keystoreProps = Properties()
val keystorePropsFile = rootProject.file("keystore.properties")
if (keystorePropsFile.isFile) {
    keystorePropsFile.inputStream().use { keystoreProps.load(it) }
}
val releaseStorePath = System.getenv("IPABOX_KEYSTORE_PATH")
    ?: keystoreProps.getProperty("storeFile")
val releaseStoreFile = releaseStorePath?.let { p ->
    val f = File(p)
    if (f.isAbsolute) f else rootProject.file(p)
}
val hasReleaseKeystore = releaseStoreFile?.isFile == true

val gitCommitCount: Int = try {
    val proc = ProcessBuilder("git", "rev-list", "--count", "HEAD")
        .directory(rootProject.projectDir)
        .redirectErrorStream(true)
        .start()
    val out = proc.inputStream.bufferedReader().readText().trim()
    if (proc.waitFor() == 0) out.toIntOrNull() ?: 0 else 0
} catch (_: Exception) {
    0
}

val resolvedVersionCode: Int = providers.gradleProperty("ipabox.versionCode")
    .orNull
    ?.takeIf { it.isNotBlank() }
    ?.toIntOrNull()
    ?: maxOf(68, gitCommitCount)

val resolvedVersionName: String = providers.gradleProperty("ipabox.versionName")
    .orNull
    ?.takeIf { it.isNotBlank() }
    ?: "0.38.0"

android {
    namespace = "dev.ipabox.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "dev.ipabox.app"
        minSdk = 26
        targetSdk = 33
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    if (hasReleaseKeystore) {
        signingConfigs {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = System.getenv("IPABOX_KEYSTORE_PASS")
                    ?: keystoreProps.getProperty("storePassword")
                keyAlias = System.getenv("IPABOX_KEY_ALIAS")
                    ?: keystoreProps.getProperty("keyAlias")
                keyPassword = System.getenv("IPABOX_KEY_PASS")
                    ?: keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isDebuggable = providers.gradleProperty("ipabox.debuggableRelease")
                .orNull?.equals("true", ignoreCase = true) == true
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName(if (hasReleaseKeystore) "release" else "debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    androidResources {
        noCompress += "bin"
    }

    sourceSets.getByName("main") {
        jniLibs.directories.add(stagedRuntimeDir.resolve("jniLibs").absolutePath)
        assets.directories.add(stagedRuntimeDir.resolve("assets").absolutePath)
    }
}

val upstreamApkProp = providers.gradleProperty("ipabox.upstreamApk")
    .orElse(rootProject.layout.projectDirectory.file("build/upstream/iDroid-e0f0716f.apk").asFile.absolutePath)
val customNativeDirProp = providers.gradleProperty("ipabox.customNativeDir")
    .orElse(rootProject.layout.projectDirectory.dir("build/custom-native").asFile.absolutePath)
val customGpuBundleDirProp = providers.gradleProperty("ipabox.customGpuBundleDir")
    .orElse(rootProject.layout.projectDirectory.dir("build/custom-gpu-bundle/reims-graphics.bundle").asFile.absolutePath)
val customDaemonsDirProp = providers.gradleProperty("ipabox.customDaemonsDir")
    .orElse(rootProject.layout.projectDirectory.dir("build/custom-daemons").asFile.absolutePath)
val gpuNativeDirProp = providers.gradleProperty("ipabox.gpuNativeDir")
    .orElse("")
val ipaboxNativeDirProp = providers.gradleProperty("ipabox.nativeDir")
    .orElse(rootProject.layout.projectDirectory.dir("build/native").asFile.absolutePath)
val daemonBinProp = providers.gradleProperty("ipabox.daemonBin")
    .orElse(rootProject.layout.projectDirectory.file("build/guest/ipabox-daemon").asFile.absolutePath)
val boardAppDirProp = providers.gradleProperty("ipabox.boardAppDir")
    .orElse(rootProject.layout.projectDirectory.dir("build/guest/IPABoard.app").asFile.absolutePath)
val rootLicenseFile = rootProject.layout.projectDirectory.file("LICENSE")
val cliToolFile = rootProject.layout.projectDirectory.file("tools/ipabox-dev")

val stageRuntimeBinaries = tasks.register("stageRuntimeBinaries") {
    inputs.file(upstreamApkProp)
    inputs.files(customNativeDirProp.map { dir ->
        val f = File(dir)
        if (f.isDirectory) fileTree(f) else files()
    })
    inputs.files(customGpuBundleDirProp.map { dir ->
        val f = File(dir)
        if (f.isDirectory) fileTree(f) else files()
    })
    inputs.files(customDaemonsDirProp.map { dir ->
        val f = File(dir)
        if (f.isDirectory) fileTree(f) else files()
    })
    inputs.files(gpuNativeDirProp.map { dir ->
        if (dir.isBlank()) files() else fileTree(dir)
    })
    inputs.dir(ipaboxNativeDirProp)
    // A local build may use the upstream daemon. Track additions and removals too.
    inputs.files(daemonBinProp)
    inputs.files(boardAppDirProp.map { dir ->
        val f = File(dir)
        if (f.isDirectory) fileTree(f) else files()
    })
    inputs.file(rootLicenseFile)
    inputs.file(cliToolFile)
    outputs.dir(stagedRuntimeDir)

    val outRoot = stagedRuntimeDir
    val licenseSrc = rootLicenseFile.asFile
    val cliSrc = cliToolFile.asFile

    doLast {
        val upstreamApk = File(upstreamApkProp.get())
        val customNativeDir = File(customNativeDirProp.get())
        val customGpuBundleDir = File(customGpuBundleDirProp.get())
        val gpuNativePath = gpuNativeDirProp.get()
        val gpuNativeDir = if (gpuNativePath.isBlank()) null else File(gpuNativePath)
        val ipaboxNativeDir = File(ipaboxNativeDirProp.get())
        val daemonBin = File(daemonBinProp.get())

        if (!upstreamApk.isFile) {
            throw GradleException("Missing ipabox.upstreamApk: ${upstreamApk.absolutePath}")
        }
        if (gpuNativeDir != null && !gpuNativeDir.isDirectory) {
            throw GradleException("Missing ipabox.gpuNativeDir: ${gpuNativeDir.absolutePath}")
        }
        if (!ipaboxNativeDir.isDirectory) {
            throw GradleException("Missing ipabox.nativeDir: ${ipaboxNativeDir.absolutePath}")
        }

        if (outRoot.exists()) outRoot.deleteRecursively()
        val jniArm64 = File(outRoot, "jniLibs/arm64-v8a").apply { mkdirs() }
        val assetsRoot = File(outRoot, "assets").apply { mkdirs() }

        val upstreamLibs = setOf(
            "libikernel.so",
            "libfwprep.so",
            "libgpuhost.so",
            "libreims_vgpu.so",
            "libreims_vgpu_compile.so",
            "libvulkan_freedreno.so",
            "libvulkan_panfrost.so",
            "libidroid_vulkan.so",
            "libhook_impl.so",
            "libmain_hook.so",
            "libfile_redirect_hook.so",
            "libgsl_alloc_hook.so",
        )
        val skippedAssetPrefixes = listOf(
            "audio-mac/",
            "daemons-mac/",
            "daemons-tv/",
            "hooks-tvos/",
            "gpu-mac/",
            "gpu-vision/",
            "gpu-watch/",
            "clip/",
            "dexopt/",
        )
        val appOwnedAssetsDir = project.layout.projectDirectory.dir("src/main/assets").asFile
        val assetCanon = assetsRoot.canonicalPath + File.separator
        ZipFile(upstreamApk).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                when {
                    name.startsWith("lib/arm64-v8a/") -> {
                        val libName = name.removePrefix("lib/arm64-v8a/")
                        if (libName in upstreamLibs) {
                            zip.getInputStream(entry).use { input ->
                                File(jniArm64, libName).outputStream().use { input.copyTo(it) }
                            }
                        }
                    }
                    name.startsWith("assets/") -> {
                        val rel = name.removePrefix("assets/")
                        if (rel.isNotEmpty() &&
                            skippedAssetPrefixes.none { rel.startsWith(it) } &&
                            !File(appOwnedAssetsDir, rel).isFile
                        ) {
                            val target = File(assetsRoot, rel)
                            if (!target.canonicalPath.startsWith(assetCanon)) {
                                throw GradleException("Unsafe zip entry: $name")
                            }
                            target.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { input ->
                                target.outputStream().use { input.copyTo(it) }
                            }
                        }
                    }
                }
            }
        }

        listOf("libipaboxpanel.so", "libipaboxrelay.so", "libipaboxfiles.so").forEach { lib ->
            val src = File(ipaboxNativeDir, lib)
            if (!src.isFile) throw GradleException("Missing IpaBox native lib: ${src.absolutePath}")
            src.copyTo(File(jniArm64, lib), overwrite = true)
        }

        if (customNativeDir.isDirectory) {
            listOf(
                "libikernel.so",
                "libfwprep.so",
                "libgpuhost.so",
                "libreims_vgpu.so",
                "libreims_vgpu_compile.so",
            ).forEach { lib ->
                val src = File(customNativeDir, lib)
                if (src.isFile) src.copyTo(File(jniArm64, lib), overwrite = true)
            }
        }

        if (gpuNativeDir != null) {
            listOf("libgpuhost.so", "libreims_vgpu.so", "libreims_vgpu_compile.so").forEach { lib ->
                val src = File(gpuNativeDir, lib)
                if (!src.isFile) throw GradleException("Missing GPU native lib: ${src.absolutePath}")
                src.copyTo(File(jniArm64, lib), overwrite = true)
            }
        }

        if (customGpuBundleDir.isDirectory && File(customGpuBundleDir, "reims-graphics").isFile) {
            val bundleDst = File(assetsRoot, "gpu/reims-graphics.bundle")
            if (bundleDst.exists()) bundleDst.deleteRecursively()
            customGpuBundleDir.copyRecursively(bundleDst, overwrite = true)
        }
        ReimsGraphicsDeadlockPatcher.patchIfNeeded(
            File(assetsRoot, "gpu/reims-graphics.bundle/reims-graphics"),
            logger,
        )

        val customDaemonsDir = File(customDaemonsDirProp.get())
        if (customDaemonsDir.isDirectory) {
            customDaemonsDir.listFiles()?.filter { it.isFile }?.forEach { src ->
                val dst = File(assetsRoot, "daemons/${src.name}")
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }
        }

        if (!licenseSrc.isFile) {
            throw GradleException("Missing root LICENSE file: ${licenseSrc.absolutePath}")
        }
        licenseSrc.copyTo(File(assetsRoot, "LICENSE"), overwrite = true)

        if (!cliSrc.isFile) {
            throw GradleException("Missing tools/ipabox-dev: ${cliSrc.absolutePath}")
        }
        val cliDst = File(assetsRoot, "tools/ipabox-dev")
        cliDst.parentFile?.mkdirs()
        // Normalize CRLF -> LF so macOS/Linux users can run `chmod +x ipabox-dev` directly.
        cliDst.writeText(cliSrc.readText(Charsets.UTF_8).replace("\r\n", "\n"), Charsets.UTF_8)

        if (daemonBin.isFile) {
            val dst = File(assetsRoot, "daemon/ipabox-daemon")
            dst.parentFile?.mkdirs()
            daemonBin.copyTo(dst, overwrite = true)
        }

        val boardAppDir = File(boardAppDirProp.get())
        if (boardAppDir.isDirectory && File(boardAppDir, "ipa-board").isFile) {
            val boardDst = File(assetsRoot, "board/IPABoard.app")
            if (boardDst.exists()) boardDst.deleteRecursively()
            boardDst.parentFile?.mkdirs()
            boardAppDir.copyRecursively(boardDst, overwrite = true)
        }

        val requiredFiles = listOf(
            File(jniArm64, "libikernel.so"),
            File(jniArm64, "libfwprep.so"),
            File(jniArm64, "libvulkan_freedreno.so"),
            File(jniArm64, "libidroid_vulkan.so"),
            File(jniArm64, "libhook_impl.so"),
            File(jniArm64, "libmain_hook.so"),
            File(jniArm64, "libfile_redirect_hook.so"),
            File(jniArm64, "libgsl_alloc_hook.so"),
            File(jniArm64, "libipaboxpanel.so"),
            File(jniArm64, "libipaboxrelay.so"),
            File(jniArm64, "libipaboxfiles.so"),
            File(jniArm64, "libgpuhost.so"),
            File(jniArm64, "libreims_vgpu.so"),
            File(jniArm64, "libreims_vgpu_compile.so"),
            File(assetsRoot, "camera/ISP.mediacapture"),
            File(assetsRoot, "gpu/reims-graphics.bundle/reims-graphics"),
            File(assetsRoot, "audio/iDroidAudio.driver/iDroidAudio"),
            File(assetsRoot, "daemons/idroid-daemon"),
            File(assetsRoot, "hooks-ios/launchdhook-idroid.dylib"),
            File(assetsRoot, "hooks-ios/SystemHook-idroid.dylib"),
            File(assetsRoot, "daemons/ipa-register.dylib"),
            File(assetsRoot, "daemons/ipabox-flutter.dylib"),
            File(assetsRoot, "daemons/ipabox-back.dylib"),
            File(assetsRoot, "board/IPABoard.app/ipa-board"),
            File(assetsRoot, "board/IPABoard.app/Info.plist"),
            File(assetsRoot, "LICENSE"),
            File(assetsRoot, "tools/ipabox-dev"),
        )
        val missing = requiredFiles.filterNot { it.isFile }
        if (missing.isNotEmpty()) {
            throw GradleException("Missing staged runtime files: ${missing.joinToString { it.absolutePath }}")
        }
    }
}

tasks.matching {
    it.name == "preBuild" ||
        (it.name.startsWith("merge") && (it.name.endsWith("JniLibFolders") || it.name.endsWith("Assets")))
}.configureEach {
    dependsOn(stageRuntimeBinaries)
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.compose.ui:ui:1.13.0")
    implementation("androidx.compose.ui:ui-graphics:1.13.0")
    implementation("androidx.compose.foundation:foundation:1.13.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation(files("libs/hiddenapibypass-6.2.jar"))
}

object ReimsGraphicsDeadlockPatcher {
    private const val BUNDLE_IDENT = "ai.aneesiqbal.reims-graphics"
    private const val MH_MAGIC_64 = (0xFEEDFACFL).toInt()
    private const val LC_SEGMENT_64 = 0x19
    private const val LC_CODE_SIGNATURE = 0x1D
    private const val MH_EXECUTE = 0x2
    private const val PAGE_SHIFT = 14
    private const val PAGE_SIZE = 1 shl PAGE_SHIFT

    private class Layout(
        val name: String,
        val offRegister: Int,
        val offFuncMethods: Int,
        val offRegisterLsda: Int,
        val origRegister: ByteArray,
        val patchedRegister: ByteArray,
        val origFuncMethods: ByteArray,
        val patchedFuncMethods: ByteArray,
        val origRegisterLsda: ByteArray,
        val patchedRegisterLsda: ByteArray,
    )

    private val ORIG_REGISTER_LSDA = hex(
        "ffff012b580cb802006408a802006c4cb80200b80110980200e00108b80200e8" +
            "01440000ac0208b80200b40210000000",
    )

    private val PATCHED_REGISTER_LSDA = hex(
        "ffff01110090010000900110e40100a001a40100000000000000000000000000" +
            "00000000000000000000000000000000",
    )

    private val LAYOUTS = listOf(
        Layout(
            name = "iDroid-23102567",
            offRegister = 0x0FC778,
            offFuncMethods = 0x0FD9B8,
            offRegisterLsda = 0x138FEC,
            origRegister = hex(
                "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191280400b0086544f9" +
                    "080140f9a8831df8020600b4f30300aae80400b008e58ab90800088b080140f9" +
                    "480500b5f40302aae80400b008f98ab96802088b020100f9e0430091e10313aa" +
                    "ef840094e00313aad78d0094f50300aae0230091e1430091c9840094f6630091" +
                    "ff1b00f9f00300f010820b9110420091f10316aab1b0edf2300ac1daf00f00f9" +
                    "c0220091e1230091e9840094d68201f8e0230091be840094e2630091e00314aa" +
                    "e10315aac77bff97e80400b008fd8ab96802088b000100f9e06300913e45fd97" +
                    "e0430091b2840094a8835df8290400b0296544f9290140f93f0108ebc1000054" +
                    "fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd622830094f30300aae0630091" +
                    "2d45fd9702000014f30300aae04300919f84009402000014f30300aae00313aa" +
                    "ff810094",
            ),
            patchedRegister = hex(
                "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191280400b0086544f9" +
                    "080140f9a8831df8620400b4f30300aae90400b028e58ab9086868f8c80300b5" +
                    "f40302aa28f98ab9626a28f8e00313aadd8d0094f50300aa0002805228830094" +
                    "f60300aadf0600f9e10313aaec840094e8630091f00300f010c20b91f10308aa" +
                    "b1b0edf2300ac1daf0db01a9ffa302a9e20308aae00314aae10315aad17bff97" +
                    "e80400b008fd8ab9606a28f8e06300914945fd97a8835df8290400b0296544f9" +
                    "290140f93f0108ebc1000054fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd6" +
                    "2f830094f30300aae06300913a45fd97e00313aa128200947f2303d5f657bda9" +
                    "f44f01a9fd7b02a9fd830091200100b408200091090080920801e9f8a80000b5" +
                    "f30300aaa2840094e00313aae8820094fd7b42a9f44f41a9f657c3a8ff0f5fd6" +
                    "1f2003d5",
            ),
            origFuncMethods = hex(
                "7f2303d5f44fbea9fd7b01a9fd430091f30300aa0020009155800094e00313aa" +
                    "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa" +
                    "002000914a800094e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6" +
                    "208e38d48a7e00147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052" +
                    "8f7e0094f40300aaf00300d010820b9110420091f10300aab1b0edf2300ac1da" +
                    "108400f8612200912d800094e00314aafd7b41a9f44fc2a8ff0f5fd6e80301aa" +
                    "f00300d010820b9110420091f10301aab1b0edf2300ac1da108500f801200091" +
                    "e00308aa1e8000140020009120800014000100b4100040f9f10300aab1b0edf2" +
                    "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9" +
                    "fd7b02a9fd830091f30301aa002000912f800094e00700f9800000b4620e40f9" +
                    "e00740f949890094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca" +
                    "5000f0b6208e38d449800014f30300aae00740f946800094e00313aa607d0094",
            ),
            patchedFuncMethods = hex(
                "7f2303d5f44fbea9fd7b01a9fd430091f30300aa000440f9a8fbff97e00313aa" +
                    "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa" +
                    "000440f99dfbff97e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6" +
                    "208e38d48a7e00147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052" +
                    "8f7e0094f00300d010c20b91f10300aab1b0edf2300ac1da680640f9102000a9" +
                    "0821009129008052090129f81f2003d5fd7b41a9f44fc2a8ff0f5fd6f00300d0" +
                    "10c20b91f10301aab1b0edf2300ac1da080440f9302000a90821009129008052" +
                    "090129f8c0035fd6000440f973fbff17000100b4100040f9f10300aab1b0edf2" +
                    "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9" +
                    "fd7b02a9fd830091f30301aa000440f92f800094e00700f9800000b4620e40f9" +
                    "e00740f949890094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca" +
                    "5000f0b6208e38d449800014f30300aae00740f946800094e00313aa607d0094",
            ),
            origRegisterLsda = ORIG_REGISTER_LSDA,
            patchedRegisterLsda = PATCHED_REGISTER_LSDA,
        ),
        Layout(
            name = "iDroid-65902ebf",
            offRegister = 0x0FBD74,
            offFuncMethods = 0x0FCFB4,
            offRegisterLsda = 0x1380F0,
            origRegister = hex(
                "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191280400d0080d44f9" +
                    "080140f9a8831df8020600b4f30300aae80400d008e58ab90800088b080140f9" +
                    "480500b5f40302aae80400d008f98ab96802088b020100f9e0430091e10313aa" +
                    "cf830094e00313aab78c0094f50300aae0230091e1430091a9830094f6630091" +
                    "ff1b00f91004009010820b9110420091f10316aab1b0edf2300ac1daf00f00f9" +
                    "c0220091e1230091c9830094d68201f8e02300919e830094e2630091e00314aa" +
                    "e10315aada7bff97e80400d008fd8ab96802088b000100f9e0630091ba47fd97" +
                    "e043009192830094a8835df8290400d0290d44f9290140f93f0108ebc1000054" +
                    "fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd602820094f30300aae0630091" +
                    "a947fd9702000014f30300aae04300917f83009402000014f30300aae00313aa" +
                    "df800094",
            ),
            patchedRegister = hex(
                "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191280400d0080d44f9" +
                    "080140f9a8831df8620400b4f30300aae90400d028e58ab9086868f8c80300b5" +
                    "f40302aa28f98ab9626a28f8e00313aabd8c0094f50300aa0002805208820094" +
                    "f60300aadf0600f9e10313aacc830094e86300911004009010c20b91f10308aa" +
                    "b1b0edf2300ac1daf0db01a9ffa302a9e20308aae00314aae10315aae47bff97" +
                    "e80400d008fd8ab9606a28f8e0630091c547fd97a8835df8290400d0290d44f9" +
                    "290140f93f0108ebc1000054fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd6" +
                    "0f820094f30300aae0630091b647fd97e00313aaf28000947f2303d5f657bda9" +
                    "f44f01a9fd7b02a9fd830091200100b408200091090080920801e9f8a80000b5" +
                    "f30300aa82830094e00313aac8810094fd7b42a9f44f41a9f657c3a8ff0f5fd6" +
                    "1f2003d5",
            ),
            origFuncMethods = hex(
                "7f2303d5f44fbea9fd7b01a9fd430091f30300aa00200091357f0094e00313aa" +
                    "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa" +
                    "002000912a7f0094e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6" +
                    "208e38d46a7d00147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052" +
                    "6f7d0094f40300aaf00300d010820b9110420091f10300aab1b0edf2300ac1da" +
                    "108400f8612200910d7f0094e00314aafd7b41a9f44fc2a8ff0f5fd6e80301aa" +
                    "f00300d010820b9110420091f10301aab1b0edf2300ac1da108500f801200091" +
                    "e00308aafe7e001400200091007f0014000100b4100040f9f10300aab1b0edf2" +
                    "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9" +
                    "fd7b02a9fd830091f30301aa002000910f7f0094e00700f9800000b4620e40f9" +
                    "e00740f929880094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca" +
                    "5000f0b6208e38d4297f0014f30300aae00740f9267f0094e00313aa407c0094",
            ),
            patchedFuncMethods = hex(
                "7f2303d5f44fbea9fd7b01a9fd430091f30300aa000440f9a8fbff97e00313aa" +
                    "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa" +
                    "000440f99dfbff97e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6" +
                    "208e38d46a7d00147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052" +
                    "6f7d0094f00300d010c20b91f10300aab1b0edf2300ac1da680640f9102000a9" +
                    "0821009129008052090129f81f2003d5fd7b41a9f44fc2a8ff0f5fd6f00300d0" +
                    "10c20b91f10301aab1b0edf2300ac1da080440f9302000a90821009129008052" +
                    "090129f8c0035fd6000440f973fbff17000100b4100040f9f10300aab1b0edf2" +
                    "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9" +
                    "fd7b02a9fd830091f30301aa000440f90f7f0094e00700f9800000b4620e40f9" +
                    "e00740f929880094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca" +
                    "5000f0b6208e38d4297f0014f30300aae00740f9267f0094e00313aa407c0094",
            ),
            origRegisterLsda = ORIG_REGISTER_LSDA,
            patchedRegisterLsda = PATCHED_REGISTER_LSDA,
        ),
        Layout(
            name = "iDroid-cbbd0319",
            offRegister = 0x11528C,
            offFuncMethods = 0x116534,
            offRegisterLsda = 0x153B98,
            origRegister = hex(
                "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191680400b0082540f9" +
                    "080140f9a8831df8020600b4f30300aa2805009008098fb90800088b080140f9" +
                    "480500b5f40302aa28050090081d8fb96802088b020100f9e0430091e10313aa" +
                    "24880094e00313aa88910094f50300aae0230091e1430091fe870094f6630091" +
                    "ff1b00f9300400d010c2289110420091f10316aab1b0edf2300ac1daf00f00f9" +
                    "c0220091e12300911e880094d68201f8e0230091f3870094e2630091e00314aa" +
                    "e10315aaab7aff972805009008218fb96802088b000100f9e0630091a615fd97" +
                    "e0430091e7870094a8835df8690400b0292540f9290140f93f0108ebc1000054" +
                    "fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd65f860094f30300aae0630091" +
                    "9515fd9702000014f30300aae0430091d487009402000014f30300aae00313aa" +
                    "38850094",
            ),
            patchedRegister = hex(
                "7f2303d5ffc301d1f65704a9f44f05a9fd7b06a9fd830191680400b0082540f9" +
                    "080140f9a8831df8620400b4f30300aa2905009028098fb9086868f8c80300b5" +
                    "f40302aa281d8fb9626a28f8e00313aa8e910094f50300aa0002805261860094" +
                    "f60300aadf0600f9e10313aa21880094e8630091300400d010022991f10308aa" +
                    "b1b0edf2300ac1daf0db01a9ffa302a9e20308aae00314aae10315aab57aff97" +
                    "2805009008218fb9606a28f8e0630091b115fd97a8835df8690400b0292540f9" +
                    "290140f93f0108ebc1000054fd7b46a9f44f45a9f65744a9ffc30191ff0f5fd6" +
                    "6c860094f30300aae0630091a215fd97e00313aa4b8500947f2303d5f657bda9" +
                    "f44f01a9fd7b02a9fd830091200100b408200091090080920801e9f8a80000b5" +
                    "f30300aad7870094e00313aa21860094fd7b42a9f44f41a9f657c3a8ff0f5fd6" +
                    "1f2003d5",
            ),
            origFuncMethods = hex(
                "7f2303d5f44fbea9fd7b01a9fd430091f30300aa0020009170830094e00313aa" +
                    "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa" +
                    "0020009165830094e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6" +
                    "208e38d4a98100147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052" +
                    "ae810094f40300aa300400b010c2289110420091f10300aab1b0edf2300ac1da" +
                    "108400f86122009148830094e00314aafd7b41a9f44fc2a8ff0f5fd6e80301aa" +
                    "300400b010c2289110420091f10301aab1b0edf2300ac1da108500f801200091" +
                    "e00308aa39830014002000913b830014000100b4100040f9f10300aab1b0edf2" +
                    "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9" +
                    "fd7b02a9fd830091f30301aa002000914a830094e00700f9800000b4620e40f9" +
                    "e00740f9f58c0094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca" +
                    "5000f0b6208e38d464830014f30300aae00740f961830094e00313aa7f800094",
            ),
            patchedFuncMethods = hex(
                "7f2303d5f44fbea9fd7b01a9fd430091f30300aa000440f98efbff97e00313aa" +
                    "fd7b41a9f44fc2a8ff0f5fd67f2303d5f44fbea9fd7b01a9fd430091f30300aa" +
                    "000440f983fbff97e00313aafd7b41a9f44fc2a8ff2303d5d0071eca5000f0b6" +
                    "208e38d4a98100147f2303d5f44fbea9fd7b01a9fd430091f30300aa00028052" +
                    "ae810094300400b010022991f10300aab1b0edf2300ac1da680640f9102000a9" +
                    "0821009129008052090129f81f2003d5fd7b41a9f44fc2a8ff0f5fd6300400b0" +
                    "10022991f10301aab1b0edf2300ac1da080440f9302000a90821009129008052" +
                    "090129f8c0035fd6000440f959fbff17000100b4100040f9f10300aab1b0edf2" +
                    "301ac1da018e40f8b0c3e4f230081fd7c0035fd67f2303d5ffc300d1f44f01a9" +
                    "fd7b02a9fd830091f30301aa000440f94a830094e00700f9800000b4620e40f9" +
                    "e00740f9f58c0094e00740f9fd7b42a9f44f41a9ffc30091ff2303d5d0071eca" +
                    "5000f0b6208e38d464830014f30300aae00740f961830094e00313aa7f800094",
            ),
            origRegisterLsda = ORIG_REGISTER_LSDA,
            patchedRegisterLsda = PATCHED_REGISTER_LSDA,
        ),
    )

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    private fun matchesAt(buf: ByteArray, offset: Int, expected: ByteArray): Boolean {
        if (offset < 0 || offset + expected.size > buf.size) return false
        for (i in expected.indices) {
            if (buf[offset + i] != expected[i]) return false
        }
        return true
    }

    fun patchIfNeeded(binaryFile: File, logger: org.gradle.api.logging.Logger) {
        val raw = binaryFile.readBytes()
        for (layout in LAYOUTS) {
            if (matchesAt(raw, layout.offRegister, layout.patchedRegister) &&
                matchesAt(raw, layout.offFuncMethods, layout.patchedFuncMethods) &&
                matchesAt(raw, layout.offRegisterLsda, layout.patchedRegisterLsda)
            ) {
                logger.lifecycle("reims-graphics (${layout.name}) already includes RgfxSharedEvent deadlock fix.")
                return
            }
        }
        val layout = LAYOUTS.firstOrNull {
            matchesAt(raw, it.offRegister, it.origRegister) &&
                matchesAt(raw, it.offFuncMethods, it.origFuncMethods) &&
                matchesAt(raw, it.offRegisterLsda, it.origRegisterLsda)
        } ?: throw GradleException(
            "reims-graphics layout differs from expected known binaries (${LAYOUTS.joinToString { it.name }}); " +
                "verify whether upstream already merged the RgfxSharedEvent deadlock fix.",
        )

        System.arraycopy(layout.patchedRegister, 0, raw, layout.offRegister, layout.patchedRegister.size)
        System.arraycopy(layout.patchedFuncMethods, 0, raw, layout.offFuncMethods, layout.patchedFuncMethods.size)
        System.arraycopy(layout.patchedRegisterLsda, 0, raw, layout.offRegisterLsda, layout.patchedRegisterLsda.size)

        val signed = signMachOAdhoc(raw, BUNDLE_IDENT)
        binaryFile.writeBytes(signed)
        logger.lifecycle("Patched and ad-hoc signed reims-graphics (${layout.name}, ${signed.size} bytes).")
    }

    private fun signMachOAdhoc(raw: ByteArray, ident: String): ByteArray {
        val hdr = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val magic = hdr.getInt(0)
        if (magic != MH_MAGIC_64) {
            throw GradleException("Expected thin 64-bit Mach-O, got 0x${Integer.toUnsignedString(magic, 16)}")
        }
        val filetype = hdr.getInt(12)
        val ncmds = hdr.getInt(16)
        val sizeofcmds = hdr.getInt(20)
        val execSegFlags = if (filetype == MH_EXECUTE) 1L else 0L

        var off = 32
        var linkeditCmdOff = -1
        var linkeditFileOff = 0L
        var codesigCmdOff = -1
        var codesigDataOff = -1
        var textFileSize = 0L

        for (i in 0 until ncmds) {
            val cmd = hdr.getInt(off)
            val cmdsize = hdr.getInt(off + 4)
            if (cmd == LC_SEGMENT_64) {
                var nameLen = 0
                while (nameLen < 16 && raw[off + 8 + nameLen] != 0.toByte()) nameLen++
                val segname = String(raw, off + 8, nameLen, Charsets.UTF_8)
                val fileoff = hdr.getLong(off + 40)
                val filesize = hdr.getLong(off + 48)
                if (segname == "__TEXT") {
                    textFileSize = filesize
                } else if (segname == "__LINKEDIT") {
                    linkeditCmdOff = off
                    linkeditFileOff = fileoff
                }
            } else if (cmd == LC_CODE_SIGNATURE) {
                codesigCmdOff = off
                codesigDataOff = hdr.getInt(off + 8)
            }
            off += cmdsize
            if (off > 32 + sizeofcmds) break
        }
        if (linkeditCmdOff < 0 || codesigCmdOff < 0 || codesigDataOff <= 0) {
            throw GradleException("Mach-O missing __LINKEDIT or LC_CODE_SIGNATURE")
        }

        val probe = buildSuperblob(raw, codesigDataOff, ident, textFileSize, execSegFlags)
        val paddedSigSize = (probe.size + 15) and -16
        val newLinkeditFilesize = (codesigDataOff.toLong() - linkeditFileOff) + paddedSigSize.toLong()
        val newLinkeditVmsize = (newLinkeditFilesize + PAGE_SIZE - 1) and -(PAGE_SIZE.toLong())

        hdr.putInt(codesigCmdOff + 12, paddedSigSize)
        hdr.putLong(linkeditCmdOff + 32, newLinkeditVmsize)
        hdr.putLong(linkeditCmdOff + 48, newLinkeditFilesize)

        val superblob = buildSuperblob(raw, codesigDataOff, ident, textFileSize, execSegFlags)
        val out = ByteArray(codesigDataOff + paddedSigSize)
        System.arraycopy(raw, 0, out, 0, codesigDataOff)
        System.arraycopy(superblob, 0, out, codesigDataOff, superblob.size)
        return out
    }

    private fun sha256(data: ByteArray, offset: Int = 0, len: Int = data.size): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(data, offset, len)
        return md.digest()
    }

    private fun buildSuperblob(
        raw: ByteArray,
        codeLimit: Int,
        ident: String,
        execSegLimit: Long,
        execSegFlags: Long,
    ): ByteArray {
        val reqBlob = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
            .putInt((0xFADE0C01L).toInt()).putInt(12).putInt(0).array()
        val cmsBlob = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putInt((0xFADE0B01L).toInt()).putInt(8).array()

        val nSpecial = 2
        val nCode = (codeLimit + PAGE_SIZE - 1) / PAGE_SIZE
        val identBytes = ident.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        val cdHeaderSize = 88
        val identOffset = cdHeaderSize
        val hashOffset = identOffset + identBytes.size + nSpecial * 32
        val cdTotalSize = hashOffset + nCode * 32

        val cd = ByteBuffer.allocate(cdTotalSize).order(ByteOrder.BIG_ENDIAN)
        cd.putInt((0xFADE0C02L).toInt())
        cd.putInt(cdTotalSize)
        cd.putInt(0x00020400)
        cd.putInt(0x2)
        cd.putInt(hashOffset)
        cd.putInt(identOffset)
        cd.putInt(nSpecial)
        cd.putInt(nCode)
        cd.putInt(codeLimit)
        cd.put(32.toByte())
        cd.put(2.toByte())
        cd.put(0.toByte())
        cd.put(PAGE_SHIFT.toByte())
        cd.putInt(0)
        cd.putInt(0)
        cd.putInt(0)
        cd.putInt(0)
        cd.putLong(0L)
        cd.putLong(0L)
        cd.putLong(execSegLimit)
        cd.putLong(execSegFlags)
        cd.put(identBytes)
        cd.put(sha256(reqBlob))
        cd.put(ByteArray(32))

        var off = 0
        while (off < codeLimit) {
            val chunk = minOf(PAGE_SIZE, codeLimit - off)
            cd.put(sha256(raw, off, chunk))
            off += PAGE_SIZE
        }
        val cdBlob = cd.array()

        val indexSize = 12 + 3 * 8
        val totalSize = indexSize + cdBlob.size + reqBlob.size + cmsBlob.size
        val sb = ByteBuffer.allocate(totalSize).order(ByteOrder.BIG_ENDIAN)
        sb.putInt((0xFADE0CC0L).toInt())
        sb.putInt(totalSize)
        sb.putInt(3)
        var curOff = indexSize
        sb.putInt(0).putInt(curOff); curOff += cdBlob.size
        sb.putInt(2).putInt(curOff); curOff += reqBlob.size
        sb.putInt(0x10000).putInt(curOff)
        sb.put(cdBlob).put(reqBlob).put(cmsBlob)
        return sb.array()
    }
}
