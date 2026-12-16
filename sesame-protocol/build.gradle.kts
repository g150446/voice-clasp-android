import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Copy of the ble-lock-relay protocol module (github.com/g150446/ble-lock-relay, protocol/): signing and checking
// of commands to the SESAME relay. Kept identical to the original; change it there first.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
