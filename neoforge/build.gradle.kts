import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import net.neoforged.moddevgradle.internal.RunGameTask
import net.neoforged.nfrtgradle.NeoFormRuntimeTask
import org.spongepowered.gradle.impl.AWToAT
import org.spongepowered.gradle.impl.util.DigestUtil
import org.spongepowered.gradle.impl.test.ResetWorkingDirectory
import org.spongepowered.gradle.impl.test.TestForwarding

buildscript {
    repositories {
        maven("https://repo.spongepowered.org/repository/maven-public/") {
            name = "sponge"
        }
        maven("https://maven.neoforged.net/releases/") {
            name = "neoforge"
        }
    }
}

plugins {
    alias(libs.plugins.shadow)
    id("implementation-structure")
    alias(libs.plugins.blossom)
    alias(libs.plugins.modDevGradle)
    jacoco
}

val commonProject = parent!!
val bootstrapProject = commonProject.project(":bootstrap")
val libraryManagerProject = commonProject.project(":library-manager")
val testPluginsProject: Project? = rootProject.subprojects.find { "testplugins" == it.name }

val apiVersion: String by project
val minecraftVersion: String by project
val neoForgeVersion: String by project
val recommendedVersion: String by project
val projectUrl: String by project

description = "The SpongeAPI implementation for NeoForge"
version = spongeImpl.generatePlatformBuildVersionString(apiVersion, minecraftVersion, recommendedVersion, neoForgeVersion)

repositories {
    maven("https://repo.spongepowered.org/repository/maven-public/") {
        name = "sponge"
    }
}

// SpongeNeo libraries
val bootLibrariesConfig = configurations.register("bootLibraries")
val serviceLibrariesConfig = configurations.register("serviceLibraries")
val gameLibrariesConfig = configurations.register("gameLibraries")

val gameManagedLibrariesConfig = configurations.register("gameManagedLibraries")

val serviceShadedLibrariesConfig = configurations.register("serviceShadedLibraries")
val gameShadedLibrariesConfig = configurations.register("gameShadedLibraries")

// ModLauncher layers
val bootLayerConfig = configurations.register("bootLayer") {
    extendsFrom(bootLibrariesConfig.get())
}
val serviceLayerConfig = configurations.register("serviceLayer") {
    extendsFrom(bootLayerConfig.get())
    extendsFrom(serviceLibrariesConfig.get())
}
val gameLayerConfig = configurations.register("gameLayer") {
    extendsFrom(serviceLayerConfig.get())
    extendsFrom(gameLibrariesConfig.get())
}

// Bootstrap source sets
val bootstrapMain = bootstrapProject.sourceSets.named("main")
val bootstrapNeoForge = bootstrapProject.sourceSets.named("neoforge")

// SpongeCommon source sets
val commonAccessors = commonProject.sourceSets.named("accessors")
val commonAppLaunch = commonProject.sourceSets.named("applaunch")
val commonAppLaunchConf = commonProject.sourceSets.named("applaunchConfig")
val commonMixins = commonProject.sourceSets.named("mixins")
val commonMain = commonProject.sourceSets.named("main")
val commonTest = commonProject.sourceSets.named("test")

// SpongeNeo source sets
// Service layer
val appLaunch by sourceSets.register("applaunch") {
    spongeImpl.addDependencyToImplementation(commonAppLaunchConf.get(), this)
    spongeImpl.addDependencyToImplementation(commonAppLaunch.get(), this)

    configurations.named(implementationConfigurationName) {
        extendsFrom(serviceLayerConfig.get())
    }
}

