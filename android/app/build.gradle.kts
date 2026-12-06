import org.gradle.api.tasks.Copy

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val repositoryRoot = rootProject.projectDir.parentFile
val generatedZapretAssets = layout.buildDirectory.dir("generated/zapretAssets")

android {
    namespace = "com.greeeatt.zapretandroid"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.greeeatt.zapretandroid"
        minSdk = 29
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0-noroot"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = true
        }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        jniLibs {
            // tpws is an Android PIE executable stored beside the native Hev library.
            useLegacyPackaging = true
        }
    }

    sourceSets["main"].assets.srcDir(generatedZapretAssets)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}

tasks.register<Copy>("copyOriginalZapretAssets") {
    from(repositoryRoot) {
        include("general*.bat")
        include("service.bat")
        include("lua/**")
        include("bin/*.bin")
        include("lists/**")
        include("utils/**")
        include(".service/**")
        include("LICENSE.txt")
        include("android/NOTICE_*")
        include("android/THIRD_PARTY_NOTICES.md")
    }
    into(generatedZapretAssets)
}

tasks.named("preBuild").configure {
    dependsOn("copyOriginalZapretAssets")
}
