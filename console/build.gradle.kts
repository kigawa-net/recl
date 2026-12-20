import com.varabyte.kobweb.gradle.application.util.configAsKobwebApplication

// Memory Console frontend (docs/adr/0001-console-frontend.md, recl #41).
// JS-only: the static dist is copied into :app resources and served by the JDK HttpServer.
plugins {
    kotlin("multiplatform")
    id("org.jetbrains.compose") version "1.8.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.2.20"
    id("com.varabyte.kobweb.application") version "0.23.3"
}

kotlin {
    configAsKobwebApplication(moduleName = "recl-console", includeServer = false)

    sourceSets {
        getByName("jsMain").dependencies {
            implementation(compose.runtime)
            implementation(compose.html.core)
            implementation("com.varabyte.kobweb:kobweb-core:0.23.3")
            implementation("com.varabyte.kobweb:kobweb-silk:0.23.3")
            implementation("com.varabyte.kobwebx:silk-icons-fa:0.23.3")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
        }
        getByName("jsTest").dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
        }
    }
}

kobweb {
    app {
        index {
            description.set("Read-only console for recl development contexts")
        }
    }
}
