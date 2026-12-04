import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.jetbrains.gradle.ext.runConfigurations
import org.jetbrains.gradle.ext.settings
import org.spongepowered.gradle.impl.AWToAT
import org.spongepowered.gradle.impl.test.ResetWorkingDirectory
import org.spongepowered.gradle.impl.test.TestForwarding

buildscript {
    repositories {
        maven("https://repo.spongepowered.org/repository/maven-public/") {
            name = "sponge"
        }
        maven("https://maven.minecraftforge.net/") {
            name = "forge"
        }
    }
}

plugins {
    alias(libs.plugins.shadow)
    id("implementation-structure")
    alias(libs.plugins.blossom)
    alias(libs.plugins.forgeGradle)
    jacoco
}

val commonProject = parent!!
val bootstrapProject = commonProject.project(":bootstrap")
val libraryManagerProject = commonProject.project(":library-manager")
val testPluginsProject: Project? = rootProject.subprojects.find { "testplugins" == it.name }

val apiVersion: String by project
val minecraftVersion: String by project
val forgeVersion: String by project
val recommendedVersion: String by project
val projectUrl: String by project

description = "The SpongeAPI implementation for MinecraftForge"
version = spongeImpl.generatePlatformBuildVersionString(apiVersion, minecraftVersion, recommendedVersion, forgeVersion)

val fg = the<net.minecraftforge.gradle.ForgeGradleExtension>()

repositories {
    minecraft.mavenizer(this)
    maven(fg.forgeMaven)
    maven(fg.minecraftLibsMaven)
    maven("https://repo.spongepowered.org/repository/maven-public/") {
        name = "sponge"
    }
}

// Dedicated configuration for the Forge/Minecraft dependency (replaces old configurations.minecraft from FG 6.x)
val minecraftLibsConfig = configurations.register("minecraftLibs")

// SpongeForge libraries
val bootLibrariesConfig = configurations.register("bootLibraries") {
    extendsFrom(minecraftLibsConfig.get())
}
val serviceLibrariesConfig = configurations.register("serviceLibraries")
val gameLibrariesConfig = configurations.register("gameLibraries")

val gameManagedLibrariesConfig = configurations.register("gameManagedLibraries")

val serviceShadedLibrariesConfig = configurations.register("serviceShadedLibraries")
val gameShadedLibrariesConfig = configurations.register("gameShadedLibraries")

val productionExcludedLibrariesConfig = configurations.register("productionExcludedLibraries")

val testModulesConfig = configurations.register("testModules")

// ModLauncher layers
val bootLayerConfig = configurations.register("bootLayer") {
    extendsFrom(bootLibrariesConfig.get())
}
val serviceLayerConfig = configurations.register("serviceLayer") {
    extendsFrom(bootLayerConfig.get())
    extendsFrom(serviceLibrariesConfig.get())
}
val langLayerConfig = configurations.register("langLayer") {
    extendsFrom(bootLayerConfig.get())
}
val gameLayerConfig = configurations.register("gameLayer") {
    extendsFrom(serviceLayerConfig.get())
    extendsFrom(langLayerConfig.get())
    extendsFrom(gameLibrariesConfig.get())
}

// Bootstrap source sets
val bootstrapMain = bootstrapProject.sourceSets.named("main")
val bootstrapForge = bootstrapProject.sourceSets.named("forge")

// SpongeCommon source sets
val commonAccessors = commonProject.sourceSets.named("accessors")
val commonAppLaunch = commonProject.sourceSets.named("applaunch")
val commonAppLaunchConf = commonProject.sourceSets.named("applaunchConfig")
val commonMixins = commonProject.sourceSets.named("mixins")
val commonMain = commonProject.sourceSets.named("main")
val commonTest = commonProject.sourceSets.named("test")

// SpongeForge source sets
// Service layer
val appLaunch by sourceSets.register("applaunch") {
    spongeImpl.addDependencyToImplementation(commonAppLaunchConf.get(), this)
    spongeImpl.addDependencyToImplementation(commonAppLaunch.get(), this)

    configurations.named(implementationConfigurationName) {
        extendsFrom(serviceLayerConfig.get())
    }
}

