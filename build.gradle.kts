plugins {
    id("java")
    kotlin("jvm") version "2.3.0"
    id("org.jetbrains.intellij.platform") version "2.10.2"
}

group = "dev.buntools"
// CI passes the release tag's version: ./gradlew buildPlugin -PpluginVersion=1.2.3
version = providers.gradleProperty("pluginVersion").getOrElse("0.1.0")

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        // Develop and sandbox against WebStorm; the plugin itself only needs the
        // platform module, so it also loads in IntelliJ IDEA, PyCharm, etc.
        // -PlocalIde=<path to an installed IDE> builds against it instead of downloading.
        val localIde = providers.gradleProperty("localIde").orNull
        if (localIde != null) local(localIde) else webstorm("2025.2")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

intellijPlatform {
    pluginConfiguration {
        name = "Bun Tools"
        ideaVersion {
            sinceBuild = "252"
            untilBuild = provider { null }
        }
    }
    // No custom settings entries to index; skips a slow task.
    buildSearchableOptions = false
}
