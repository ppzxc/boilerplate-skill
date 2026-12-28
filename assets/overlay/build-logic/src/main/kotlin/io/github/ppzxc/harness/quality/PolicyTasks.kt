package io.github.ppzxc.harness.quality

import com.sun.source.tree.AnnotationTree
import com.sun.source.tree.AssignmentTree
import com.sun.source.tree.ClassTree
import com.sun.source.tree.CompilationUnitTree
import com.sun.source.tree.IdentifierTree
import com.sun.source.tree.LiteralTree
import com.sun.source.tree.MemberSelectTree
import com.sun.source.tree.MethodTree
import com.sun.source.tree.ModifiersTree
import com.sun.source.tree.NewArrayTree
import com.sun.source.tree.Tree
import com.sun.source.tree.VariableTree
import com.sun.source.util.JavacTask
import com.sun.source.util.TreePath
import com.sun.source.util.TreePathScanner
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeParseException
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.tools.Diagnostic
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.ToolProvider
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element

data class PolicyApproval(
    val rule: String,
    val reason: String,
    val approvedBy: String,
    val reviewBy: String,
)

data class PolicyEntry(val path: String, val member: String, val approval: PolicyApproval)

data class RegistryResult(val entries: List<PolicyEntry>, val problems: List<String>)

data class Suppression(val path: String, val member: String, val rule: String)

data class SourceScanResult(val suppressions: Set<Suppression>, val problems: List<String>)

object PolicyRegistryParser {
    private val ENTRY_ATTRIBUTES = setOf("path", "member", "rule", "approvedBy", "reviewBy")

    fun parse(file: File): RegistryResult {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val root = factory.newDocumentBuilder().parse(file).documentElement
        val problems = mutableListOf<String>()
        val entries = mutableListOf<PolicyEntry>()
        if (root.tagName != "policyExceptions") {
            problems += "root element must be <policyExceptions>, was <${root.tagName}>"
        }
        val children = root.childNodes
        for (index in 0 until children.length) {
            val element = children.item(index) as? Element ?: continue
            if (element.tagName != "entry") {
                problems += "unknown element <${element.tagName}>; use <entry>"
                continue
            }
            val attributes = element.attributes
            for (attributeIndex in 0 until attributes.length) {
                val name = attributes.item(attributeIndex).nodeName
                if (name !in ENTRY_ATTRIBUTES) {
                    problems += "<entry> has unknown attribute '$name'"
                }
            }
            entries += PolicyEntry(
                path = element.getAttribute("path"),
                member = element.getAttribute("member"),
                approval = PolicyApproval(
                    rule = element.getAttribute("rule"),
                    reason = element.textContent.trim(),
                    approvedBy = element.getAttribute("approvedBy"),
                    reviewBy = element.getAttribute("reviewBy"),
                ),
            )
        }
        return RegistryResult(entries, problems)
    }
}

object SourcePolicyScanner {
    private val TYPE_ANNOTATION = Regex("@[\\w.]+(\\([^)]*\\))?\\s*")
    private val COMMENT_SUPPRESSION = Regex("//\\s*(NOPMD|noinspection)\\b")
    private val NULLNESS_ANNOTATIONS = setOf(
        "CheckForNull",
        "NonNull",
        "Nonnull",
        "NonNullApi",
        "NonNullFields",
        "NotNull",
        "NullMarked",
        "NullUnmarked",
        "Nullable",
        "ParametersAreNonnullByDefault",
        "UnknownNullability",
    )