// Lang layer
val lang by sourceSets.register("lang") {
    configurations.named(implementationConfigurationName) {
        extendsFrom(langLayerConfig.get())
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
    spongeImpl.addDependencyToRuntimeOnly(lang, this)

    // The bootstrap
    spongeImpl.addDependencyToRuntimeOnly(bootstrapMain.get(), this)
    spongeImpl.addDependencyToRuntimeOnly(bootstrapForge.get(), this)
}
// Forge-only gametests and gametest mixins; the common gametests come along through the root project's
val gametest = spongeImpl.gameTestSourceSet().apply {
    // For GameTestServerBoot, the gameTestServer run's main class
    spongeImpl.addDependencyToImplementation(bootstrapMain.get(), this)
    spongeImpl.addDependencyToImplementation(bootstrapForge.get(), this)
}
// The production module that IntelliJ runs the gametests from, since it leaves a module's own test output off
spongeImpl.gameTestLaunchSourceSet()
val testSources = sourceSets.named("test") {
    spongeImpl.addDependencyToImplementation(commonTest.get(), this)

    spongeImpl.addDependencyToImplementation(bootstrapMain.get(), this)
    spongeImpl.addDependencyToImplementation(bootstrapForge.get(), this)

    configurations.named(implementationConfigurationName) {
        extendsFrom(testModulesConfig.get())
    }
}

configurations.configureEach {
    // Fix that can be found in Forge MDK too
    resolutionStrategy {
        force("net.sf.jopt-simple:jopt-simple:5.0.4")
    }
}

configurations.testRuntimeOnly {
    exclude(module = "testplugins")
}

val forgeDep = minecraft.dependency("net.minecraftforge:forge:$minecraftVersion-$forgeVersion")

dependencies {
    implementation(forgeDep)
    minecraftLibsConfig.name(forgeDep)

    val service = serviceLibrariesConfig.name
    service(apiLibs.pluginSpi)
    service(libs.accessWidener)
    service(project(libraryManagerProject.path))

    val game = gameLibrariesConfig.name
    game("org.spongepowered:spongeapi:$apiVersion")
    game(libs.javaxInject)
    game(platform(apiLibs.adventure.bom))
    game(libs.adventure.serializerConfigurate4)
    game(libs.mixinextras.common)
    game(libs.mixinextras.forge)

    val serviceShadedLibraries = serviceShadedLibrariesConfig.name
    serviceShadedLibraries(project(libraryManagerProject.path)) { isTransitive = false }

    val gameShadedLibraries = gameShadedLibrariesConfig.name
    gameShadedLibraries("org.spongepowered:spongeapi:$apiVersion") { isTransitive = false }

    val gameManaged = gameManagedLibrariesConfig.name
    gameManaged(libs.mixinextras.forge) // prod only

    val productionExcluded = productionExcludedLibrariesConfig.name
    productionExcluded(libs.mixinextras.common) // dev only

    afterEvaluate {
        spongeImpl.copyModulesExcludingProvided(serviceLibrariesConfig.get(), bootLayerConfig.get(), serviceShadedLibrariesConfig.get())
        spongeImpl.copyModulesExcludingProvided(gameLibrariesConfig.get(), serviceLayerConfig.get(), gameManagedLibrariesConfig.get())
    }

    testPluginsProject?.also {
        runtimeOnly(project(it.path))
    }

    testImplementation(platform(apiLibs.junit.bom))
    testImplementation(apiLibs.junit.api)
    testImplementation(apiLibs.junit.params)
    testImplementation(apiLibs.junit.launcher)
    testRuntimeOnly(apiLibs.junit.engine)

    val test = testModulesConfig.name
    test(apiLibs.mockito)

    testRuntimeOnly(libs.jacoco.core) {
        exclude(group = "org.ow2.asm")
    }
}

val awFiles: Set<File> = files(commonMain.get().resources, main.resources).filter { it.name.endsWith(".accesswidener") }.files
val atFile = project.layout.buildDirectory.file("generated/resources/at.cfg").get().asFile
AWToAT.convert(awFiles, atFile)

val mixinConfigs: MutableSet<String> = spongeImpl.mixinConfigurations

// FG resolves its tools on exactly the Java version they target (SlimeLauncher: 8) unless overridden; any newer JDK runs it fine
fgtools.configure("slimelauncher") {
    javaLauncher.set(javaToolchains.launcherFor(java.toolchain))
}

// What the gametest client adds to the client run: the gametests registered, so /test runall works in a world. The
// tests keep what they build there. Forge's userdev client config already sets forge.enableGameTest.
val gameTestClientJvmArgs = listOf(
    "-Dsponge.gametest=true", // the gametest mixins only apply to a game test run
    "-Dsponge.gametest.keepBlocks=true",
    spongeImpl.gameTestRootsArgument()
)
val gameTestClientArgs = listOf("--mixin.config", "mixins.sponge.gametest.json", "--mixin.config", "mixins.spongeforge.gametest.json")

minecraft {
    mappings("official", minecraftVersion)
    accessTransformers.from(atFile)

    runs {
        configureEach {
//          // jvmArgs("-Dsponge.bootstrap.debug=true") // Uncomment to debug bootstrap classpath
            // No mixin.debug.strict: Forge ATs widen targets (e.g. BrewingStandMenu$PotionSlot) that mixins must name by string for
            // vanilla, which strict rejects, and its strict.targets sub-option can't be turned off on its own
            jvmArgs("-Dmixin.debug=true", "-Dmixin.debug.export=true", "-Dmixin.dumpTargetOnFailure=true")
            mainClass.set("org.spongepowered.bootstrap.forge.ForgeBootstrap")

            args(mixinConfigs.flatMap { sequenceOf("--mixin.config", it) })
            environment("MOD_CLASSES", "nop")
        }

        register("client") {
            if (org.gradle.internal.os.OperatingSystem.current().isMacOsX()) {
                jvmArgs("-XstartOnFirstThread")
            }
            // This makes runGametestClient the gametest client
            this.with(gametest) {
                jvmArgs(gameTestClientJvmArgs)
                args(gameTestClientArgs)
            }
        }

        register("server") {
            args("--nogui")
        }

        // Minecraft gametests (common + forge); exits non-zero when a required test fails
        register("gameTestServer") {
            jvmArgs("-Dsponge.gametest=true") // the gametest mixins only apply to a game test run
            jvmArgs(spongeImpl.gameTestRootsArgument())
            args("--mixin.config", "mixins.sponge.gametest.json", "--mixin.config", "mixins.spongeforge.gametest.json")
            args("--report", "gametest-report.xml") // relative to run/
        }
    }
}

// FG 7 launches runs through SlimeLauncher and only generates Eclipse configs, so describe native IntelliJ runs that
// start ForgeBootstrap directly from Forge's userdev run metadata plus our run options
val downloadAssets = rootProject.tasks.named<org.spongepowered.gradle.vanilla.task.DownloadAssetsTask>("downloadAssets")
tasks.named("genIntelliJRuns") {
    dependsOn("slimeLauncherMetadataForForge", downloadAssets)
}
fun registerIntelliJRun(name: String, side: String, sourceSet: SourceSet, extraArgs: List<String>, extraJvmArgs: List<String>) {
    val options = minecraft.runs.named(side)
    intellijRuns.register("$name (${project.name})") {
        forgeUserdev(layout.buildDirectory.dir("minecraftforge/forgegradle/slimeLauncherMetadataForForge"), side,
            downloadAssets.flatMap { it.assetsDirectory }, "official_$minecraftVersion")
        args.addAll(options.flatMap { it.args })
        args.addAll(extraArgs)
        jvmArgs.addAll(options.flatMap { it.jvmArgs })
        jvmArgs.addAll(extraJvmArgs)
        environment.putAll(options.flatMap { it.environment })
        mainClass = options.flatMap { it.mainClass }
        module = "${rootProject.name}.${bootstrapProject.name}.${bootstrapForge.get().name}"
        classpath.from(sourceSet.runtimeClasspath)
        moduleClasspath.from(bootstrapForge.get().runtimeClasspath)
        workingDirectory = layout.projectDirectory.dir("runs/${sourceSet.name}/$side").asFile.absolutePath
    }
}
registerIntelliJRun("runServer", "server", main, listOf(), listOf())
registerIntelliJRun("runClient", "client", main, listOf(), listOf())
// The client with the gametests, as runGametestClient
registerIntelliJRun("gameTestClient", "client", gametest, gameTestClientArgs, gameTestClientJvmArgs)

afterEvaluate {
    minecraft {
        // Configure bootstrap dev
        val bootFileNames = spongeImpl.buildRuntimeFileNames(serviceLayerConfig.get()) // service in boot during dev
        val gameShadedFileNames = spongeImpl.buildRuntimeFileNames(gameShadedLibrariesConfig.get())
        runs {
            configureEach {
                jvmArgs("-Dsponge.dev.root=" + project.rootDir)
                jvmArgs("-Dsponge.dev.boot=$bootFileNames")
                jvmArgs("-Dsponge.dev.gameShaded=$gameShadedFileNames")
            }
        }
    }
}

val forgeManifest = java.manifest {
    attributes(
            "Specification-Title" to "SpongeForge",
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

sourceSets {
    main {
        blossom.resources {
            property("apiVersion", apiVersion)
            property("version", version.toString())
            property("description", description.toString())
            property("forgeVersion", forgeVersion)
        }
    }

    configureEach {
        val sourceSet = this
        if (sourceSet.name != "main") {
            tasks.register(sourceSet.name + "Jar", Jar::class.java) {
                group = "build"
                archiveClassifier.set(sourceSet.name)
                manifest.from(forgeManifest)
                from(sourceSet.output)
            }
        }
    }
}

tasks {
    withType(JavaExec::class).configureEach {
        if (group == "Slime Launcher") {
            standardInput = System.`in`
        }
    }

    jar {
        manifest.from(forgeManifest)
    }

    val langJar by existing(Jar::class) {
        manifest.attributes(
            "Automatic-Module-Name" to "spongeforge.lang",
            "FMLModType" to "LANGPROVIDER"
        )
    }

    val installerResources = project.layout.buildDirectory.dir("generated/resources/installer")
    appLaunch.resources.srcDir(installerResources)

    val emitDependencies by registering(org.spongepowered.gradle.impl.OutputDependenciesToJson::class) {
        group = "sponge"
        this.dependencies("main", gameManagedLibrariesConfig)
        this.excludeDependencies(gameShadedLibrariesConfig)
        this.excludeDependencies(productionExcludedLibrariesConfig)

        outputFile.set(installerResources.map { it.file("sponge-libraries.json") })
    }

    named(appLaunch.processResourcesTaskName) {
        dependsOn(emitDependencies)
    }

    val servicesShadowJar by register("servicesShadowJar", ShadowJar::class) {
        group = "build"
        archiveClassifier.set("services")

        mergeServiceFiles()
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        configurations = listOf(serviceShadedLibrariesConfig.get())
        exclude("META-INF/INDEX.LIST", "META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "**/module-info.class")

        manifest {
            from(forgeManifest)
            attributes(
                "Automatic-Module-Name" to "spongeforge.services",
                "Multi-Release" to true
            )
        }

        from(commonAppLaunchConf.map { it.output })
        from(commonAppLaunch.map { it.output })
        from(appLaunch.output)

        // Make sure to relocate access widener so that we don't conflict with other coremods
        relocate("net.fabricmc.accesswidener", "org.spongepowered.forge.libs.accesswidener")
    }

    shadowJar {
        archiveClassifier.set("mod")

        mergeServiceFiles()
        duplicatesStrategy = DuplicatesStrategy.INCLUDE
        configurations = listOf(gameShadedLibrariesConfig.get())

        manifest {
            from(forgeManifest)
            attributes(
                "Access-Widener" to "common.accesswidener",
                "Superclass-Transformer" to "common.superclasschange,forge.superclasschange",
                "MixinConfigs" to mixinConfigs.joinToString(",")
            )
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
            rename("spongeforge-(.*)-mod.jar", "spongeforge-mod.jar")

            from(langJar)
            rename("spongeforge-(.*)-lang.jar", "spongeforge-lang.jar")
        }
    }

    assemble {
        dependsOn(universalJar)
    }

    test {
        useJUnitPlatform()

        maxHeapSize = "4G"
        testClassesDirs = commonTest.get().output.classesDirs + testSources.get().output.classesDirs

        val runServer = minecraft.runs.getByName("server")
        jvmArgs(runServer.jvmArgs.get())
        jvmArgs("--module-path=" + testModulesConfig.get().asPath)
        jvmArgs("--add-modules=net.bytebuddy.agent,net.bytebuddy")
        jvmArgs("-Dsponge.test.args=--launchTarget forge_userdev_server " + runServer.args.get().joinToString(" "))
        // Don't set sponge.jacoco.packages — the JaCoCo agent is disabled
        // and Sponge's JacocoTransformer would inject Offline references
        // that can't be resolved without the agent runtime.
        // jvmArgs("-Dsponge.jacoco.packages=org.spongepowered")
        jvmArgs("-Djunit.platform.launcher.interceptors.enabled=true")
        jvmArgs("-Djunit.jupiter.extensions.autodetection.enabled=true")
        workingDir = layout.buildDirectory.dir("test-run").get().asFile

        doFirst(ResetWorkingDirectory())

        extensions.configure(JacocoTaskExtension::class) {
            excludeClassLoaders = listOf("cpw.mods.modlauncher.TransformingClassLoader")
        }

        finalizedBy(jacocoTestReport)
    }

    jacocoTestReport {
        // Accessors are left out: Mixin replaces their bodies, so they never carry meaningful coverage
        sourceSets(commonAppLaunchConf.get(), commonAppLaunch.get(), commonMixins.get(), commonMain.get())
        sourceSets(appLaunch, lang, mixins, main)
    }
}

TestForwarding.registerForwardTask(project, tasks.test, "testForge", commonTest.get())

// The gametests through JUnit, booted like the gameTestServer run; runGameTestServer still works as before
spongeImpl.gameTests {
    platformName = "Forge"
    val run = minecraft.runs.getByName("gameTestServer")
    // FG7 leaves the launch target to the userdev run config, which only the run task reads
    bootArguments = provider { listOf("--launchTarget", "forge_userdev_server_gametest") + run.args.get() }
    jvmArguments = provider { run.jvmArgs.get() }
    gameClassLoader = "cpw.mods.modlauncher.TransformingClassLoader"
}
// FG7 makes no IntelliJ run configurations, so IntelliJ runs the gametest server through FG7's run task
rootProject.extensions.getByType<org.gradle.plugins.ide.idea.model.IdeaModel>().project.settings.runConfigurations {
    register("SpongeForge gameTestServer", org.jetbrains.gradle.ext.Gradle::class.java) {
        projectPath = rootDir.absolutePath
        taskNames = listOf(":SpongeForge:runGametestGameTestServer")
    }
}
tasks.named("gameTest", Test::class) {
    // Mockito sits on the module path, as for test
    jvmArgs("--module-path=" + testModulesConfig.get().asPath)
    jvmArgs("--add-modules=net.bytebuddy.agent,net.bytebuddy")
}

publishing {
    publications {
        register("sponge", MavenPublication::class) {
            artifact(tasks["universalJar"])

            artifact(tasks["jar"])
            artifact(tasks["sourcesJar"])

            artifact(tasks["langJar"])
            artifact(tasks["langSourcesJar"])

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
