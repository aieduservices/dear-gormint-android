import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing: CI passes the upload key via environment variables; local builds may use a
// git-ignored keystore.properties per flavor (keystore-<flavor>.properties) or the shared one.
fun keystoreProps(flavor: String): Properties = Properties().apply {
    val f = listOf("keystore-$flavor.properties", "keystore.properties").map { rootProject.file(it) }.firstOrNull { it.exists() }
    f?.inputStream()?.use { load(it) }
}

fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

// The API endpoint is deployment configuration, never committed: CI passes it from a protected
// secret (API_BASE); locally set API_BASE, -PapiBase=..., or apiBase=... in git-ignored local.properties.
// Empty = backend features off (fine for development). Release builds refuse to build without it.
val apiBase: String = env("API_BASE")
    ?: (findProperty("apiBase") as String?)?.takeIf { it.isNotBlank() }
    ?: Properties().apply {
        val f = rootProject.file("local.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }.getProperty("apiBase")?.takeIf { it.isNotBlank() }
    ?: ""

// AdMob IDs per app. Until real IDs are set (env ADMOB_APP_ID_<FLAVOR> / ADMOB_BANNER_<FLAVOR>), debug builds use
// Google's test IDs and release builds show no ads at all.
val admobTestAppId = "ca-app-pub-3940256099942544~3347511713"
val admobTestBanner = "ca-app-pub-3940256099942544/9214589741"

// CI sets VERSION_CODE (monotonic) and VERSION_NAME; local builds use the defaults below.
val baseVersionCode = 15
val ciVersionCode = env("VERSION_CODE")?.toIntOrNull()
val ciVersionName = env("VERSION_NAME")

android {
    namespace = "com.app.deargovernment"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        targetSdk = 36
        versionCode = ciVersionCode ?: baseVersionCode
        versionName = ciVersionName ?: "1.11.0"
        buildConfigField("String", "API_BASE", "\"$apiBase\"")
    }

    flavorDimensions += "brand"
    productFlavors {
        create("deargovernment") {
            dimension = "brand"
            applicationId = "com.app.deargovernment"
            resValue("string", "app_name", "Dear Government")
            admob("DEARGOVERNMENT")
        }
        create("deargormint") {
            dimension = "brand"
            applicationId = "com.app.deargormint"
            resValue("string", "app_name", "Dear Gormint")
            admob("DEARGORMINT")
        }
    }

    signingConfigs {
        for (flavor in listOf("deargovernment", "deargormint")) {
            create(flavor) {
                val prefix = "UPLOAD_${flavor.uppercase()}_"
                val ciStore = env("${prefix}STORE_FILE")
                if (ciStore != null) {
                    storeFile = file(ciStore)
                    storePassword = env("${prefix}STORE_PASSWORD")
                    keyAlias = env("${prefix}KEY_ALIAS")
                    keyPassword = env("${prefix}KEY_PASSWORD")
                } else {
                    val p = keystoreProps(flavor)
                    if (p.isNotEmpty()) {
                        storeFile = rootProject.file(p.getProperty("storeFile"))
                        storePassword = p.getProperty("storePassword")
                        keyAlias = p.getProperty("keyAlias")
                        keyPassword = p.getProperty("keyPassword")
                    }
                }
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "ADS_DEBUG", "true")
        }
        release {
            buildConfigField("boolean", "ADS_DEBUG", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    productFlavors.all {
        val sc = signingConfigs.getByName(name)
        signingConfig = if (sc.storeFile != null) sc else signingConfigs.getByName("debug")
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
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    packaging {
        resources {
            excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1")
        }
    }
}

fun com.android.build.api.dsl.ProductFlavor.admob(key: String) {
    val appId = env("ADMOB_APP_ID_$key")
    val banner = env("ADMOB_BANNER_$key")
    manifestPlaceholders["admobAppId"] = appId ?: admobTestAppId
    buildConfigField("String", "ADMOB_BANNER", "\"${banner ?: admobTestBanner}\"")
    buildConfigField("boolean", "ADMOB_LIVE", (appId != null && banner != null).toString())
}

dependencies {
    // Small banner above the bottom navigation on Home (see ui/AdBanner.kt).
    implementation("com.google.android.gms:play-services-ads:23.6.0")
    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    // Google sign-in for the feed tab: the phone's own account picker, handed to the page as an ID token.
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    // Background check for updates on followed posts (2.9.x: the last line that builds with Kotlin 1.9).
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

tasks.configureEach {
    if ((name.startsWith("bundle") || name.startsWith("assemble")) && name.endsWith("Release")) {
        doFirst {
            if (apiBase.isBlank()) throw GradleException("API_BASE is not set; refusing to build a release that cannot reach the backend.")
        }
    }
}
