plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/** Anahtarlar koda yazılmaz: CI'da GitHub Secrets -> ortam değişkeni, yerelde ~/.gradle/gradle.properties. */
fun secret(name: String): String {
    val value = providers.environmentVariable(name).orElse(providers.gradleProperty(name)).getOrElse("").trim()
    require(value.all { it.isLetterOrDigit() || it in "-_." }) { "$name geçersiz karakter içeriyor" }
    return "\"$value\""
}

android {
    namespace = "com.klinikkanit.app"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.klinikkanit.app"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.environmentVariable("GITHUB_RUN_NUMBER").map { it.toInt() }.getOrElse(1)
        versionName = "1.0.$versionCode"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "NCBI_API_KEY", secret("NCBI_API_KEY"))
        buildConfigField("String", "OPENALEX_API_KEY", secret("OPENALEX_API_KEY"))
        // Çeviri kütüphanesi her işlemci türü için ayrı dosya taşır; x86_64 yalnızca emülatör testinde eklenir (-Pemulator).
        ndk.abiFilters += if (providers.gradleProperty("emulator").isPresent) listOf("x86_64") else listOf("arm64-v8a", "armeabi-v7a")
    }

    signingConfigs {
        // Sabit debug imzası: yeni APK eskisinin üzerine, kaldırmadan kurulabilsin.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    // Sıkıştırılmış .so: indirilen APK yarı yarıya küçülür.
    packaging.jniLibs.useLegacyPackaging = true

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Çıkarım kuralları hem JVM'de hem gerçek Android'de (farklı regex motoru) sınanır.
    sourceSets {
        listOf("test", "androidTest").forEach { getByName(it).kotlin.directories.add("src/sharedTest/java") }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric'in Android dosyaları da aynadan iner.
        unitTests.all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2") }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.mlkit.translate)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.compose.ui.test.junit4)
}
