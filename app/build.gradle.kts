import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("androidx.room")
}

val signingOverride = providers.environmentVariable("ATTENDANCE_RELEASE_SIGNING_FILE").orNull
val releaseSigningFile = rootProject.file(signingOverride ?: ".release-signing/signing.properties")
val releaseSigningProperties = if (signingOverride != null || releaseSigningFile.exists()) {
    require(releaseSigningFile.isFile) { "The local release signing configuration file is missing." }
    Properties().apply { releaseSigningFile.inputStream().use { load(it) } }
} else {
    null
}

fun Properties.requiredSigningProperty(name: String): String =
    requireNotNull(getProperty(name)?.takeIf { it.isNotBlank() }) {
        "The local release signing configuration requires '$name'."
    }

android {
    namespace = "com.asrith.attendance"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.asrith.attendance"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    val localReleaseSigning = releaseSigningProperties?.let { properties ->
        signingConfigs.create("localRelease") {
            storeFile = releaseSigningFile.parentFile.resolve(properties.requiredSigningProperty("storeFile"))
            storeType = properties.getProperty("storeType", "PKCS12")
            storePassword = properties.requiredSigningProperty("storePassword")
            keyAlias = properties.requiredSigningProperty("keyAlias")
            keyPassword = properties.requiredSigningProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = false
            if (localReleaseSigning != null) signingConfig = localReleaseSigning
        }
    }
    buildFeatures { compose = true }
    // Run the same Room integration suite on a device or on a developer machine.
    sourceSets.getByName("test").java.srcDir("src/androidTest/java")
    sourceSets.getByName("test").resources.srcDir("schemas")
    testOptions.unitTests.isIncludeAndroidResources = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}
room { schemaDirectory("$projectDir/schemas") }
dependencies {
    implementation(project(":domain"))
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("androidx.work:work-runtime:2.10.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    ksp("androidx.room:room-compiler:2.7.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