// Game layer
val accessors by sourceSets.register("accessors") {
    spongeImpl.addDependencyToImplementation(commonAccessors.get(), this)

    configurations.named(implementationConfigurationName) {
        extendsFrom(gameLayerConfig.get())
    }
}
val mixins by sourceSets.register("mixins") {
    spongeImpl.addDependencyToImplementation(commonAppLaunchConf.get(), this)
    spongeImpl.addDependencyToImplementation(commonAppLaunch.get(), this)
    spongeImpl.addDependencyToImplementation(commonAccessors.get(), this)
    spongeImpl.addDependencyToImplementation(commonMixins.get(), this)
    spongeImpl.addDependencyToImplementation(commonMain.get(), this)
    spongeImpl.addDependencyToImplementation(appLaunch, this)
    spongeImpl.addDependencyToImplementation(accessors, this)

    configurations.named(implementationConfigurationName) {
        extendsFrom(gameLayerConfig.get())
    }
}
val main by sourceSets.named("main") {
    spongeImpl.addDependencyToImplementation(commonAppLaunchConf.get(), this)
    spongeImpl.addDependencyToImplementation(commonAppLaunch.get(), this)
    spongeImpl.addDependencyToImplementation(commonAccessors.get(), this)
    spongeImpl.addDependencyToImplementation(commonMain.get(), this)
    spongeImpl.addDependencyToImplementation(appLaunch, this)
    spongeImpl.addDependencyToImplementation(accessors, this)

    spongeImpl.addDependencyToImplementation(this, mixins)

    configurations.named(implementationConfigurationName) {
        extendsFrom(gameLayerConfig.get())
    }

    // The rest of the project because we want everything in the initial classpath
    spongeImpl.addDependencyToRuntimeOnly(commonMixins.get(), this)
    spongeImpl.addDependencyToRuntimeOnly(mixins, this)

    // The bootstrap
    spongeImpl.addDependencyToRuntimeOnly(bootstrapMain.get(), this)
    spongeImpl.addDependencyToRuntimeOnly(bootstrapNeoForge.get(), this)
}
// Neo-only gametests and gametest mixins; the common gametests come along through the root project's
val gametest = spongeImpl.gameTestSourceSet()
// The production module that IntelliJ runs the gametests from, since it leaves a module's own test output off
val gametestLaunch = spongeImpl.gameTestLaunchSourceSet()
val testSources = sourceSets.named("test") {
    spongeImpl.addDependencyToImplementation(commonTest.get(), this)

    spongeImpl.addDependencyToImplementation(bootstrapMain.get(), this)
    spongeImpl.addDependencyToImplementation(bootstrapNeoForge.get(), this)
}

configurations.testRuntimeOnly {
    exclude(module = "testplugins")
}

val awFiles: Set<File> = files(commonMain.get().resources, main.resources).filter { it.name.endsWith(".accesswidener") }.files
val atFile = project.layout.buildDirectory.file("generated/resources/at.cfg").get().asFile
AWToAT.convert(awFiles, atFile)

val mixinConfigs: MutableSet<String> = spongeImpl.mixinConfigurations

neoForge {
    version = neoForgeVersion
    accessTransformers.from(atFile)

    runs {
        configureEach {
            // jvmArgument("-Dsponge.bootstrap.debug=true") // Uncomment to debug bootstrap classpath
        }

        create("client") {
            client()
            mainClass = "org.spongepowered.bootstrap.neoforge.DevClient"
        }

        create("server") {
            server()
            programArgument("--nogui")
            mainClass = "org.spongepowered.bootstrap.neoforge.DevServer"
        }

        // Minecraft gametests (common + neo); exits non-zero when a required test fails
        create("gameTestServer") {
            type = "gameTestServer"
            sourceSet = gametestLaunch // the gametests, from a production module that IntelliJ can run
            mainClass = "org.spongepowered.bootstrap.neoforge.DevGameTestServer"
            jvmArgument("-Dsponge.gametest=true") // the gametest mixins only apply to a game test run
            jvmArgument(spongeImpl.gameTestRootsArgument())
            programArguments.addAll("--report", "gametest-report.xml") // relative to run/
        }
        // Dev client with the gametests registered, for /test runall in a world; tests keep what they build
        create("gameTestClient") {
            client()
            sourceSet = gametestLaunch // the gametests, from a production module that IntelliJ can run
            mainClass = "org.spongepowered.bootstrap.neoforge.DevClient"
            jvmArgument("-Dsponge.gametest=true") // the gametest mixins only apply to a game test run
            jvmArgument("-Dneoforge.enableGameTest=true") // ticks the gametests and registers /test outside the IDE
            jvmArgument("-Dsponge.gametest.keepBlocks=true")
            jvmArgument(spongeImpl.gameTestRootsArgument())
        }
    }
}

