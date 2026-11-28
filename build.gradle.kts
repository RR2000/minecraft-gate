plugins {
    java
}

group = "dev.raoulrondinella"
// La versione la decide il tag della release (v1.2.3 -> 1.2.3), in locale resta "dev".
version = (findProperty("gateVersion") as String?) ?: "dev"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    // LibreLogin non pubblica l'API su un repo Maven: si compila contro il jar di Modrinth, a versione fissa
    // (lo stesso che gira nel proxy). Solo compileOnly: nel jar del plugin non entra.
    ivy {
        url = uri("https://cdn.modrinth.com/data/")
        patternLayout { artifact("[organisation]/versions/[revision]/[module].[ext]") }
        metadataSources { artifact() }
        content { includeGroup("hWYRE2rd") }
    }
}

dependencies {
    compileOnly("com.velocitypowered:velocity-api:4.3.1")
    compileOnly("hWYRE2rd:LibreLoginProd-0.25.11:Qp2MdIWT@jar")

    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("com.google.code.gson:gson:2.14.0")
    // solo per provare che gli hash convertiti li verifica la stessa libreria che usa LibreLogin (BCrypt-2A)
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
