plugins {
    id("com.android.application") version "8.9.1"
    id("com.google.gms.google-services") version "4.4.2" apply false
}

val localFirebase = providers.gradleProperty("portrait.localFirebase")
    .orElse((!file("google-services.json").isFile).toString()).get().toBooleanStrict()
val useStorage = localFirebase || providers.gradleProperty("portrait.cloudStorage")
    .orElse("false").get().toBooleanStrict()
val databaseEndpoint = if (localFirebase) {
    "https://demo-portraitid-default-rtdb.firebaseio.com"
} else {
    apply(plugin = "com.google.gms.google-services")
    providers.gradleProperty("portrait.databaseUrl").orNull
        ?: error("Set portrait.databaseUrl to the Realtime Database URL from Firebase Console.")
}

android {
    namespace = "com.example.celebrityid"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.portraitid.app"
        minSdk = 28
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"
        testInstrumentationRunner = "com.example.celebrityid.PortraitSmokeTest"
        manifestPlaceholders["localCleartext"] = localFirebase
        buildConfigField("String", "DATABASE_URL", "\"$databaseEndpoint\"")
        buildConfigField("boolean", "LOCAL_FIREBASE", localFirebase.toString())
        buildConfigField("boolean", "USE_FIREBASE_STORAGE", useStorage.toString())
    }

    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.google.firebase:firebase-auth:23.1.0")
    implementation("com.google.firebase:firebase-database:21.0.0")
    implementation("com.google.firebase:firebase-storage:21.0.2")
    implementation("com.google.mlkit:face-detection:16.1.6")
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
}



