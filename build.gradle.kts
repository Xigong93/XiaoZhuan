import org.gradle.kotlin.dsl.support.zipTo
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.*
import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
    id("com.github.johnrengelman.shadow") version "8.1.1"
}

val appVersion = AppVersion(1, 2, 0)

@Suppress("SpellCheckingInspection")
val packageId = "com.xigong.xiaozhuan"

val appName = "小篆传包"

@Suppress("SpellCheckingInspection")
val appNameEn = "XiaoZhuan"

println("当前版本:v${appVersion.versionName} (${appVersion.versionCode})")

repositories {
//    maven("https://maven.aliyun.com/repository/public")
    google()
    mavenCentral()
    maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
}

val cliLibraries by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = false
}
configurations.implementation { extendsFrom(cliLibraries) }
val cliRuntimeClasspath by configurations.creating {
    isCanBeConsumed = false
    extendsFrom(cliLibraries)
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
    }
}

dependencies {
    cliLibraries(kotlin("stdlib"))
    cliLibraries("com.squareup.okio:okio:3.7.0")
    cliLibraries("com.squareup.okhttp3:okhttp:4.10.0")
    cliLibraries("com.squareup.okhttp3:logging-interceptor:4.10.0")
    cliLibraries("com.squareup.moshi:moshi-kotlin:1.12.0")
    cliLibraries("com.squareup.retrofit2:retrofit:2.11.0")
    cliLibraries("com.squareup.retrofit2:converter-moshi:2.11.0")
    cliLibraries("org.json:json:20210307")
    cliLibraries("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.0")
    cliLibraries("net.dongliu:apk-parser:2.6.10")

    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.0")
    implementation("org.jetbrains.androidx.navigation:navigation-compose:2.8.0-alpha10")
    // Enables FileKit without Compose dependencies
    implementation("io.github.vinceglb:filekit-core:0.6.2")

    // Enables FileKit with Composable utilities
    implementation("io.github.vinceglb:filekit-compose:0.6.2")

}

tasks.register<JavaExec>("runCli") {
    group = "application"
    description = "Upload APKs to application markets without opening the desktop UI"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.xigong.xiaozhuan.cli.CliMainKt")
    jvmArgs("-Djava.awt.headless=true")
}

// 小米应用市场
dependencies {
    cliLibraries("com.google.code.gson:gson:2.8.6")
//    implementation("net.sf.json-lib:json-lib:2.2.3")
    cliLibraries("commons-codec:commons-codec:1.4")
    cliLibraries("org.bouncycastle:bcprov-jdk15on:1.62")
}

tasks.register<ShadowJar>("packageCli") {
    group = "distribution"
    description = "Build a standalone CLI JAR with its runtime dependencies"
    archiveFileName.set("xiaozhuan-cli-${appVersion.versionName}.jar")
    destinationDirectory.set(layout.buildDirectory.dir("libs"))
    configurations = listOf(cliRuntimeClasspath)
    from(sourceSets["main"].output) {
        exclude("Main*.class", "com/xigong/xiaozhuan/page/**", "com/xigong/xiaozhuan/widget/**")
        exclude("com/xigong/xiaozhuan/style/**", "com/xigong/xiaozhuan/channel/TaskLauncher*.class")
    }
    manifest {
        attributes("Main-Class" to "com.xigong.xiaozhuan.cli.CliMainKt", "Multi-Release" to "true")
    }
    mergeServiceFiles()
    exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "META-INF/INDEX.LIST")
    exclude("module-info.class", "META-INF/versions/**/module-info.class")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}


compose.desktop {
    application {
        mainClass = "Main"
        buildTypes {
            release {
                proguard {
                    isEnabled.set(false)
                    optimize.set(true)
                    obfuscate.set(false)
                    configurationFiles.from("./proguard/app.pro")
                }
            }
        }
        nativeDistributions {
            // 这么写，是因为在Mac上，如果存在AppImage类型会报错
            if (isWindows()) {
                targetFormats(TargetFormat.AppImage)
            } else if (System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) {
                targetFormats(TargetFormat.Dmg)
            } else {
                targetFormats(TargetFormat.Deb)
            }
            outputBaseDir.set(project.buildDir.resolve("packages"))
//            includeAllModules = true
            modules("java.instrument", "java.naming", "java.sql", "jdk.unsupported")
            packageName = appName
            packageVersion = appVersion.versionName
            description = "一键上传Apk到多个应用市场，开源，免费"
            copyright = "© 2024 Xigong"
            vendor = "Xigong"

            windows {
                // 生成桌面快捷方式
                shortcut = true
                // 设置图标
                iconFile.set(project.file("launcher/icon.ico"))

                upgradeUuid = "c5dd9f2e-9e6b-4899-867e-a980924c8962"
                // 自定义安装目录的名称，不设置的话，会使用中文
                installationPath = "./XiaoZhuan"
            }
            macOS {
                bundleID = packageId
                iconFile.set(project.file("launcher/icon.icns"))
                installationPath = "./XiaoZhuan"
            }
        }
    }
}


tasks.named("processResources") {
    doLast {
        val dir = outputs.files.first()
        val file = File(dir, "BuildConfig.json")
        val tasks = gradle.taskGraph.allTasks
        val release = tasks.any { it.name.startsWith("package") }
        writeBuildConfig(file, release)
    }
}

tasks.register("packageWindows") {
    group = "compose desktop"
    dependsOn("clean", "packageReleaseAppImage")
    doLast {
        val packageDir = project.buildDir.resolve("packages")
        val dir = project.buildDir.resolve("packages/main-release/app")
        val appDir = checkNotNull(dir.listFiles()).first()
        val packageFile = File(packageDir, "${appNameEn}-v${appVersion.versionName}-Windows.zip")
        zipTo(packageFile, appDir)
        print("The distribution is written to ${packageFile.absolutePath}")
    }
}

tasks.register("packageMac") {
    group = "compose desktop"
    dependsOn("clean", "packageReleaseDmg")
    doLast {
        val packageDir = project.buildDir.resolve("packages")
        val dir = project.buildDir.resolve("packages/main-release/dmg")
        val dmgFile = checkNotNull(dir.listFiles()).first()
        val packageFile = File(packageDir, "${appNameEn}-v${appVersion.versionName}-Mac.dmg")
        dmgFile.copyTo(packageFile, true)
        print("The distribution is written to ${packageFile.absolutePath}")
    }
}


/**
 * 生成BuildConfig配置文件
 */
fun writeBuildConfig(file: File, release: Boolean) {
    val type = if (release) "release" else "debug"
    println("Write $type BuildConfig.json to  ${file.absolutePath}")
    val name = if (release) appName else "${appName}(测试)"
    val buildConfig = BuildConfig(
        versionCode = appVersion.versionCode.toLong(),
        versionName = appVersion.versionName,
        packageId = packageId,
        appName = name,
        release = release
    )
    file.writeText(buildConfig.toJson())
}

/**
 * 当前系统是不是windows
 */
fun isWindows(): Boolean {
    return System.getProperty("os.name")
        .lowercase(Locale.getDefault())
        .contains("win")
}
