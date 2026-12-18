import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun propOrEmpty(name: String): String =
    (localProps.getProperty(name) ?: "").replace("\"", "\\\"")

android {
    namespace = "com.novatask.api"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.novatask.api"
        minSdk = 26
        targetSdk = 35
        versionCode = 23
        versionName = "2.0.10"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "SEED_GEMINI_KEY", "\"${propOrEmpty("NOVATASK_GEMINI_KEY")}\"")
        buildConfigField("String", "SEED_GROQ_KEY", "\"${propOrEmpty("NOVATASK_GROQ_KEY")}\"")
        buildConfigField("String", "SEED_OPENAI_KEY", "\"${propOrEmpty("NOVATASK_OPENAI_KEY")}\"")
        buildConfigField("String", "SEED_ANTHROPIC_KEY", "\"${propOrEmpty("NOVATASK_ANTHROPIC_KEY")}\"")
        buildConfigField("String", "SEED_CUSTOM_KEY", "\"${propOrEmpty("NOVATASK_CUSTOM_KEY")}\"")
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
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
    buildFeatures {
        compose = true
        buildConfig = true
    }
    applicationVariants.all {
        outputs.all {
            val outputImpl = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            outputImpl.outputFileName = "NovaTask.apk"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"))
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.biometric:biometric:1.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    debugImplementation(libs.androidx.ui.tooling)
}
