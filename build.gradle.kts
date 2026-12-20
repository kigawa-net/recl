plugins {
    kotlin("jvm") version "2.2.20" apply false
    // :console (JS) uses the multiplatform plugin; declared here so the version is managed once.
    kotlin("multiplatform") version "2.2.20" apply false
}

allprojects {
    group = "net.kigawa.recl"
    version = "0.1.0-SNAPSHOT"
}

subprojects {
    repositories {
        mavenCentral()
        google()
        // Kobweb/Compose artifacts for :console (docs/adr/0001-console-frontend.md).
        maven("https://us-central1-maven.pkg.dev/varabyte-repos/public")
    }
}
