package io.github.ppzxc.harness

import java.io.File
import java.nio.charset.StandardCharsets

class HarnessCatalog private constructor(private val versions: Map<String, String>) {
    fun version(name: String): String =
        versions[name] ?: error("Missing version '$name' in gradle/harness.versions.toml")

    companion object {
        fun load(file: File): HarnessCatalog {
            require(file.isFile) { "Missing harness version catalog: ${file.path}" }
            var section = ""
            val versions = linkedMapOf<String, String>()
            file.readLines(StandardCharsets.UTF_8).forEach { raw ->
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) return@forEach
                if (line.startsWith("[") && line.endsWith("]")) {
                    section = line.drop(1).dropLast(1).trim()
                    return@forEach
                }
                if (section == "versions" && line.contains('=')) {
                    val key = line.substringBefore('=').trim()
                    val value = line.substringAfter('=').trim().trim('"')
                    versions[key] = value
                }
            }
            return HarnessCatalog(versions)
        }
    }
}
