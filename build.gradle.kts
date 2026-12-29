import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.api.publish.maven.MavenPublication
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    kotlin("jvm") version "2.3.0"
    id("com.gradleup.shadow") version "9.3.0"
    jacoco
    `maven-publish`
}

group = "ru.ruscrafting"
version = providers.gradleProperty("pluginVersion").get()
description = "Standalone Origin world content plugin for RusCrafting"

jacoco {
    toolVersion = "0.8.15"
}

allprojects {
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

kotlin {
    jvmToolchain(25)
}

val integrationTestSourceSet = sourceSets.create("integrationTest") {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
kotlin.target.compilations.getByName("integrationTest")
    .associateWith(kotlin.target.compilations.getByName("main"))

dependencies {
    implementation(kotlin("stdlib"))
    implementation("ru.ruscrafting.arc:arc-core:2.7.118")
    implementation("ru.ruscrafting.arc:arc-core-logging:2.7.118")
    implementation("ru.ruscrafting.arc:arc-core-menu:2.7.118")
    implementation("ru.ruscrafting.arc:arc-core-paper:2.7.118")
    implementation("ru.ruscrafting.arc:arc-core-paper-menu:2.7.118")
    implementation("ru.ruscrafting.arc:arc-core-redis:2.7.118")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-jdk8:1.10.2")

    compileOnly(project(":arc-origin-api"))
    compileOnly("ru.ruscrafting.arc:arc-ranks-api:0.1.0")
    compileOnly("ru.ruscrafting.arc:arc-mounts-api:0.1.0")
    compileOnly("ru.ruscrafting.arc:arc-core-paper-api:2.7.118")
    compileOnly("io.papermc.paper:paper-api:26.1.2.build.+")
    compileOnly("com.github.retrooper:packetevents-spigot:2.12.1") {
        exclude(group = "io.netty")
    }
    compileOnly("com.denizenscript:denizen:1.3.2-SNAPSHOT") { isTransitive = false }
    compileOnly("net.citizensnpcs:citizens-main:2.0.42-SNAPSHOT") {
        exclude(group = "*", module = "*")
    }
    compileOnly("com.github.LoneDev6:api-itemsadder:3.6.1")
    compileOnly("dev.esophose:playerparticles:8.13") { isTransitive = false }
    compileOnly("ru.ruscrafting.thirdparty:rediseconomy:4.5.12")
    implementation("de.tr7zw:item-nbt-api:2.15.7")
    implementation("com.google.code.gson:gson:2.11.0")

    testImplementation("ru.ruscrafting.arc:arc-core-paper-testing:2.7.118")
    testImplementation(project(":arc-origin-api"))
    testImplementation("ru.ruscrafting.arc:arc-ranks-api:0.1.0")
    testImplementation("ru.ruscrafting.arc:arc-core-paper-api:2.7.118")
    testImplementation(platform("org.junit:junit-bom:6.0.3"))
    testImplementation("org.junit.jupiter:junit-jupiter-api")
    testImplementation("io.kotest:kotest-runner-junit5:6.0.7")
    testImplementation("io.kotest:kotest-assertions-core:6.0.7")
    testImplementation("io.mockk:mockk:1.14.7")
    testImplementation("org.mockito:mockito-core:5.14.2")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.4.0")
    testImplementation("com.github.retrooper:packetevents-spigot:2.12.1") {
        exclude(group = "io.netty")
    }
    testImplementation("com.denizenscript:denizen:1.3.2-SNAPSHOT") { isTransitive = false }
    // The API precedes citizens-main's duplicate API, whose relocated Adventure requires plugin bootstrap.
    testImplementation("net.citizensnpcs:citizensapi:2.0.42-20260615.110519-11") { isTransitive = false }
    testImplementation("net.citizensnpcs:citizens-main:2.0.42-SNAPSHOT") {
        exclude(group = "*", module = "*")
    }
    testImplementation("com.github.LoneDev6:api-itemsadder:3.6.1")
    testImplementation("dev.esophose:playerparticles:8.13") { isTransitive = false }
    testImplementation("ru.ruscrafting.thirdparty:rediseconomy:4.5.12")
    testImplementation("de.tr7zw:item-nbt-api:2.15.7")
    testImplementation("com.google.code.gson:gson:2.11.0")
    // Citizens NMS declares Mojang profile types.
    testRuntimeOnly("com.mojang:authlib:10.0.77") { isTransitive = false }
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    // Paper 26.3 supplies Log4j API 2.26.0 in the test runtime.
    testRuntimeOnly("org.apache.logging.log4j:log4j-core:2.26.0")

    "integrationTestImplementation"(sourceSets.test.get().output)
    "integrationTestImplementation"("ru.ruscrafting.arc:arc-core-integration-testing:2.7.118")
    configurations["integrationTestImplementation"].extendsFrom(configurations["testImplementation"])
    configurations["integrationTestRuntimeOnly"].extendsFrom(configurations["testRuntimeOnly"])
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // The full yard fixture and instrumented Citizens/MockBukkit classes outlive individual tests.
    maxHeapSize = "3g"
    jvmArgs("-Djdk.attach.allowAttachSelf=true", "-XX:+EnableDynamicAgentLoading")
    forkEvery = 10
}

tasks.test {
    finalizedBy(tasks.jacocoTestReport)
}

tasks.register<Test>("integrationTest") {
    description = "Runs Redis integration tests against disposable services."
    group = "verification"
    testClassesDirs = integrationTestSourceSet.output.classesDirs
    classpath = integrationTestSourceSet.runtimeClasspath
    shouldRunAfter(tasks.test)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.processResources {
    inputs.property("pluginVersion", project.version)
    filesMatching("plugin.yml") {
        expand("version" to project.version)
    }
}

tasks.jar {
    archiveClassifier.set("plain")
}

tasks.shadowJar {
    archiveBaseName.set("ArcOrigin")
    archiveClassifier.set("")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    mergeServiceFiles()
    relocate("de.tr7zw.changeme.nbtapi", "ru.arc.origin.internal.nbtapi")
    relocate("com.google.gson", "ru.arc.origin.internal.gson")

    // ARC owns these shared service contracts and provider implementations.
    exclude("ru/arc/origin/api/**")
    exclude("ru/ruscrafting/ranks/api/**")
    exclude("ru/ruscrafting/ranks/storage/ExternalProgressResult.class")
    exclude("ru/arc/mounts/api/**")
    exclude("ru/arc/paper/api/**")
    exclude("ru/arc/paper/packet/PaperVisualPacketRuntime*.class")
    exclude("ru/arc/paper/display/PaperDisplayPassengerServiceProvider*.class")
    exclude("ru/arc/paper/scene/PaperSceneObservationServiceProvider*.class")
    exclude("ru/arc/paper/scene/PaperSceneEntityInfoServiceProvider*.class")
    exclude("ru/arc/paper/sql/PaperSqlServiceProvider*.class")
    exclude("ru/arc/paper/sql/SharedPaperSqlService*.class")
    exclude("ru/arc/paper/redis/PaperRedisServiceProvider*.class")
    exclude("ru/arc/paper/redis/SharedPaperRedisService*.class")
    exclude("ru/arc/paper/metrics/PaperArcMetricsProvider*.class")
    exclude("ru/arc/paper/runtime/PaperNativeCleanupServiceProvider*.class")
    exclude("org/bukkit/**")
    exclude("io/papermc/**")
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}

val paperCartProbeJar by tasks.registering(Jar::class) {
    archiveFileName.set("ArcOriginCartProbe.jar")
    destinationDirectory.set(layout.buildDirectory.dir("paper-test"))
    from(sourceSets.test.get().output) {
        include("ru/arc/origin/PaperCartProbe*.class")
    }
    // Exercise the compiled gameplay classes without starting ArcOrigin's ARC/Redis host.
    from(sourceSets.main.get().output.classesDirs) {
        include("ru/arc/origin/**")
    }
    from("src/test/paper/paper-plugin.yml")
}

tasks.register<Sync>("preparePaperCartProbe") {
    description = "Stages the cart checks and real plugins for the disposable Paper server."
    group = "verification"
    val dependencies = listOf("ArcCore.jar", "PacketEvents.jar")
        .map { layout.buildDirectory.file("paper-e2e/$it") }
    doFirst {
        dependencies.forEach {
            check(it.get().asFile.isFile) { "Prepare the pinned Paper E2E artifacts before running the probe: ${it.get().asFile}" }
        }
    }
    from(paperCartProbeJar, dependencies)
    into(layout.buildDirectory.dir("paper-test/plugins"))
}

tasks.register<JavaExec>("exportDecorativeWorkshopPreview") {
    group = "verification"
    description = "Exports the decorative workshop geometry and motion without a server."
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("ru.arc.origin.DecorativeWorkshopPreviewExport")
    args(providers.gradleProperty("decorativeWorkshopPreviewOutput").orElse(layout.buildDirectory.file("decorative-workshop-preview/scene.json").map { it.asFile.absolutePath }).get())
}

publishing {
    repositories {
        maven {
            name = "staging"
            url = uri(layout.buildDirectory.dir("release-repository"))
        }
    }
    publications {
        create<MavenPublication>("runtimePlugin") {
            groupId = "ru.ruscrafting"
            artifactId = "ArcOrigin"
            version = project.version.toString()
            artifact(tasks.shadowJar)
            pom {
                name.set("ArcOrigin")
                description.set("Standalone Origin world content plugin for RusCrafting")
                url.set("https://github.com/alexey-va/ArcOrigin")
                licenses {
                    license {
                        name.set("Apache License, Version 2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
            }
        }
    }
}
