import java.util.Properties

plugins {
    id("com.android.application")
}

// Release signing stays outside Git: copy keystore.properties.example to keystore.properties.
val keystoreProperties = Properties().apply {
    providers.fileContents(rootProject.layout.projectDirectory.file("keystore.properties"))
        .asBytes
        .orNull
        ?.let { load(it.inputStream()) }
}

android {
    namespace = "dev.magicthemer"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.tzii.magicthemer"
        minSdk = 26
        targetSdk = 37
        versionCode = 14
        versionName = "0.10.0-rc.1"
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) create("release") {
            storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
            storePassword = keystoreProperties.getProperty("storePassword")
            keyAlias = keystoreProperties.getProperty("keyAlias")
            keyPassword = keystoreProperties.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            vcsInfo { include = false }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without keystore.properties the release APK is left unsigned.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    // Omit Google's encrypted dependency metadata from distributed artifacts.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.all {
            listOf("magicthemer.corpusDir", "magicthemer.corpusOut", "magicthemer.corpusStrict").forEach { prop ->
                providers.systemProperty(prop).orNull?.let { value -> it.systemProperty(prop, value) }
            }
        }
    }
}

dependencies {
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    testImplementation("junit:junit:4.13.2")
}
