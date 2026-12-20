plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Przy każdej zmianie podnieś obie liczby, inaczej Karoo nie zobaczy aktualizacji.
val numer = 2
val wersja = "1.1"
val repo = System.getenv("GITHUB_REPOSITORY") ?: "brak/trener-zakretow"

android {
    namespace = "pl.bagatela.trener"
    compileSdk = 34

    defaultConfig {
        applicationId = "pl.bagatela.trener"
        minSdk = 26
        targetSdk = 34
        versionCode = numer
        versionName = wersja
        resValue("string", "manifest_url", "https://github.com/$repo/releases/latest/download/manifest.json")
    }

    signingConfigs {
        create("stale") {
            storeFile = rootProject.file("signing/trener.jks")
            storePassword = "trener-zakretow"
            keyAlias = "trener"
            keyPassword = "trener-zakretow"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("stale")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false }
}

dependencies {
    implementation("io.hammerhead:karoo-ext:1.1.9")
    testImplementation("junit:junit:4.13.2")
}

tasks.register("manifestKaroo") {
    doLast {
        val plik = layout.buildDirectory.file("karoo/manifest.json").get().asFile
        plik.parentFile.mkdirs()
        plik.writeText(
            """
            {
              "label": "Trener zakrętów",
              "packageName": "pl.bagatela.trener",
              "latestApkUrl": "https://github.com/$repo/releases/latest/download/trener-zakretow.apk",
              "latestVersion": "$wersja",
              "latestVersionCode": $numer,
              "developer": "Trener zakrętów",
              "description": "Ocenia głosem każdy zakręt zaraz po jego przejechaniu."
            }
            """.trimIndent(),
        )
    }
}
