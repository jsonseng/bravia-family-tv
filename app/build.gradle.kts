import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}
android {
    namespace = "com.braviafamily.tv"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.braviafamily.tv"
        minSdk = 28
        targetSdk = 34
        versionCode = 7
        versionName = "1.5.0"
    }
    buildFeatures { compose = true }
    // Personal builds must keep the installed certificate. Custom signing is explicitly opt-in.
    val customSigning = providers.gradleProperty("customSigning").orNull == "true"
    if (customSigning) {
        val props = Properties().apply {
            rootProject.file("signing.properties").inputStream().use { load(it) }
        }
        signingConfigs.create("custom") {
            storeFile = rootProject.file(props.getProperty("storeFile"))
            storePassword = props.getProperty("storePassword")
            keyAlias = props.getProperty("keyAlias")
            keyPassword = props.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (customSigning) "custom" else "debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        // Avoid rebuilding unchanged poster subtrees on every D-pad focus change.
        freeCompilerArgs += listOf("-P", "plugin:androidx.compose.compiler.plugins.kotlin:strongSkipping=true")
    }
    lint {
        abortOnError = true
        // Keep upgrade suggestions visible as notes while the Sony build targets API 34.
        informational += "GradleDependency"
    }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.material3)
    implementation(libs.tv.material)
    implementation(libs.tv.foundation)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.coroutines)
    implementation(libs.okhttp)
    implementation(libs.coil)
    implementation(libs.nanohttpd)
    implementation(libs.zxing)
    implementation(libs.gson)
    implementation(libs.bundles.player)
    testImplementation(libs.junit)
    testImplementation(libs.sqlite.jdbc)

}
