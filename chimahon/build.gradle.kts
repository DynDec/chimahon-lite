plugins {
    id("mihon.library")
    id("mihon.library.compose")
    kotlin("android")
    kotlin("plugin.serialization")
}

android {
    namespace = "mihon.chimahon"
    ndkVersion = "29.0.14206865"
    buildFeatures { buildConfig = true }

    defaultConfig {
        externalNativeBuild {
            cmake { targets += listOf("dictionary_core", "word_audio_jni") }
        }
        consumerProguardFiles("consumer-rules.pro")

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

}

dependencies {
    implementation(libs.okhttp.core)
    implementation(libs.image.decoder)
    implementation(androidx.corektx)
    implementation(platform(kotlinx.coroutines.bom))
    implementation(kotlinx.coroutines.core)
    implementation(kotlinx.serialization.protobuf)
    implementation(kotlinx.serialization.json)
    
    // Compose
    implementation(compose.foundation)
    implementation(compose.material3.core)

    implementation(platform(libs.coil.bom))
    implementation(libs.bundles.coil)
    implementation(libs.jsoup)

    // Dependency injection
    implementation(libs.injekt)
    
    // Mihon core
    implementation(projects.core.common)
    implementation(libs.unifile)

    testImplementation(libs.bundles.test)
    testImplementation(kotlinx.coroutines.test)
    testRuntimeOnly(libs.junit.platform.launcher)
}
