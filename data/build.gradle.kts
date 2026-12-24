import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
}

abstract class ExtractGooglePlayDesktopTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val aarFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val archiveOperations: ArchiveOperations

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    @TaskAction
    fun extract() {
        val dest = outputDir.get().asFile
        fileSystemOperations.delete { delete(dest) }
        fileSystemOperations.copy {
            from(aarFiles.files.map { archiveOperations.zipTree(it) }) { include("classes.jar") }
            into(dest)
        }
    }
}

// gplayapi 4.0.0 is distributed as an AAR (GPL-3.0-or-later).
// Desktop needs its JVM classes, while Android must consume the original AAR.
val googlePlayDesktopAar = configurations.create("googlePlayDesktopAar") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    add(googlePlayDesktopAar.name, "com.auroraoss:gplayapi:4.0.0@aar")
}
val extractGooglePlayDesktop = tasks.register<ExtractGooglePlayDesktopTask>("extractGooglePlayDesktop") {
    aarFiles.from(googlePlayDesktopAar)
    outputDir.set(layout.buildDirectory.dir("generated/googlePlayDesktop"))
}
val googlePlayDesktopJar = files(layout.buildDirectory.file("generated/googlePlayDesktop/classes.jar"))
    .builtBy(extractGooglePlayDesktop)

kotlin {
    jvmToolchain(ProjectConfig.JVM_VERSION)

    android {
        compileSdk { version = release(ProjectConfig.Android.COMPILE_SDK) }
        minSdk = ProjectConfig.Android.MIN_SDK
        namespace = "${ProjectConfig.PACKAGE_NAME}.data"
    }

    jvm("desktop")

    sourceSets {
        val jvmMain = create("jvmMain") {
            dependsOn(commonMain.get())
            dependencies {
                implementation(libs.jbcrypt)
                implementation(libs.ktor.client.okhttp)
            }
        }
        commonMain.dependencies {
            implementation(projects.domain)
            implementation(libs.koin.core)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.cio)
        }
        androidMain {
            dependsOn(jvmMain)
            dependencies {
                implementation(libs.google.play.api)
                implementation(libs.androidx.datastore.preferences)
                implementation(libs.hiddenapibypass)
                implementation(libs.dhizuku.api)
                implementation(libs.rikka.shizuku.api)
                implementation(libs.rikka.shizuku.provider)
            }
        }
        named("desktopMain") {
            dependsOn(jvmMain)
            dependencies {
                implementation(googlePlayDesktopJar)
                implementation(libs.google.play.okhttp)
                implementation(libs.google.play.protobuf)
            }
        }
        named("desktopTest").dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
    }
}
