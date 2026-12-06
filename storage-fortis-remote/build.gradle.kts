plugins {
    kotlin("jvm")
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":core"))
    implementation(project(":storage-fortis"))
    implementation("fortis:raft")
    // MemoryMvccStorageEngine など、raft が implementation で隠している依存も直接使う
    implementation("fortis:storage-engine")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")

    testImplementation(testFixtures(project(":core")))
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.12.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // テスト専用: クライアント/サーバ証明書をその場で作る
    testImplementation("org.bouncycastle:bcpkix-jdk18on:1.86")
    testImplementation("org.bouncycastle:bcprov-jdk18on:1.86")
}

tasks.test { useJUnitPlatform() }