bootLibrariesConfig.get().extendsFrom(configurations.getByName("modDevCompileDependencies"))
configurations.testRuntimeOnly.get().extendsFrom(configurations.getByName("modDevRuntimeDependencies"))
configurations.named(gametest.runtimeOnlyConfigurationName) { extendsFrom(configurations.getByName("modDevRuntimeDependencies")) }

dependencies {
    val service = serviceLibrariesConfig.name
    service(apiLibs.pluginSpi)
    service(libs.accessWidener)
    service(project(libraryManagerProject.path))

    val game = gameLibrariesConfig.name
    game("org.spongepowered:spongeapi:$apiVersion")
    game(libs.javaxInject)
    game(platform(apiLibs.adventure.bom))
    game(libs.adventure.serializerConfigurate4)
    game(libs.mixinextras.neo)

    val serviceShadedLibraries = serviceShadedLibrariesConfig.name
    serviceShadedLibraries(project(libraryManagerProject.path)) { isTransitive = false }

    val gameShadedLibraries = gameShadedLibrariesConfig.name
    gameShadedLibraries("org.spongepowered:spongeapi:$apiVersion") { isTransitive = false }

    spongeImpl.copyModulesExcludingProvided(serviceLibrariesConfig.get(), bootLayerConfig.get(), serviceShadedLibrariesConfig.get())
    spongeImpl.copyModulesExcludingProvided(gameLibrariesConfig.get(), serviceLayerConfig.get(), gameManagedLibrariesConfig.get())

    testPluginsProject?.also {
        runtimeOnly(project(it.path))
    }

    testImplementation(platform(apiLibs.junit.bom))
    testImplementation(apiLibs.junit.api)
    testImplementation(apiLibs.junit.params)
    testImplementation(apiLibs.junit.launcher)
    testRuntimeOnly(apiLibs.junit.engine)

    testImplementation(apiLibs.mockito)

    testRuntimeOnly(libs.jacoco.core) {
        exclude(group = "org.ow2.asm")
    }
}

afterEvaluate {
    neoForge {
        // Configure bootstrap dev
        val bootFileNames = spongeImpl.buildRuntimeFileNames(serviceLayerConfig.get()) // service in boot during dev
        val gameShadedFileNames = spongeImpl.buildRuntimeFileNames(gameShadedLibrariesConfig.get())
        runs.configureEach {
            jvmArgument("-Dsponge.dev.root=" + project.rootDir)
            jvmArgument("-Dsponge.dev.boot=$bootFileNames")
            jvmArgument("-Dsponge.dev.gameShaded=$gameShadedFileNames")
        }
    }
}

val neoManifest = java.manifest {
    attributes(
            "Specification-Title" to "SpongeNeo",
            "Specification-Vendor" to "SpongePowered",
            "Specification-Version" to apiVersion,
            "Implementation-Title" to project.name,
            "Implementation-Version" to version,
            "Implementation-Vendor" to "SpongePowered"
    )
    // These two are included by most CI's
    System.getenv()["GIT_COMMIT"]?.apply { attributes("Git-Commit" to this) }
    System.getenv()["GIT_BRANCH"]?.apply { attributes("Git-Branch" to this) }
}

val modManifest = java.manifest {
    attributes(
        "Access-Widener" to "common.accesswidener",
        "Superclass-Transformer" to "common.superclasschange,neoforge.superclasschange",
        "MixinConfigs" to mixinConfigs.joinToString(","),
        "LithiumOptions" to "mixin.world.tick_scheduler=false,mixin.collections.entity_filtering=false"
    )
}

