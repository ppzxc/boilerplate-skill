package io.github.ppzxc.harness.quality

import java.io.File
import java.nio.charset.StandardCharsets
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

abstract class GenerateArchitectureTest : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val packages = sources.files
            .filter { it.isFile && it.extension == "java" }
            .mapNotNull { file ->
                Regex("""(?m)^\s*package\s+([A-Za-z_][\w.]*)\s*;""")
                    .find(file.readText(StandardCharsets.UTF_8))
                    ?.groupValues
                    ?.get(1)
            }
            .toSortedSet()
        val outputRoot = outputDir.get().asFile
        outputRoot.deleteRecursively()
        if (packages.isEmpty()) return

        val roots = rootPackages(packages)
        val importPackages = roots.joinToString(", ") { "\"$it\"" }
        val cycleChecks = roots.mapIndexed { index, base ->
            val method = if (roots.size == 1) "noPackageCycles" else "noPackageCycles${index + 1}"
            """
            |    @Test
            |    void $method() {
            |        slices().matching("$base.(*)..")
            |                .should()
            |                .beFreeOfCycles()
            |                .allowEmptyShould(true)
            |                .check(CLASSES);
            |    }
            """.trimMargin()
        }.joinToString("\n\n")

        val source = """
            |package io.github.ppzxc.harness.archunit;
            |
            |import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;
            |import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION;
            |import static com.tngtech.archunit.library.GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;
            |import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
            |
            |import com.tngtech.archunit.core.domain.JavaClasses;
            |import com.tngtech.archunit.core.importer.ClassFileImporter;
            |import com.tngtech.archunit.core.importer.ImportOption;
            |import org.junit.jupiter.api.Test;
            |
            |class HarnessArchitectureTest {
            |    private static final JavaClasses CLASSES =
            |            new ClassFileImporter()
            |                    .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            |                    .importPackages($importPackages);
            |
            |    @Test
            |    void noFieldInjection() {
            |        NO_CLASSES_SHOULD_USE_FIELD_INJECTION.check(CLASSES);
            |    }
            |
            |    @Test
            |    void noStandardStreams() {
            |        NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS.check(CLASSES);
            |    }
            |
            |    @Test
            |    void noJavaUtilLogging() {
            |        NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING.check(CLASSES);
            |    }
            |
            |$cycleChecks
            |}
            |
            """.trimMargin()
        File(outputRoot, "io/github/ppzxc/harness/archunit/HarnessArchitectureTest.java").apply {
            parentFile.mkdirs()
            writeText(source, StandardCharsets.UTF_8)
        }
    }

    private fun rootPackages(packages: Set<String>): List<String> {
        val split = packages.map { it.split('.') }
        val prefixes = mutableListOf<String>()
        var index = 0
        while (true) {
            val values = split.mapNotNull { it.getOrNull(index) }.toSet()
            if (values.size != 1 || split.any { index >= it.size }) break
            prefixes += values.single()
            index++
        }
        if (prefixes.isNotEmpty()) return listOf(prefixes.joinToString("."))
        return packages.toList()
    }
}