    fun scan(files: Map<String, File>, sourceSetOf: (String) -> String): SourceScanResult {
        val found = linkedSetOf<Suppression>()
        val problems = mutableListOf<String>()
        files.forEach { (path, file) ->
            COMMENT_SUPPRESSION.findAll(file.readText(StandardCharsets.UTF_8)).forEach { match ->
                problems += "$path: comment-based suppression '${match.value}' is forbidden; use @SuppressWarnings with a policy exception"
            }
        }
        if (files.isEmpty()) return SourceScanResult(found, problems)

        val compiler = ToolProvider.getSystemJavaCompiler()
            ?: error("A JDK is required to scan Java sources")
        val diagnostics = DiagnosticCollector<JavaFileObject>()
        compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8).use { fileManager ->
            val byAbsolute = files.entries.associate { it.value.absoluteFile.toPath().normalize() to it.key }
            val units = fileManager.getJavaFileObjectsFromFiles(files.values)
            val task = compiler.getTask(null, fileManager, diagnostics, listOf("-proc:none"), null, units) as JavacTask
            for (unit in task.parse()) {
                val path = byAbsolute.getValue(File(unit.sourceFile.toUri()).toPath().normalize())
                Visitor(path, sourceSetOf(path), found, problems).scan(TreePath(unit), null)
            }
        }
        diagnostics.diagnostics
            .filter { it.kind == Diagnostic.Kind.ERROR }
            .forEach { problems += "${it.source?.name ?: "?"}:${it.lineNumber}: ${it.getMessage(null)}" }
        return SourceScanResult(found, problems)
    }

    private class Visitor(
        val path: String,
        val sourceSet: String,
        val found: MutableSet<Suppression>,
        val problems: MutableList<String>,
    ) : TreePathScanner<Void?, Void?>() {
        private val classNames = ArrayDeque<String>()
        private var memberName: String? = null
        private var inMemberClass = true

        private fun key() = classNames.joinToString(".") + (memberName?.let { "#$it" } ?: "")

        override fun visitCompilationUnit(node: CompilationUnitTree, p: Void?): Void? {
            node.imports.forEach { import ->
                val imported = import.qualifiedIdentifier.toString()
                if (imported.startsWith("lombok.")) {
                    problems += "$path ${key()}: Lombok is forbidden ($imported)"
                }
                val simple = imported.substringAfterLast('.')
                val packageName = imported.substringBeforeLast('.', "")
                if (simple in NULLNESS_ANNOTATIONS && packageName != "org.jspecify.annotations") {
                    problems += "$path ${key()}: use JSpecify nullness annotations instead of $imported"
                }
            }
            node.packageAnnotations.forEach { check(it) }
            node.module?.annotations?.forEach { check(it) }
            return super.visitCompilationUnit(node, p)
        }

        override fun visitClass(node: ClassTree, p: Void?): Void? {
            val parent = currentPath.parentPath.leaf
            val memberLevel = parent is CompilationUnitTree || (parent is ClassTree && inMemberClass)
            val savedMember = memberName
            val savedInMember = inMemberClass
            if (memberLevel) {
                classNames.addLast(node.simpleName.toString())
                memberName = null
            }
            inMemberClass = memberLevel
            check(node.modifiers)
            try {
                return super.visitClass(node, p)
            } finally {
                if (memberLevel) classNames.removeLast()
                memberName = savedMember
                inMemberClass = savedInMember
            }
        }

        override fun visitMethod(node: MethodTree, p: Void?): Void? {
            val saved = memberName
            if (inMemberClass) memberName = signature(node)
            check(node.modifiers)
            try {
                return super.visitMethod(node, p)
            } finally {
                memberName = saved
            }
        }

        override fun visitVariable(node: VariableTree, p: Void?): Void? {
            val field = inMemberClass && currentPath.parentPath.leaf is ClassTree
            val saved = memberName
            if (field) memberName = node.name.toString()
            check(node.modifiers)
            try {
                return super.visitVariable(node, p)
            } finally {
                memberName = saved
            }
        }

        private fun signature(node: MethodTree): String =
            node.name.toString() + node.parameters.joinToString(",", "(", ")") {
                TYPE_ANNOTATION.replace(it.type.toString(), "").replace(" ", "")
            }

        private fun check(modifiers: ModifiersTree) = modifiers.annotations.forEach { check(it) }

        private fun check(annotation: AnnotationTree) {
            val name = when (val type = annotation.annotationType) {
                is IdentifierTree -> type.name.toString()
                is MemberSelectTree -> type.toString()
                else -> type.toString()
            }
            if (name == "SuppressWarnings" || name == "java.lang.SuppressWarnings") {
                val argument = annotation.arguments.singleOrNull()
                val value = (argument as? AssignmentTree)?.expression ?: argument
                val values = when (value) {
                    is NewArrayTree -> value.initializers.orEmpty()
                    null -> emptyList()
                    else -> listOf(value)
                }
                for (item in values) {
                    val literal = (item as? LiteralTree)?.value as? String
                    if (literal == null) {
                        problems += "$path ${key()}: @SuppressWarnings value must be a string literal"
                    } else if (literal == "PMD") {
                        problems += "$path ${key()}: blanket PMD suppression is forbidden"
                    } else {
                        found += Suppression(path, key(), literal)
                    }
                }
            }
            if (name.startsWith("lombok.")) {
                problems += "$path ${key()}: Lombok annotation is forbidden ($name)"
            }
            if (annotation.annotationType is MemberSelectTree &&
                name.substringAfterLast('.') in NULLNESS_ANNOTATIONS &&
                !name.startsWith("org.jspecify.annotations.")
            ) {
                problems += "$path ${key()}: use JSpecify nullness annotations instead of $name"
            }
        }
    }
}