sourceSets {
    main {
        blossom.resources {
            property("apiVersion", apiVersion)
            property("version", version.toString())
            property("description", description.toString())
            property("neoForgeVersion", neoForgeVersion)
        }
    }

    configureEach {
        val sourceSet = this
        if (sourceSet.name != "main") {
            tasks.register(sourceSet.name + "Jar", Jar::class.java) {
                group = "build"
                archiveClassifier.set(sourceSet.name)
                manifest.from(neoManifest)
                from(sourceSet.output)
            }
        }
    }
}

tasks {
    withType(RunGameTask::class) {
        standardInput = System.`in`
    }

    // NFRT tasks default to a Java 21 launcher; reuse the project toolchain so no extra JDK must be installed
    withType(NeoFormRuntimeTask::class).configureEach {
        javaExecutable.set(project.javaToolchains.launcherFor(project.java.toolchain).map { it.executablePath.asFile.absolutePath })
    }

    jar {
        manifest.from(neoManifest)
    }

    val installerResources = project.layout.buildDirectory.dir("generated/resources/installer")
    appLaunch.resources.srcDir(installerResources)

    val emitDependencies by registering(org.spongepowered.gradle.impl.OutputDependenciesToJson::class) {
        group = "sponge"
        this.dependencies("main", gameManagedLibrariesConfig)
        this.excludeDependencies(gameShadedLibrariesConfig)

        outputFile.set(installerResources.map { it.file("sponge-libraries.json") })
    }

    named(appLaunch.processResourcesTaskName) {
        dependsOn(emitDependencies)
    }

    named(main.processResourcesTaskName, ProcessResources::class) {
        val manifestFile = this.destinationDir.resolve("META-INF/MANIFEST.MF")
        doLast {
            modManifest.writeTo(manifestFile)
        }
    }

    // The dev manifest is how mixin configs reach Mixin on Neo, so the gametest runs get a copy that adds the Neo gametest config
    // (sponge-gametest names its own in its manifest).
    // FML takes the manifest of a dev mod's last folder and DevClasspath sorts them by path, so "overrides" beats "main";
    // only the gametest classpath has it, so test and gameTest can share a build.
    val gameTestManifest by registering {
        val directory = project.layout.buildDirectory.dir("resources/overrides")
        val configs = provider { (mixinConfigs + "mixins.spongeneo.gametest.json").toList() }
        inputs.property("mixinConfigs", configs)
        outputs.dir(directory)
        doLast {
            java.manifest { attributes(modManifest.attributes + ("MixinConfigs" to configs.get().joinToString(","))) }
                .writeTo(directory.get().file("META-INF/MANIFEST.MF").asFile)
        }
    }
    gametest.output.dir(mapOf("builtBy" to gameTestManifest), gameTestManifest.map { it.outputs.files.singleFile })

    val servicesShadowJar by register("servicesShadowJar", ShadowJar::class) {
        group = "build"
        archiveClassifier.set("services")

        mergeServiceFiles()
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        configurations = listOf(serviceShadedLibrariesConfig.get())
        exclude("META-INF/INDEX.LIST", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "**/module-info.class")

        manifest {
            from(neoManifest)
            attributes(
                "Automatic-Module-Name" to "spongeneo.services",
                "Multi-Release" to true
            )
        }

        from(commonAppLaunchConf.map { it.output })
        from(commonAppLaunch.map { it.output })
        from(appLaunch.output)

        // Make sure to relocate access widener so that we don't conflict with other coremods
        relocate("net.fabricmc.accesswidener", "org.spongepowered.neoforge.libs.accesswidener")
    }

    shadowJar {
        archiveClassifier.set("mod")

        mergeServiceFiles()
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        configurations = listOf(gameShadedLibrariesConfig.get())

        manifest {
            from(neoManifest)
            from(modManifest)
        }

        from(commonMain.map { it.output })
        from(commonMixins.map { it.output })
        from(commonAccessors.map { it.output })

        from(accessors.output)
        from(mixins.output)
    }

    val universalJar = register("universalJar", Jar::class) {
        group = "build"
        archiveClassifier.set("universal")

        manifest.from(servicesShadowJar.manifest)

        from(servicesShadowJar.archiveFile.map { zipTree(it) })

        into("jars") {
            from(shadowJar)
            rename("spongeneo-(.*)-mod.jar", "spongeneo-mod.jar")
        }

        doLast {
            DigestUtil.generateChecksums(archiveFile.get().asFile, "jars", "SHA-256")
        }
    }

    assemble {
        dependsOn(universalJar)
    }

    val runServer = named("runServer", JavaExec::class)
    val prepareServerRun = named("prepareServerRun")

    test {
        useJUnitPlatform()

        maxHeapSize = "4G"
        testClassesDirs = commonTest.get().output.classesDirs + testSources.get().output.classesDirs

        jvmArgs(runServer.get().jvmArgs)
        jvmArgs("-Dsponge.test.args=" + runServer.get().args!!.joinToString(" "))
        jvmArgs("-Dsponge.jacoco.packages=org.spongepowered")
        jvmArgs("-Djunit.platform.launcher.interceptors.enabled=true")
        jvmArgs("-Djunit.jupiter.extensions.autodetection.enabled=true")
        workingDir = layout.buildDirectory.dir("test-run").get().asFile

        doFirst(ResetWorkingDirectory())

        dependsOn(prepareServerRun)

        extensions.configure(JacocoTaskExtension::class) {
            excludeClassLoaders = listOf("net.neoforged.fml.classloading.transformation.TransformingClassLoader") // the game layer, which NeoJacocoTransformer instruments
        }

        finalizedBy(jacocoTestReport)
    }

    jacocoTestReport {
        // Accessors are left out: Mixin replaces their bodies, so they never carry meaningful coverage
        sourceSets(commonAppLaunchConf.get(), commonAppLaunch.get(), commonMixins.get(), commonMain.get())
        sourceSets(appLaunch, mixins, main)
    }
}

