plugins {
    id("com.android.application")
    id("com.chaquo.python")
}

android {
    namespace = "io.github.phillhf.openrisk"
    compileSdk = 35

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
            // Testversion zum Installieren per APK: mit dem Debug-Schlüssel signiert (kein Play-Store-Schlüssel)
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/assets"))
}

// Das Programm (Python) und die Oberfläche kommen unverändert aus dem Hauptprojekt
val syncPython by tasks.registering(Sync::class) {
    from(rootProject.file("../openrisk")) {
        into("openrisk")
        exclude("**/__pycache__/**", "**/*.pyc")
    }
    into(layout.buildDirectory.dir("generated/python"))
}
val syncAssets by tasks.registering(Sync::class) {
    from(rootProject.file("../web")) { into("web") }
    from(rootProject.file("../tools")) {
        into("tools")
        exclude("**/__pycache__/**", "**/*.pyc")
    }
    // Länder- und Ortsumrisse (tools/fetch_assets.py) als Grundausstattung der Daten
    from(rootProject.file("../data/geo")) {
        into("seed/geo")
        include("countries.geojson", "gazetteer.json")
    }
    into(layout.buildDirectory.dir("generated/assets"))
}
tasks.named("preBuild") { dependsOn(syncPython, syncAssets) }
tasks.configureEach {
    if (name.matches(Regex("merge.*PythonSources"))) dependsOn(syncPython)
    if (name.matches(Regex("(merge|generate|package|lint).*(Assets|Resources|Python).*"))) dependsOn(syncPython, syncAssets)
}

dependencies {
    implementation("androidx.work:work-runtime:2.10.2")
}

chaquopy {
    defaultConfig {
        version = "3.12"
        pip {
            install("-r", rootProject.file("../requirements.txt").absolutePath)
        }
    }
    sourceSets {
        getByName("main") { srcDir(layout.buildDirectory.dir("generated/python")) }
    }
}
