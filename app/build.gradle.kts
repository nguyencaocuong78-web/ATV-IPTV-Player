import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreProperties = Properties().apply {
    val propFile = rootProject.file("keystore.properties")
    if (propFile.exists()) {
        propFile.inputStream().use { load(it) }
    }
}

val keystoreFileEnv = System.getenv("KEYSTORE_FILE")
    ?: keystoreProperties.getProperty("storeFile")
    ?: "app/keystore.jks"

val keystoreFileCandidate = listOf(
    rootProject.file(keystoreFileEnv),
    project.file(keystoreFileEnv),
    file(keystoreFileEnv)
).firstOrNull { it.exists() }

val storePasswordVal = System.getenv("KEYSTORE_PASSWORD")
    ?: keystoreProperties.getProperty("storePassword")
    ?: ""
val keyAliasVal = System.getenv("KEY_ALIAS")
    ?: keystoreProperties.getProperty("keyAlias")
    ?: ""
val keyPasswordVal = System.getenv("KEY_PASSWORD")
    ?: keystoreProperties.getProperty("keyPassword")
    ?: ""

android {
    namespace = "com.example.atvplayer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.atvplayer"
        minSdk = 21
        targetSdk = 35
        versionCode = 7
        versionName = "1.6"
    }

    signingConfigs {
        create("release") {
            if (keystoreFileCandidate != null && storePasswordVal.isNotEmpty() && keyAliasVal.isNotEmpty()) {
                storeFile = keystoreFileCandidate
                storePassword = storePasswordVal
                keyAlias = keyAliasVal
                keyPassword = keyPasswordVal.ifEmpty { storePasswordVal }
            }
        }
    }

    buildTypes {
        release {
            val releaseConfig = signingConfigs.getByName("release")
            if (releaseConfig.storeFile != null) {
                signingConfig = releaseConfig
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.tvprovider:tvprovider:1.1.0")
    dependencies {
    implementation("androidx.leanback:leanback:1.0.0")
}

    // Media3 (ExoPlayer + DASH + HLS + SS + OkHttp + DRM)
    val media3Version = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:$media3Version")
    implementation("androidx.media3:media3-datasource-okhttp:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")

    // Coil + OkHttp
    implementation("io.coil-kt:coil:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