abstract class VerifyPolicyExceptions : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val registry: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val sourceSetOfFile: MapProperty<String, String>

    @get:Input
    abstract val today: Property<String>

    @get:Internal
    abstract val rootDir: DirectoryProperty

    @get:OutputFile
    abstract val marker: RegularFileProperty

    @TaskAction
    fun verify() {
        val root = rootDir.get().asFile.toPath().toAbsolutePath().normalize()
        val files = sources.files
            .filter { it.isFile && it.extension == "java" }
            .associateBy { root.relativize(it.toPath().toAbsolutePath().normalize()).toString().replace('\\', '/') }
        val owners = sourceSetOfFile.get()
        val scan = SourcePolicyScanner.scan(files) { owners[it].orEmpty() }
        val parsed = PolicyRegistryParser.parse(registry.get().asFile)
        val runDate = LocalDate.parse(today.get())
        val problems = buildList {
            addAll(parsed.problems)
            addAll(scan.problems)
            addAll(validateRegistry(parsed.entries, scan.suppressions, registry.get().asFile.name, runDate))
        }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "Policy exception registry (${registry.get().asFile.name}) verification failed:\n" +
                    problems.joinToString("\n") { "  - $it" },
            )
        }
        marker.get().asFile.apply {
            parentFile.mkdirs()
            writeText("ok\n")
        }
    }

    private fun validateRegistry(
        entries: List<PolicyEntry>,
        found: Set<Suppression>,
        registryName: String,
        today: LocalDate,
    ): List<String> {
        val problems = mutableListOf<String>()
        val keys = mutableSetOf<Triple<String, String, String>>()
        for (entry in entries) {
            val approval = entry.approval
            val label = "entry ${entry.path} ${entry.member} ${approval.rule}"
            if (entry.path.isBlank()) problems += "$label: path is required"
            if (entry.member.isBlank()) problems += "$label: member is required"
            if (approval.rule.isBlank()) problems += "$label: rule is required"
            if (approval.rule == "PMD") problems += "$label: blanket PMD exceptions are forbidden"
            if (approval.reason.isBlank()) problems += "$label: reason is required"
            if (approval.approvedBy.isBlank()) problems += "$label: approvedBy is required"
            try {
                val review = LocalDate.parse(approval.reviewBy)
                if (review.isBefore(today)) problems += "$label: reviewBy ${approval.reviewBy} has expired"
                if (review.isAfter(today.plusYears(1))) {
                    problems += "$label: reviewBy ${approval.reviewBy} is more than 1 year away"
                }
            } catch (_: DateTimeParseException) {
                problems += "$label: reviewBy '${approval.reviewBy}' is not an ISO-8601 date"
            }
            if (!keys.add(Triple(entry.path, entry.member, approval.rule))) {
                problems += "duplicate $label"
            }
        }
        for (suppression in found) {
            val label = "${suppression.path} ${suppression.member} ${suppression.rule}"
            if (Triple(suppression.path, suppression.member, suppression.rule) !in keys) {
                problems += "$label: suppression has no entry in $registryName"
            }
        }
        return problems
    }
}
