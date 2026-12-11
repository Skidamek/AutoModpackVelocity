import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar.Companion.shadowJar

plugins {
    java
    id("com.gradleup.shadow") version "9.4.1"
    id("xyz.jpenilla.run-velocity") version "3.0.2"
}

repositories {
    mavenCentral()
    maven("https://skidamek.github.io/maven/") {
        name = "Skidamek"
        content { includeGroup("pl.skidam") }
    }

    // PaperMC Maven (https://docs.papermc.io/velocity/dev/creating-your-first-plugin/#setting-up-the-dependency)
    exclusiveContent {
        forRepository {
            maven {
                name = "PaperMC"
                url = uri("https://repo.papermc.io/repository/maven-public/")
            }
        }
        filter {
            includeGroup("com.velocitypowered")
        }
    }
}

val pinnedVelocityVersion = "4.3.1"
val pinnedVelocityBuild = 45
val mcholepunchVersion = "0.2.0"

val downloadVelocityBuild = tasks.register<DownloadVelocityBuild>("downloadVelocityBuild") {
    velocityVersion.set(pinnedVelocityVersion)
    velocityBuild.set(pinnedVelocityBuild)
    outputFile.set(layout.buildDirectory.file("velocity/$pinnedVelocityVersion/$pinnedVelocityBuild/velocity.jar"))
}

dependencies {
    // Velocity
    compileOnly("com.velocitypowered:velocity-api:$pinnedVelocityVersion")
    annotationProcessor("com.velocitypowered:velocity-api:$pinnedVelocityVersion")
    compileOnly(files(downloadVelocityBuild.flatMap { it.outputFile }))

    // bStats
    implementation("org.bstats:bstats-velocity:3.2.1")

    // Netty, Gson and log4j come from Velocity
    compileOnly("io.netty:netty-transport:4.2.10.Final")
    implementation("pl.skidam:mcholepunch-core:$mcholepunchVersion") { isTransitive = false }
    implementation("pl.skidam:mcholepunch-server-netty:$mcholepunchVersion") { isTransitive = false }
    implementation("pl.skidam:toml-edit:0.4.1")

    testImplementation(files(downloadVelocityBuild.flatMap { it.outputFile }))
    testImplementation(platform("org.junit:junit-bom:5.12.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

// Velocity 4 ships Java 25 classes; emit Java 21 bytecode so Velocity 3.5 still loads the plugin.
java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
    disableAutoTargetJvm()
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
}

tasks {
    build {
        dependsOn(shadowJar)
    }

    shadowJar {
        // Relocate bundled dependencies to avoid conflicts with other plugins
        // that might shade the same library. Replace with your group ID.
        val libs = project.group.toString() + "." + project.property("id") + ".libs"
        relocate("org.bstats", "$libs.bstats")
        relocate("pl.skidam.mcholepunch", "$libs.mcholepunch")
        relocate("pl.skidam.tomledit", "$libs.tomledit")

        // Strip unnecessary files from the shadow jar
        minimize()

        // Makes this the primary jar instead of adding "-all"
        archiveClassifier.set("")
    }

    runVelocity {
        // Configure the Velocity version for our task.
        // This is the only required configuration besides applying the plugin.
        // Your plugin's jar (or shadowJar if present) will be used automatically.
        velocityVersion(pinnedVelocityVersion)
        build(pinnedVelocityBuild)

        downloadPlugins {
            modrinth("loginphaseproxy", "1.0.0")
        }
    }
}

val templateSource = file("src/main/templates")
val templateDest = layout.buildDirectory.dir("generated/sources/templates")
val generateTemplates = tasks.register<Copy>("generateTemplates") {
    val props = mapOf(
        "name" to project.name,
        "description" to project.description,
        "id" to project.property("id"),
        "version" to project.version,
    )
    inputs.properties(props)

    from(templateSource)
    into(templateDest)
    expand(props)
}

sourceSets.main.configure { java.srcDir(generateTemplates.map { it.outputs }) }

tasks.compileJava {
    dependsOn(generateTemplates)
}
