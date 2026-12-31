plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// W app/wersja.txt przy każdej zmianie podnieś obie liczby, inaczej Karoo nie zobaczy aktualizacji.
val opis = file("wersja.txt").readText().trim().split(" ")
val numer = opis[0].toInt()
val wersja = opis[1]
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

    // Lista KOM-ów leży osobno, bo Karoo pobiera ją też prosto z repozytorium.
    sourceSets["main"].assets.srcDir("../komy")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation("io.hammerhead:karoo-ext:1.1.9")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}

tasks.register("manifestKaroo") {
    doLast {
        val plik = layout.buildDirectory.file("karoo/manifest.json").get().asFile
        plik.parentFile.mkdirs()
        plik.writeText(
            """
            {
              "label": "Osobisty trener",
              "packageName": "pl.bagatela.trener",
              "latestApkUrl": "https://github.com/$repo/releases/latest/download/trener-zakretow.apk",
              "latestVersion": "$wersja",
              "latestVersionCode": $numer,
              "developer": "Osobisty trener",
              "description": "Ocenia zakręty głosem i kafelkiem, liczy mocne minuty z planu."
            }
            """.trimIndent(),
        )
    }
}
