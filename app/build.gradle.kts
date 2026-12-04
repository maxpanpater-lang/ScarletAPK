plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android { defaultConfig.manifestPlaceholders["appLabel"] = "Scarlett Studio"; namespace = "de.maxgraue.scarlettrecorder"; compileSdk = 35
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    defaultConfig { applicationId = "de.maxgraue.scarlettrecorder"; minSdk = 29; targetSdk = 35; versionCode = 2; versionName = "0.2.0" }
    buildTypes {
        getByName("debug") {
            if (providers.gradleProperty("scarlettParallelPreview").orNull == "true") {
                applicationIdSuffix = ".preview"
                versionNameSuffix = "-preview"
                manifestPlaceholders["appLabel"] = "Scarlett Studio Preview"
            }
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("de.sciss:jump3r:1.0.5")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
