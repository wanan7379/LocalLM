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
    implementation(if (desktopTarget == "win") compose.desktop.windows_x64 else compose.desktop.currentOs)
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
    archiveFileName.set(if (desktopTarget == "win") "LocalLM-win.jar" else "LocalLM-linux.jar")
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
