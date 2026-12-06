rootProject.name = "recl"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

include(":core", ":storage-memory", ":storage-fortis", ":app", ":source-github", ":api-rest", ":mcp", ":dev-mcp", ":index")

val fortisDir = file(providers.gradleProperty("fortis.dir").getOrElse("../fortis"))
if (fortisDir.isDirectory) {
    includeBuild(fortisDir)
    include(":storage-fortis-inproc")
    // リモート接続には Fortis の公開 KV API（docs/kv-api-protocol.md、fortis#83）が必要。
    include(":storage-fortis-remote")
}
