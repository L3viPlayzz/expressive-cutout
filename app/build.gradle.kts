import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
	if (keystorePropertiesFile.exists()) {
		keystorePropertiesFile.inputStream().use { load(it) }
	}
}

android {
    namespace = "com.ekoehler.expressivecutout"
    // The minor level (37.2) is needed for RenderNode.setBackdropRenderEffect
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.nexora.island"
        minSdk = 29
        targetSdk = 36
        versionCode = 22
        versionName = "1.3.0-rc12"
    }

	signingConfigs {
		create("release") {
			val path = System.getenv("KEYSTORE_FILE") ?: keystoreProperties.getProperty("storeFile")

			if (!path.isNullOrBlank()) {
				storeFile = file(path)
				storePassword = System.getenv("KEYSTORE_PASSWORD") ?: keystoreProperties.getProperty("storePassword")
				keyAlias = System.getenv("KEY_ALIAS") ?: keystoreProperties.getProperty("keyAlias")
				keyPassword = System.getenv("KEY_PASSWORD") ?: keystoreProperties.getProperty("keyPassword")
			}
		}
	}

    flavorDimensions += "edition"
    productFlavors {
        create("consumer") {
            dimension = "edition"
            buildConfigField("boolean", "NEXORA_DEV", "false")
            manifestPlaceholders["nexoraTestReceivers"] = "false"
            manifestPlaceholders["nexoraLabel"] = "NEXORA"
            manifestPlaceholders["nexoraOverlayLabel"] = "NEXORA overlay"
            manifestPlaceholders["nexoraNotificationLabel"] = "NEXORA notifications"
        }
        create("developer") {
            dimension = "edition"
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            buildConfigField("boolean", "NEXORA_DEV", "true")
            manifestPlaceholders["nexoraTestReceivers"] = "true"
            manifestPlaceholders["nexoraLabel"] = "NEXORA Dev"
            manifestPlaceholders["nexoraOverlayLabel"] = "NEXORA Dev overlay"
            manifestPlaceholders["nexoraNotificationLabel"] = "NEXORA Dev notifications"
        }
    }

    buildTypes {
		getByName("release") {
			val releaseSigning = signingConfigs.getByName("release")
			if (releaseSigning.storeFile != null) {
				signingConfig = releaseSigning
			}
		}

        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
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

    lint {
        // Existing partial translations use Android's default English resources.
        // Keep this issue visible, without conflating translation coverage with runtime safety.
        warning += "MissingTranslation"
        abortOnError = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.savedstate)
    implementation(libs.androidx.datastore.preferences)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.lottie.compose)
    implementation(libs.haze)

    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.hiddenapibypass)

    testImplementation(libs.junit)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation("junit:junit:4.13.2")
}
