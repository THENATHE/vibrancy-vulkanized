plugins {
    id("net.fabricmc.fabric-loom") version "1.19.7"
    kotlin("jvm") version "2.4.0"
}

version = property("mod_version") as String
group = "com.thenathe"
base.archivesName = "vibrancy-vulkanized"

repositories {
    mavenCentral()
    maven("https://maven.caffeinemc.net/releases")
    maven("https://maven.terraformersmc.com/releases") {
        content { includeGroup("com.terraformersmc") }
    }
    maven("https://api.modrinth.com/maven") {
        content { includeGroup("maven.modrinth") }
    }
}

loom {
    accessWidenerPath = file("src/main/resources/vibrancy.accesswidener")
}

// Development only, never released: drives a test client and takes screenshots.
val clientqa: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().compileClasspath + sourceSets.main.get().output
}

dependencies {
    minecraft("com.mojang:minecraft:${property("minecraft_version")}")
    implementation("net.fabricmc:fabric-loader:${property("loader_version")}")
    implementation("net.fabricmc.fabric-api:fabric-api:${property("fabric_api_version")}")
    implementation("maven.modrinth:fabric-language-kotlin:${property("fabric_language_kotlin_version")}")
    implementation("net.caffeinemc:sodium-fabric:${property("sodium_version")}")

    // optional, only its config button is used
    compileOnly("com.terraformersmc:modmenu:${property("modmenu_version")}") { isTransitive = false }

    "clientqaImplementation"("net.fabricmc.fabric-api:fabric-client-gametest-api-v1:6.0.25+fae1020b72")

    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    withSourcesJar()
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

kotlin {
    jvmToolchain(25)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
}

tasks.processResources {
    val properties = mapOf("version" to project.version)
    inputs.properties(properties)
    filesMatching("fabric.mod.json") { expand(properties) }
}

tasks.jar {
    from("LICENSE")
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "1G"
}

tasks.register<Jar>("clientqaJar") {
    archiveBaseName = "vibrancy-vulkanized-clientqa"
    archiveVersion = "1"
    destinationDirectory = layout.buildDirectory.dir("qa")
    from(clientqa.output)
}
