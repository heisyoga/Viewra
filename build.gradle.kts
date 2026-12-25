buildscript {
    dependencies {
        // AGP ships built-in Kotlin; pin the compiler to the stdlib version our dependencies require.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.ksp) apply false
}
