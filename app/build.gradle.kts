plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(21) }

application { mainClass.set("net.kigawa.recl.app.MainKt") }

val fortisInproc = findProject(":storage-fortis-inproc")
val fortisRemote = findProject(":storage-fortis-remote")
// Memory Console static dist (docs/adr/0001-console-frontend.md): packaged under /console.
val consoleDist = findProject(":console")?.layout?.buildDirectory?.dir("dist/js/productionExecutable")

dependencies {
    implementation(project(":core"))
    implementation(project(":mcp"))
    implementation(project(":storage-memory"))
    fortisInproc?.let { implementation(it) }
    fortisRemote?.let { implementation(it) }
    implementation("com.nimbusds:nimbus-jose-jwt:10.9.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    systemProperty("recl.test.fortisIncluded", fortisInproc != null || fortisRemote != null)
}

tasks.processResources {
    if (consoleDist != null) {
        dependsOn(":console:build")
        from(consoleDist) { into("console") }
        // Kobweb places index.html under public/; serve it at /console/ directly.
        from(consoleDist.map { it.dir("public") }) { into("console") }
    }
}