TestForwarding.registerForwardTask(project, tasks.test, "testNeo", commonTest.get())

// The gametests through JUnit, booted like the gameTestServer run; runGameTestServer still works as before
spongeImpl.gameTests {
    platformName = "Neo"
    val run = tasks.named("runGameTestServer", JavaExec::class)
    bootArguments = provider { run.get().args!! } // an argfile, read by SpongeTestBoot
    jvmArguments = provider { run.get().jvmArgs!! }
    gameClassLoader = "net.neoforged.fml.classloading.transformation.TransformingClassLoader" // the game layer, which NeoJacocoTransformer instruments
    systemProperty("sponge.test.main", "net.minecraft.gametest.Main")
    dependsOn("prepareGameTestServerRun")
}

publishing {
    publications {
        register("sponge", MavenPublication::class) {
            artifact(tasks["universalJar"])

            artifact(tasks["jar"])
            artifact(tasks["sourcesJar"])

            artifact(tasks["mixinsJar"])
            artifact(tasks["mixinsSourcesJar"])

            artifact(tasks["accessorsJar"])
            artifact(tasks["accessorsSourcesJar"])

            artifact(tasks["applaunchJar"])
            artifact(tasks["applaunchSourcesJar"])

            pom {
                artifactId = project.name.lowercase()
                this.name.set(project.name)
                this.description.set(project.description)
                this.url.set(projectUrl)

                licenses {
                    license {
                        this.name.set("MIT")
                        this.url.set("https://opensource.org/licenses/MIT")
                    }
                }
                scm {
                    connection.set("scm:git:git://github.com/SpongePowered/Sponge.git")
                    developerConnection.set("scm:git:ssh://github.com/SpongePowered/Sponge.git")
                    this.url.set(projectUrl)
                }
            }
        }
    }
}
