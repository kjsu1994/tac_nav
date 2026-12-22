plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}
android {
    namespace = "com.tacnav"
    compileSdk = 35
    ndkVersion = "27.0.12077973"
    defaultConfig {
        applicationId = "com.tacnav"
        minSdk = 29
        targetSdk = 35
        versionCode = 5
        versionName = "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild { cmake { arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON" } }
        val arm64Only = providers.gradleProperty("arm64Only").isPresent
        ndk { abiFilters += if (arm64Only) listOf("arm64-v8a") else listOf("arm64-v8a", "x86_64") }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Reuse debug keystore for dev distribution until an organization keystore is supplied.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    androidResources { noCompress += "pmtiles" }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    testOptions { unitTests.isReturnDefaultValues = true }
    packaging { resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*") }
}
kapt { arguments { arg("room.schemaLocation", "$projectDir/schemas") } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.room:room-ktx:2.7.1")
    kapt("androidx.room:room-compiler:2.7.1")
    implementation("org.maplibre.gl:android-sdk-opengl:13.7.1")
    implementation("mil.nga:mgrs:2.1.3")
    implementation("net.sf.geographiclib:GeographicLib-Java:2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250107")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.04.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}

// The large public maps are reproducible build inputs, prepared via tools/setup_builtin_map.py and tools/build_world_map.py.
tasks.named("preBuild") {
    doFirst {
        for (manifestName in listOf("world-manifest.json", "manifest.json")) {
            val manifest = groovy.json.JsonSlurper().parse(file("src/main/assets/maps/$manifestName")) as Map<*, *>
            val tiles = manifest["tiles"] as Map<*, *>
            val mapFile = file("src/main/assets/maps/${tiles["path"]}")
            check(mapFile.isFile && mapFile.length() == (tiles["bytes"] as Number).toLong()) {
                "Prepare bundled maps first: python tools/setup_builtin_map.py --map all ($manifestName)"
            }
        }
    }
}
