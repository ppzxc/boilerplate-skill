import io.github.ppzxc.harness.HarnessCatalog
import io.github.ppzxc.harness.quality.GenerateArchitectureTest
import io.github.ppzxc.harness.quality.VerifyPolicyExceptions
import java.io.File
import java.time.LocalDate
import java.util.Properties
import net.ltgt.gradle.errorprone.CheckSeverity
import net.ltgt.gradle.errorprone.errorprone
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.plugins.quality.Pmd

plugins {
    java
    pmd
    jacoco
    id("net.ltgt.errorprone")
    id("com.diffplug.spotless")
    id("info.solidsoft.pitest")
    id("org.cyclonedx.bom")
}

val rootDir = rootProject.layout.projectDirectory.asFile
val catalog = HarnessCatalog.load(File(rootDir, "gradle/harness.versions.toml"))

fun harnessFile(path: String): File = File(rootDir, path).also {
    check(it.exists()) { "Missing harness file: ${it.path}. Re-apply the java-spring-harness overlay." }
}

fun configFlags(path: String): List<String> =
    harnessFile(path).readLines()
        .map { it.substringBefore('#').trim() }
        .filter { it.isNotEmpty() }

fun loadProperties(path: String): Properties {
    val file = File(rootDir, path)
    return Properties().apply {
        if (file.isFile) file.inputStream().use { load(it) }
    }
}

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

val errorProneFlags = configFlags("config/quality/errorprone/checks.cfg")
val nullAwayFlags = configFlags("config/quality/nullaway/options.cfg")
val enforceWarnings = providers.gradleProperty("harness.werror").orElse("true").get().toBooleanStrict()

tasks.withType<JavaCompile>().configureEach {
    val isMain = name == "compileJava"
    options.encoding = "UTF-8"
    options.release.set(25)
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-options,-processing"))
    if (isMain && enforceWarnings) {
        options.compilerArgs.add("-Werror")
    }
    options.errorprone {
        if (providers.gradleProperty("harness.extendedErrorProne").isPresent) {
            allDisabledChecksAsWarnings = true
            errorproneArgs.add("-XepAllSuggestionsAsWarnings")
        }
        errorproneArgs.addAll(errorProneFlags)
        errorproneArgs.addAll(nullAwayFlags)
        if (isMain) {
            check("RequireExplicitNullMarking", CheckSeverity.ERROR)
            check("InterruptedExceptionSwallowed", CheckSeverity.ERROR)
        } else {
            option("NullAway:HandleTestAssertionLibraries", true)
            warn("UnicodeInCode")
        }
    }
}

dependencies {
    add("errorprone", "com.google.errorprone:error_prone_core:${catalog.version("errorprone")}")
    add("errorprone", "com.uber.nullaway:nullaway:${catalog.version("nullaway")}")
    add("compileOnly", "org.jspecify:jspecify:${catalog.version("jspecify")}")
    add("testCompileOnly", "org.jspecify:jspecify:${catalog.version("jspecify")}")
    add("pmd", "net.sourceforge.pmd:pmd-java:${catalog.version("pmd")}")
    add("pmd", "net.sourceforge.pmd:pmd-ant:${catalog.version("pmd")}")
    add("testImplementation", platform("org.junit:junit-bom:${catalog.version("junit")}"))
    add("testImplementation", "org.junit.jupiter:junit-jupiter")
    add("testRuntimeOnly", "org.junit.platform:junit-platform-launcher")
    add("testImplementation", "org.assertj:assertj-core:${catalog.version("assertj")}")
    add("testImplementation", "net.jqwik:jqwik:${catalog.version("jqwik")}")
    add("testImplementation", "com.tngtech.archunit:archunit-junit5:${catalog.version("archunit")}")
}

pmd {
    toolVersion = catalog.version("pmd")
    ruleSetFiles = files(harnessFile("config/quality/pmd/must.xml"))
    ruleSets = emptyList()
    rulesMinimumPriority = 5
}

sourceSets.configureEach {
    if (name != "main" && name != "test") return@configureEach
    val sourceSet = this
    val suffix = name.replaceFirstChar { it.uppercase() }
    val mustTask = tasks.named<Pmd>("pmd$suffix")
    mustTask.configure {
        isConsoleOutput = true
        reports.xml.required.set(true)
        reports.html.required.set(true)
    }
    val shouldTask = tasks.register<Pmd>("pmdShould$suffix") {
        group = "verification"
        description = "Reports PMD SHOULD violations in the $name Java sources."
        source(sourceSet.allJava)
        classpath = files(sourceSet.output, sourceSet.compileClasspath)
        ruleSetFiles = files(harnessFile("config/quality/pmd/should.xml"))
        ruleSets = emptyList()
        rulesMinimumPriority = 5
        ignoreFailures = false
        isConsoleOutput = true
        reports.xml.required.set(true)
        reports.html.required.set(true)
    }
    tasks.named("check") {
        dependsOn(shouldTask)
    }
}

