plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

val desktopTarget = (findProperty("desktopTarget") as String?) ?: "linux"

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(
        when (desktopTarget) {
            "win" -> compose.desktop.windows_x64
            "linux-x64" -> compose.desktop.linux_x64
            "linux-arm64" -> compose.desktop.linux_arm64
            "macos-arm64" -> compose.desktop.macos_arm64
            "macos-x64" -> compose.desktop.macos_x64
            else -> compose.desktop.currentOs
        }
    )
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(compose.ui)
    implementation(compose.runtime)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")
    implementation("org.jsoup:jsoup:1.18.1")
}

tasks.withType<JavaExec>().configureEach {
    systemProperty("locallm.home", project.projectDir.parentFile.absolutePath)
}

val fatJar by tasks.registering(Jar::class) {
    archiveFileName.set(
        when (desktopTarget) {
            "win" -> "LocalLM-win.jar"
            "linux-x64" -> "LocalLM-linux-x64.jar"
            "linux-arm64" -> "LocalLM-linux-arm64.jar"
            "macos-arm64" -> "LocalLM-macos-arm64.jar"
            "macos-x64" -> "LocalLM-macos-x64.jar"
            else -> "LocalLM-linux.jar"
        }
    )
    manifest { attributes["Main-Class"] = "io.locallm.desktop.MainKt" }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({
        configurations.runtimeClasspath.get()
            .filter { it.name.endsWith(".jar") }
            .map { zipTree(it) }
    })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/versions/9/module-info.class")
}

compose.desktop {
    application {
        mainClass = "io.locallm.desktop.MainKt"
    }
}
