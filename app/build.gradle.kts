plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.services)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.nasrii0133.anla"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "com.nasrii0133.anla"
        minSdk = 24
        targetSdk = 36
        // GATE 12: Production default server gateway aktif (europe-west1 Cloud Functions v2).
        // Yalnızca negatif/acil durum doğrulaması için -PanlaInternalServerGateway=false ile kapatılabilir.
        val enableInternalServerGateway = providers
            .gradleProperty("anlaInternalServerGateway")
            .map { it.equals("true", ignoreCase = true) }
            .getOrElse(true)
        // Dahili GATE 10 tanı ekranı ve butonları normal kullanıcı release derlemelerinde KAPALIDIR.
        // Yalnızca açık -PanlaInternalDiagnostics=true derlemelerinde açılır.
        val enableInternalGatewayDiagnostics = providers
            .gradleProperty("anlaInternalDiagnostics")
            .map { it.equals("true", ignoreCase = true) }
            .getOrElse(false)
        val internalVersionCodeOverride = if (enableInternalGatewayDiagnostics) {
            providers.gradleProperty("anlaInternalVersionCode").orNull?.toIntOrNull()?.takeIf { it >= 13 }
        } else {
            null
        }
        val internalVersionNameOverride = if (enableInternalGatewayDiagnostics) {
            providers.gradleProperty("anlaInternalVersionName").orNull?.takeIf { it.isNotBlank() }
        } else {
            null
        }

        versionCode = internalVersionCodeOverride ?: 13
        versionName = internalVersionNameOverride ?: "1.1.2"

        buildConfigField(
            "boolean",
            "ENABLE_INTERNAL_SERVER_GATEWAY",
            enableInternalServerGateway.toString()
        )
        buildConfigField(
            "boolean",
            "ENABLE_INTERNAL_GATEWAY_DIAGNOSTICS",
            enableInternalGatewayDiagnostics.toString()
        )

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.japanese)
    implementation(libs.androidx.datastore.preferences)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.functions)
    implementation(libs.firebase.appcheck)
    debugImplementation(libs.firebase.appcheck.debug)
    releaseImplementation(libs.firebase.appcheck.playintegrity)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    implementation(libs.pdfbox.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    testImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.room.testing)
    implementation(libs.android.billing.ktx)
}