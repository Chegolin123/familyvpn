plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Адрес API по умолчанию — боевой NL-VPS (nl.nexgate.ru:8443, TLS).
// Для локальной отладки можно переопределить: -PapiBaseUrl=http://10.0.2.2:8093
val apiBaseUrl = (project.findProperty("apiBaseUrl") as String?) ?: "https://nl.nexgate.ru:8443"

android {
    namespace = "ru.nexgate.vpnapp"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.nexgate.vpnapp"
        minSdk = 26
        targetSdk = 35
        versionCode = 10210
        versionName = "1.2.10"

        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        // Самообновление через GitHub Releases (как в alex-system-app / priemka-android)
        buildConfigField("String", "GITHUB_REPO", "\"Chegolin123/familyvpn\"")
        buildConfigField("String", "APK_ASSET", "\"familyvpn.apk\"")

        manifestPlaceholders["usesCleartextTraffic"] = "false"
    }

    buildTypes {
        debug {
            manifestPlaceholders["usesCleartextTraffic"] = "true"
        }
        release {
            isMinifyEnabled = false
            manifestPlaceholders["usesCleartextTraffic"] =
                if (apiBaseUrl.startsWith("http://")) "true" else "false"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":awgtunnel"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // Периодическая проверка непрочитанных сообщений чата в фоне (уведомления).
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    // Шифрованное хранилище секретов устройства (токен/ключ/профиль) — EncryptedSharedPreferences.
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    testImplementation("junit:junit:4.13.2")
}
