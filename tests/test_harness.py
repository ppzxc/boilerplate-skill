from __future__ import annotations

import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "scripts/harness.py"

spec = importlib.util.spec_from_file_location("harness", SCRIPT)
assert spec and spec.loader
harness = importlib.util.module_from_spec(spec)
spec.loader.exec_module(harness)


def make_gradle_project(root: Path, multi: bool = False) -> None:
    (root / "gradle/wrapper").mkdir(parents=True)
    (root / "gradle/wrapper/gradle-wrapper.properties").write_text(
        "distributionUrl=https\\://services.gradle.org/distributions/gradle-9.9.3-bin.zip\n",
        encoding="utf-8",
    )
    (root / "settings.gradle.kts").write_text(
        'pluginManagement {\n    repositories { gradlePluginPortal() }\n}\n\nrootProject.name = "sample"\n'
        + ('\ninclude("app")\n' if multi else ""),
        encoding="utf-8",
    )
    (root / "build.gradle.kts").write_text(
        "plugins {\n"
        '    id("org.springframework.boot") version "4.2.1"\n'
        '    id("io.spring.dependency-management") version "1.1.7"\n'
        "    java\n"
        "}\n\n"
        "java {\n    toolchain { languageVersion = JavaLanguageVersion.of(25) }\n}\n",
        encoding="utf-8",
    )
    (root / "src/main/java/com/example/App.java").parent.mkdir(parents=True)
    (root / "src/main/java/com/example/App.java").write_text(
        "package com.example;\n\npublic final class App {\n    private App() {}\n}\n",
        encoding="utf-8",
    )


class HarnessTests(unittest.TestCase):
    def test_inventory_detects_supported_boot_project(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            make_gradle_project(root)
            info = harness.inventory(root)
            self.assertTrue(info["supported"])
            self.assertEqual(info["build_system"], "gradle-kts")
            self.assertEqual(info["java_version"], "25")
            self.assertEqual(info["boot_version"], "4.2.1")
            self.assertEqual(info["modules"], [])

    def test_apply_is_idempotent_and_preserves_existing_files(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            make_gradle_project(root)
            (root / "AGENTS.md").write_text("# Existing rules\n\nKeep this.\n", encoding="utf-8")
            (root / "config/quality").mkdir(parents=True)
            (root / "config/quality/coverage.properties").write_text("line.minimum=0.99\n", encoding="utf-8")

            dry = harness.apply_overlay(root, dry_run=True, force=False)
            self.assertTrue(any(a["action"] == "copy" for a in dry["actions"]))
            self.assertFalse((root / "build-logic").exists())

            first = harness.apply_overlay(root, dry_run=False, force=False)
            self.assertIn("config/quality/coverage.properties", first["conflicts"])
            self.assertIn("id(\"harness.java-conventions\")", (root / "build.gradle.kts").read_text(encoding="utf-8"))
            self.assertIn('includeBuild("build-logic")', (root / "settings.gradle.kts").read_text(encoding="utf-8"))
            self.assertIn("Keep this.", (root / "AGENTS.md").read_text(encoding="utf-8"))
            self.assertIn(harness.MANAGED_HEADING, (root / "AGENTS.md").read_text(encoding="utf-8"))
            self.assertEqual((root / "CLAUDE.md").read_text(encoding="utf-8"), "# CLAUDE.md\n\n@AGENTS.md\n")
            self.assertEqual((root / "config/quality/coverage.properties").read_text(encoding="utf-8"), "line.minimum=0.99\n")
            self.assertFalse((root / "docs").exists())

            second = harness.apply_overlay(root, dry_run=False, force=False)
            self.assertEqual(second["conflicts"], ["config/quality/coverage.properties"])
            self.assertTrue(
                all(a["action"] == "skip" for a in second["actions"] if a["path"] != "config/quality/coverage.properties")
            )
            settings = (root / "settings.gradle.kts").read_text(encoding="utf-8")
            self.assertEqual(settings.count('includeBuild("build-logic")'), 1)
            build = (root / "build.gradle.kts").read_text(encoding="utf-8")
            self.assertEqual(build.count('id("harness.java-conventions")'), 1)

    def test_multi_module_patch_applies_to_java_subprojects(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            make_gradle_project(root, multi=True)
            harness.apply_overlay(root, dry_run=False, force=False)
            build = (root / "build.gradle.kts").read_text(encoding="utf-8")
            self.assertIn("subprojects {", build)
            self.assertIn('plugins.withId("java")', build)
            self.assertIn('apply(plugin = "harness.java-conventions")', build)
            self.assertIn('id("harness.java-conventions") apply false', build)

    def test_verify_reports_missing_and_passes_after_apply(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            make_gradle_project(root)
            before = harness.verify_overlay(root)
            self.assertFalse(before["ok"])
            harness.apply_overlay(root, dry_run=False, force=False)
            after = harness.verify_overlay(root)
            self.assertTrue(after["ok"], after["problems"])
            self.assertEqual(after["versions"]["errorprone"], "2.53.0")
            self.assertEqual(after["versions"]["jqwik"], "1.10.2")
            self.assertNotIn("instancio", after["versions"])
            self.assertIn(
                "net.jqwik:jqwik",
                (root / "build-logic/src/main/kotlin/harness.java-conventions.gradle.kts").read_text(encoding="utf-8"),
            )

    def test_unsupported_build_systems_are_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "pom.xml").write_text("<project/>\n", encoding="utf-8")
            info = harness.inventory(root)
            self.assertFalse(info["supported"])
            self.assertEqual(info["build_system"], "maven")
            with self.assertRaises(SystemExit):
                harness.apply_overlay(root, dry_run=False, force=False)

    def test_skill_metadata_and_manifests_are_portable(self) -> None:
        import json
        import re

        skill = ROOT
        self.assertTrue((ROOT / "SKILL.md").is_file())
        self.assertFalse((ROOT / "skills").exists())
        text = (skill / "SKILL.md").read_text(encoding="utf-8")
        self.assertTrue(text.startswith("---\n"))
        frontmatter = text.split("---\n", 2)[1]
        name = re.search(r"(?m)^name:\s*(\S+)$", frontmatter)
        description = re.search(r"(?m)^description:\s*(.+)$", frontmatter)
        self.assertIsNotNone(name)
        self.assertEqual(name.group(1), "java-spring-harness")
        self.assertIsNotNone(description)
        self.assertLessEqual(len(description.group(1)), 1024)
        for relative in (
            "references/toolchain.md",
            "references/spring-boot-4.md",
            "references/verification.md",
            "scripts/harness.py",
            "assets/overlay/gradle/harness.versions.toml",
        ):
            self.assertTrue((skill / relative).is_file(), relative)
        plugin = json.loads((ROOT / ".claude-plugin/plugin.json").read_text(encoding="utf-8"))
        marketplace = json.loads((ROOT / ".claude-plugin/marketplace.json").read_text(encoding="utf-8"))
        self.assertEqual(plugin["name"], "java-spring-harness")
        self.assertEqual(marketplace["plugins"][0]["name"], "java-spring-harness")
        for workflow in (skill / "assets/overlay/.github/workflows").glob("*.yml"):
            body = workflow.read_text(encoding="utf-8")
            for line in body.splitlines():
                if "uses:" in line and line.strip().startswith("- uses:"):
                    self.assertRegex(line, r"@[0-9a-f]{40}\b", f"{workflow.name}: {line}")


if __name__ == "__main__":
    unittest.main()
