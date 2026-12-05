plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.tvphotos"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.tvphotos"
        // Fire TV Stick 4K (1st gen) runs Fire OS 6 = Android 7.1 = API 25.
        minSdk = 25
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")

        // Default sign-in return page: the GitHub Pages site of the repository being built
        // (e.g. owner/tv-photos -> https://owner.github.io/tv-photos/callback.html).
        val repo = System.getenv("GITHUB_REPOSITORY")?.takeIf { it.contains('/') }
        val defaultRedirect = repo?.let {
            val (owner, name) = it.split('/', limit = 2)
            "https://${owner.lowercase()}.github.io/$name/callback.html"
        } ?: ""
        buildConfigField("String", "DEFAULT_REDIRECT_URI", "\"$defaultRedirect\"")
    }

    signingConfigs {
        create("release") {
            // A fixed key so each new build installs over the previous one.
            storeFile = file("tvphotos.keystore")
            storePassword = "tvphotos"
            keyAlias = "tvphotos"
            keyPassword = "tvphotos"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("com.github.bumptech.glide:glide:4.16.0")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
