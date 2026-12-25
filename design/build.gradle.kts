plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "build.servera.design"
    compileSdk = 37
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions.unitTests.all {
        val tokens = rootDir.resolve("shared/design-tokens.json")
        it.inputs.file(tokens).withPathSensitivity(PathSensitivity.NONE)
        it.systemProperty("tokens", tokens.path)
    }
}

dependencies {
    api(project(":core"))
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.compose.foundation)
    api(libs.compose.material3)
    api(libs.androidx.core)
    implementation(libs.activity.compose)
    implementation(libs.androidsvg)
    testImplementation(libs.junit)
}