spotless {
    java {
        target("src/*/java/**/*.java")
        palantirJavaFormat(catalog.version("palantir-java-format"))
    }
}

jacoco {
    toolVersion = catalog.version("jacoco")
}

val coverage = loadProperties("config/quality/coverage.properties")
val minimumLineCoverage = coverage.getProperty("line.minimum", "0.80").toBigDecimal()
val minimumBranchCoverage = coverage.getProperty("branch.minimum", "0.70").toBigDecimal()

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        exceptionFormat = TestExceptionFormat.FULL
    }
}

tasks.test {
    finalizedBy(tasks.jacocoTestReport)
}

val coverageExcludes = listOf(
    "**/*Application.class",
    "**/*Configuration.class",
    "**/generated/**",
)

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    classDirectories.setFrom(
        files(
            sourceSets.main.get().output.asFileTree.matching {
                exclude(coverageExcludes)
            },
        ),
    )
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    classDirectories.setFrom(
        files(
            sourceSets.main.get().output.asFileTree.matching {
                exclude(coverageExcludes)
            },
        ),
    )
    violationRules {
        rule {
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = minimumLineCoverage
            }
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = minimumBranchCoverage
            }
        }
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestCoverageVerification)
}

val pitest = extensions.getByType<info.solidsoft.gradle.pitest.PitestPluginExtension>()
pitest.pitestVersion = catalog.version("pitest")
pitest.junit5PluginVersion = catalog.version("pitest-junit5")
pitest.threads = 4
pitest.outputFormats = setOf("HTML", "XML")
pitest.timestampedReports = false
pitest.jvmArgs = listOf("-Djunit.jupiter.extensions.autodetection.enabled=false")

val configuredPitTargetClasses = providers.gradleProperty("harness.pitest.targetClasses")
val configuredPitTargetTests = providers.gradleProperty("harness.pitest.targetTests")
val configuredPitThreshold = providers.gradleProperty("harness.pitest.threshold")
project.afterEvaluate {
    var base = project.group.toString().trim()
    if (base.isEmpty()) {
        val source = sourceSets.main.get().allJava.files.firstOrNull { it.isFile }
        if (source != null) {
            base = Regex("""(?m)^\s*package\s+([A-Za-z_][\w.]*)""")
                .find(source.readText())
                ?.groupValues
                ?.get(1)
                .orEmpty()
        }
    }
    val pattern = if (base.isEmpty()) "*" else "$base.*"
    pitest.targetClasses = setOf(configuredPitTargetClasses.orElse(pattern).get())
    pitest.targetTests = setOf(configuredPitTargetTests.orElse(pattern).get())
    pitest.mutationThreshold = configuredPitThreshold.orElse("60").get().toInt()
}

tasks.withType<org.cyclonedx.gradle.CyclonedxAggregateTask>().configureEach {
    jsonOutput.set(layout.buildDirectory.file("reports/cyclonedx/bom.json"))
    xmlOutput.set(layout.buildDirectory.file("reports/cyclonedx/bom.xml"))
}

val verifyPolicyExceptions = tasks.register<VerifyPolicyExceptions>("verifyPolicyExceptions") {
    group = "verification"
    description = "Checks approved suppressions, Lombok ban, and JSpecify-only nullness annotations."
    rootDir.set(rootProject.layout.projectDirectory)
    registry.set(rootProject.layout.projectDirectory.file("config/quality/policy-exceptions.xml"))
    sources.from(provider { sourceSets.flatMap { it.allJava.files } })
    sourceSetOfFile.set(provider {
        val root = rootProject.layout.projectDirectory.asFile.toPath().toAbsolutePath().normalize()
        sourceSets.flatMap { set ->
            set.allJava.files.map { file ->
                root.relativize(file.toPath().toAbsolutePath().normalize()).toString().replace('\\', '/') to set.name
            }
        }.toMap()
    })
    today.set(provider { LocalDate.now().toString() })
    marker.set(layout.buildDirectory.file("harness/policy-exceptions.ok"))
}

tasks.check {
    dependsOn(verifyPolicyExceptions)
}

val generateArchitectureTest = tasks.register<GenerateArchitectureTest>("generateHarnessArchitectureTest") {
    group = "verification"
    description = "Generates the baseline ArchUnit test for this module."
    sources.from(sourceSets.main.get().allJava)
    outputDir.set(layout.buildDirectory.dir("generated/harness-archunit/java"))
}

sourceSets.named("test") {
    java.srcDir(generateArchitectureTest.flatMap { it.outputDir })
}

tasks.named("compileTestJava") {
    dependsOn(generateArchitectureTest)
}

tasks.named("verifyPolicyExceptions") {
    dependsOn(generateArchitectureTest)
}
