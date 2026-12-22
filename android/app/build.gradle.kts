plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.phillhf.openrisk"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.phillhf.openrisk"
        minSdk = 26
        targetSdk = 35
        // Jeder CI-Lauf bekommt eine höhere Nummer, damit Android das Update annimmt
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        // gleiche Versionsnummer wie OpenRisk selbst (openrisk/__init__.py)
        versionName = Regex("__version__ = \"([^\"]+)\"").find(file("../../openrisk/__init__.py").readText())!!.groupValues[1]
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    signingConfigs {
        // Fester, bewusst nicht geheimer Debug-Schlüssel (nur für Testversionen)
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
            // R8: deutlich flüssigere Oberfläche und kleinere APK
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/assets"))
}

// Länderumrisse (tools/fetch_assets.py) sind die Grundkarte der App
val syncAssets by tasks.registering(Sync::class) {
    from(rootProject.file("../data/geo")) { include("countries.geojson", "gazetteer.json") }
    into(layout.buildDirectory.dir("generated/assets"))
}
tasks.named("preBuild") { dependsOn(syncAssets) }
tasks.configureEach {
    if (name.matches(Regex("(merge|generate|package|lint).*Assets.*"))) dependsOn(syncAssets)
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.work:work-runtime-ktx:2.10.2")
    implementation("org.maplibre.gl:android-sdk:13.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
