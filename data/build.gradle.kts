plugins {
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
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
val extractGooglePlayDesktop = tasks.register<Copy>("extractGooglePlayDesktop") {
    from({ zipTree(googlePlayDesktopAar.singleFile) }) { include("classes.jar") }
    into(layout.buildDirectory.dir("generated/googlePlayDesktop"))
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
                implementation(libs.ktor.client.okhttp)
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
