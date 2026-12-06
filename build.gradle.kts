buildscript {
    dependencies {
        // AGP 9 has built-in Kotlin; this only pins the Kotlin Gradle plugin version
        // (AGP 9.5 would otherwise use its default KGP 2.2.10).
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
}
