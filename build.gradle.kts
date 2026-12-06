plugins {
    java
}

group = "dev.raoulrondinella"
// The release tag sets the version (v1.2.3 -> 1.2.3); local builds are "dev".
version = (findProperty("gateVersion") as String?) ?: "dev"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    // LibreLogin does not publish its API to a Maven repo: compile against the pinned Modrinth jar (the same one the
    // proxy runs). compileOnly: it does not end up in the plugin jar.
    ivy {
        url = uri("https://cdn.modrinth.com/data/")
        patternLayout { artifact("[organisation]/versions/[revision]/[module].[ext]") }
        metadataSources { artifact() }
        content { includeGroup("hWYRE2rd") }
    }
}

// Floodgate (Bedrock players through Geyser, optional on the proxy): the few API types the gate uses. CI and the
// release compile against the real pinned jar (-PfloodgateJar=<path>, SHA256 checked by the workflow); without it,
// against the stand-ins in src/floodgateStubs (same signatures). Never packaged: at run time Floodgate provides them.
sourceSets {
    create("floodgateStubs")
}
val floodgateApi: FileCollection = (findProperty("floodgateJar") as String?)
    ?.let { files(it) } ?: sourceSets["floodgateStubs"].output

dependencies {
    compileOnly("com.velocitypowered:velocity-api:4.3.1")
    compileOnly("hWYRE2rd:LibreLoginProd-0.25.11:Qp2MdIWT@jar")
    compileOnly(floodgateApi)

    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("com.google.code.gson:gson:2.14.0")
    // the texts (Messages) are rendered in the tests with the same Adventure/MiniMessage the proxy provides
    testImplementation("com.velocitypowered:velocity-api:4.3.1")
    // the LibreLogin API types, for the bridge tests with an in-memory database
    testImplementation("hWYRE2rd:LibreLoginProd-0.25.11:Qp2MdIWT@jar")
    // only to prove that converted hashes verify with the same library LibreLogin uses (BCrypt-2A)
    testImplementation("at.favre.lib:bcrypt:0.10.2")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
    options.compilerArgs.add("-Xlint:all,-processing,-classfile")
}

tasks.processResources {
    val v = project.version.toString()
    inputs.property("version", v)
    filesMatching("velocity-plugin.json") { expand("version" to v) }
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

tasks.jar {
    archiveFileName.set("minecraft-gate-${project.version}.jar")
}
