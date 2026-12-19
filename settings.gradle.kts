rootProject.name = "recl"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

include(":core", ":storage-memory", ":storage-fortis", ":app", ":source-github", ":api-rest", ":mcp", ":dev-mcp", ":index")

val fortisDirProp = providers.gradleProperty("fortis.dir")
val fortisDir = file(fortisDirProp.getOrElse("../fortis"))
// An explicitly set fortis.dir must exist: silently falling back to a memory-only build would
// hide a broken embedded-storage checkout (recl#87).
if (fortisDirProp.isPresent) {
    val hasBuildFile = fortisDir.resolve("build.gradle.kts").exists() || fortisDir.resolve("build.gradle").exists()
    require(fortisDir.isDirectory && hasBuildFile) {
        "fortis.dir was set to '${fortisDirProp.get()}' but '$fortisDir' is not a Fortis checkout " +
            "(missing directory or build script). Clone Fortis there (see gradle/fortis.version) or drop -Pfortis.dir."
    }
}
if (fortisDir.isDirectory) {
    includeBuild(fortisDir)
    include(":storage-fortis-inproc")
    // リモート接続には Fortis の公開 KV API（docs/kv-api-protocol.md、fortis#83）が必要。
    include(":storage-fortis-remote")
}
