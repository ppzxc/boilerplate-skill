#!/usr/bin/env python3
from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any

SKILL_ROOT = Path(__file__).resolve().parent.parent
OVERLAY = SKILL_ROOT / "assets" / "overlay"
AGENTS_BLOCK = SKILL_ROOT / "assets" / "agents-block.md"
MANAGED_HEADING = "## Quality harness"


def rel(path: Path, root: Path) -> str:
    return path.relative_to(root).as_posix()


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def write_text(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def overlay_files() -> list[Path]:
    if not OVERLAY.is_dir():
        raise SystemExit(f"Overlay directory not found: {OVERLAY}")
    return sorted(p for p in OVERLAY.rglob("*") if p.is_file())


def find_one(target: Path, names: list[str]) -> Path | None:
    for name in names:
        path = target / name
        if path.is_file():
            return path
    return None


def parse_modules(settings_text: str, groovy: bool = False) -> list[str]:
    modules: list[str] = []
    if groovy:
        for match in re.finditer(r"(?m)^\s*include\s+([^\n]+)", settings_text):
            modules.extend(re.findall(r"['\"]([^'\"]+)['\"]", match.group(1)))
    else:
        for match in re.finditer(r"(?s)\binclude\s*\(([^)]*)\)", settings_text):
            modules.extend(re.findall(r"['\"]([^'\"]+)['\"]", match.group(1)))
    seen: set[str] = set()
    result: list[str] = []
    for module in modules:
        if module not in seen:
            seen.add(module)
            result.append(module)
    return result


def detect_version(texts: list[str], patterns: list[str]) -> str | None:
    for text in texts:
        for pattern in patterns:
            match = re.search(pattern, text)
            if match:
                return match.group(1)
    return None


def scan_text_files(target: Path, max_depth: int = 5) -> dict[str, str]:
    texts: dict[str, str] = {}
    for path in sorted(target.rglob("*")):
        if not path.is_file() or ".git" in path.parts or "build" in path.parts or ".gradle" in path.parts:
            continue
        if len(path.relative_to(target).parts) > max_depth:
            continue
        if path.suffix in {".kts", ".gradle", ".toml", ".properties", ".yml", ".yaml", ".xml"}:
            try:
                texts[rel(path, target)] = read_text(path)
            except (OSError, UnicodeDecodeError):
                continue
    return texts


def inventory(target: Path) -> dict[str, Any]:
    target = target.resolve()
    if not target.is_dir():
        raise SystemExit(f"Target directory not found: {target}")

    settings_kts = target / "settings.gradle.kts"
    settings_groovy = target / "settings.gradle"
    build_kts = target / "build.gradle.kts"
    build_groovy = target / "build.gradle"
    pom = target / "pom.xml"

    if settings_kts.is_file() and build_kts.is_file():
        build_system = "gradle-kts"
    elif pom.is_file():
        build_system = "maven"
    elif settings_groovy.is_file() or build_groovy.is_file():
        build_system = "gradle-groovy"
    else:
        build_system = "unknown"

    supported = build_system == "gradle-kts"
    texts = scan_text_files(target)
    all_text = "\n".join(texts.values())

    modules: list[str] = []
    if settings_kts.is_file():
        modules = parse_modules(read_text(settings_kts))
    elif settings_groovy.is_file():
        modules = parse_modules(read_text(settings_groovy), groovy=True)

    wrapper_props = target / "gradle/wrapper/gradle-wrapper.properties"
    gradle_version = None
    if wrapper_props.is_file():
        match = re.search(r"gradle-[^/]+-bin\.zip", read_text(wrapper_props))
        if match:
            gradle_version = match.group(0).removesuffix("-bin.zip")

    java_version = detect_version(
        list(texts.values()) + [all_text],
        [
            r"JavaLanguageVersion\.of\(\s*(\d+)\s*\)",
            r"languageVersion\.set\(\s*JavaLanguageVersion\.of\(\s*(\d+)\s*\)",
            r"options\.release(?:\.set)?\(\s*(\d+)\s*\)",
            r"sourceCompatibility\s*=\s*['\"]?(?:JavaVersion\.VERSION_)?(\d+)",
            r"java\.version\s*=\s*(\d+)",
        ],
    )
    boot_version = detect_version(
        list(texts.values()),
        [
            r"id\(\s*['\"]org\.springframework\.boot['\"]\s*\)\s*version\s*['\"]([^'\"]+)['\"]",
            r"org\.springframework\.boot['\"]\s*\)\s*version\s*['\"]([^'\"]+)['\"]",
            r"(?m)^\s*spring-boot\s*=\s*['\"]([^'\"]+)['\"]",
            r"org\.springframework\.boot:spring-boot-gradle-plugin:([^'\"\s]+)",
        ],
    )

    tool_markers = {
        "errorprone": r"errorprone|error_prone",
        "nullaway": r"nullaway",
        "pmd": r"\bpmd\b",
        "spotless": r"spotless",
        "jacoco": r"jacoco",
        "pitest": r"pitest",
        "archunit": r"archunit",
        "jqwik": r"jqwik",
        "codeql": r"codeql",
        "gitleaks": r"gitleaks",
        "trivy": r"trivy",
        "qodana": r"qodana",
        "spotbugs": r"spotbugs",
        "checkstyle": r"checkstyle",
    }
    lower = all_text.lower()
    existing_tools = {name: bool(re.search(pattern, lower)) for name, pattern in tool_markers.items()}

    workflows = target / ".github/workflows"
    workflow_names = sorted(p.name for p in workflows.glob("*.yml")) if workflows.is_dir() else []
    workflow_names += sorted(p.name for p in workflows.glob("*.yaml")) if workflows.is_dir() else []

    git_dirty = False
    git_branch = None
    if (target / ".git").exists():
        try:
            status = subprocess.run(
                ["git", "-C", str(target), "status", "--porcelain"],
                capture_output=True,
                text=True,
                timeout=10,
                check=False,
            )
            git_dirty = bool(status.stdout.strip())
            branch = subprocess.run(
                ["git", "-C", str(target), "rev-parse", "--abbrev-ref", "HEAD"],
                capture_output=True,
                text=True,
                timeout=10,
                check=False,
            )
            git_branch = branch.stdout.strip() or None
        except (OSError, subprocess.SubprocessError):
            pass

    existing = {
        "build_logic": (target / "build-logic").exists(),
        "quality_config": (target / "config/quality").exists(),
        "quality_workflow": (target / ".github/workflows/quality.yml").exists(),
        "codeql_workflow": (target / ".github/workflows/codeql.yml").exists(),
        "agents_block": (target / "AGENTS.md").is_file()
        and MANAGED_HEADING in read_text(target / "AGENTS.md"),
        "settings_include_build": bool(
            settings_kts.is_file()
            and re.search(r"includeBuild\(\s*['\"]build-logic['\"]\s*\)", read_text(settings_kts))
        ),
    }

    return {
        "target": str(target),
        "build_system": build_system,
        "supported": supported,
        "gradle_version": gradle_version,
        "java_version": java_version,
        "boot_version": boot_version,
        "modules": modules,
        "multi_module": bool(modules),
        "existing_tools": existing_tools,
        "workflows": powered_workflows(workflow_names),
        "existing_harness": existing,
        "git_branch": git_branch,
        "git_dirty": git_dirty,
        "unsupported_reason": None
        if supported
        else f"Only Gradle Kotlin DSL is supported in v0.1 (detected: {build_system}).",
    }


def powered_workflows(names: list[str]) -> list[str]:
    return names


def ensure_settings_include_build(text: str) -> tuple[str, bool]:
    if re.search(r"includeBuild\(\s*['\"]build-logic['\"]\s*\)", text):
        return text, False
    match = re.search(r"pluginManagement\s*\{", text)
    if match:
        insert_at = match.end()
        return text[:insert_at] + '\n    includeBuild("build-logic")' + text[insert_at:], True
    return 'pluginManagement {\n    includeBuild("build-logic")\n}\n\n' + text, True


def ensure_build_plugin(text: str, multi_module: bool) -> tuple[str, bool]:
    changed = False
    if multi_module:
        if not re.search(r"id\(\s*['\"]harness\.java-conventions['\"]\s*\)", text):
            line = '\n    id("harness.java-conventions") apply false'
            match = re.search(r"plugins\s*\{", text)
            if match:
                text = text[: match.end()] + line + text[match.end() :]
            else:
                text = 'plugins {\n    id("harness.java-conventions") apply false\n}\n\n' + text
            changed = True
        if not re.search(r"plugins\.withId\(\s*['\"]java['\"]\s*\)", text):
            block = (
                "\nif (plugins.hasPlugin(\"java\")) {\n"
                "    apply(plugin = \"harness.java-conventions\")\n"
                "}\n"
                "subprojects {\n"
                "    plugins.withId(\"java\") {\n"
                "        apply(plugin = \"harness.java-conventions\")\n"
                "    }\n"
                "}\n"
            )
            text = text.rstrip() + "\n" + block
            changed = True
        return text, changed
    if re.search(r"id\(\s*['\"]harness\.java-conventions['\"]\s*\)", text):
        return text, False
    match = re.search(r"plugins\s*\{", text)
    if match:
        insert_at = match.end()
        return text[:insert_at] + '\n    id("harness.java-conventions")' + text[insert_at:], True
    return 'plugins {\n    id("harness.java-conventions")\n}\n\n' + text, True


def merge_managed_block(path: Path, block: str, dry_run: bool) -> str:
    if path.is_file():
        original = read_text(path)
        lines = original.splitlines(keepends=True)
        start = next((index for index, line in enumerate(lines) if line.strip() == MANAGED_HEADING), None)
        if start is not None:
            end = next(
                (index for index in range(start + 1, len(lines)) if lines[index].startswith("## ")),
                len(lines),
            )
            replacement = block.strip() + "\n" + ("\n" if end < len(lines) else "")
            updated = "".join(lines[:start]) + replacement + "".join(lines[end:])
            status = "unchanged" if updated == original else "patched"
            if updated != original and not dry_run:
                write_text(path, updated)
            return status
        separator = "" if original.endswith("\n\n") else ("\n" if original.endswith("\n") else "\n\n")
        updated = original + separator + block.strip() + "\n"
        if not dry_run:
            write_text(path, updated)
        return "patched"
    if not dry_run:
        write_text(path, block.strip() + "\n")
    return "copy"


def apply_overlay(target: Path, dry_run: bool, force: bool) -> dict[str, Any]:
    target = target.resolve()
    info = inventory(target)
    if not info["supported"]:
        raise SystemExit(f"Unsupported target: {info['unsupported_reason']}")

    actions: list[dict[str, str]] = []
    backup_root = target / ".harness" / "backups"

    for source in overlay_files():
        relative = rel(source, OVERLAY)
        destination = target / relative
        if not destination.exists():
            actions.append({"action": "copy", "path": relative})
            if not dry_run:
                destination.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(source, destination)
            continue
        if destination.is_file() and destination.read_bytes() == source.read_bytes():
            actions.append({"action": "skip", "path": relative})
            continue
        if force:
            actions.append({"action": "overwrite", "path": relative})
            if not dry_run:
                backup = backup_root / relative
                backup.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(destination, backup)
                shutil.copy2(source, destination)
        else:
            actions.append({"action": "conflict", "path": relative})

    settings_path = target / "settings.gradle.kts"
    settings_text = read_text(settings_path)
    updated_settings, settings_changed = ensure_settings_include_build(settings_text)
    if settings_changed:
        actions.append({"action": "patch", "path": "settings.gradle.kts"})
        if not dry_run:
            write_text(settings_path, updated_settings)
    else:
        actions.append({"action": "skip", "path": "settings.gradle.kts"})

    build_path = target / "build.gradle.kts"
    build_text = read_text(build_path)
    updated_build, build_changed = ensure_build_plugin(build_text, info["multi_module"])
    if build_changed:
        actions.append({"action": "patch", "path": "build.gradle.kts"})
        if not dry_run:
            write_text(build_path, updated_build)
    else:
        actions.append({"action": "skip", "path": "build.gradle.kts"})

    block = read_text(AGENTS_BLOCK)
    for name in ("AGENTS.md", "CLAUDE.md"):
        path = target / name
        if name == "CLAUDE.md":
            if not path.exists():
                actions.append({"action": "copy", "path": name})
                if not dry_run:
                    write_text(path, "# CLAUDE.md\n\n@AGENTS.md\n")
                continue
            if "@AGENTS.md" in read_text(path):
                actions.append({"action": "skip", "path": name})
                continue
        status = merge_managed_block(path, block, dry_run)
        if status != "unchanged":
            actions.append({"action": status, "path": name})
        else:
            actions.append({"action": "skip", "path": name})

    return {
        "target": str(target),
        "dry_run": dry_run,
        "actions": actions,
        "conflicts": [a["path"] for a in actions if a["action"] == "conflict"],
    }


def verify_overlay(target: Path) -> dict[str, Any]:
    target = target.resolve()
    info = inventory(target)
    problems: list[str] = []
    if not info["supported"]:
        problems.append(info["unsupported_reason"] or "Unsupported target")

    missing: list[str] = []
    for source in overlay_files():
        relative = rel(source, OVERLAY)
        if not (target / relative).is_file():
            missing.append(relative)
    if missing:
        problems.append(f"Missing overlay files: {', '.join(missing[:10])}" + (" ..." if len(missing) > 10 else ""))

    settings_path = target / "settings.gradle.kts"
    build_path = target / "build.gradle.kts"
    if settings_path.is_file() and not info["existing_harness"]["settings_include_build"]:
        problems.append("settings.gradle.kts does not include build-logic")
    if build_path.is_file():
        build_text = read_text(build_path)
        if not re.search(r"harness\.java-conventions", build_text):
            problems.append("build.gradle.kts does not apply harness.java-conventions")
    for name in ("AGENTS.md", "CLAUDE.md"):
        path = target / name
        if name == "CLAUDE.md":
            if not path.exists():
                problems.append("CLAUDE.md is missing")
            elif MANAGED_HEADING not in read_text(path) and "@AGENTS.md" not in read_text(path):
                problems.append("CLAUDE.md has neither the harness block nor @AGENTS.md")
        elif not path.exists() or MANAGED_HEADING not in read_text(path):
            problems.append("AGENTS.md is missing the harness block")

    versions_path = target / "gradle/harness.versions.toml"
    versions: dict[str, str] = {}
    if versions_path.is_file():
        section = ""
        for line in read_text(versions_path).splitlines():
            stripped = line.strip()
            if not stripped or stripped.startswith("#"):
                continue
            if stripped.startswith("[") and stripped.endswith("]"):
                section = stripped[1:-1].strip()
                continue
            if section != "versions" or "=" not in line:
                continue
            key, value = line.split("=", 1)
            versions[key.strip()] = value.strip().strip('"')

    result = {
        "target": str(target),
        "ok": not problems,
        "problems": problems,
        "versions": versions,
        "info": info,
    }
    return result


def print_inventory(info: dict[str, Any]) -> None:
    print(f"target: {info['target']}")
    print(f"build system: {info['build_system']} (supported={info['supported']})")
    if info["unsupported_reason"]:
        print(f"reason: {info['unsupported_reason']}")
    print(f"gradle: {info['gradle_version'] or 'unknown'}")
    print(f"java: {info['java_version'] or 'unknown'}")
    print(f"spring boot: {info['boot_version'] or 'unknown'}")
    print(f"modules: {', '.join(info['modules']) if info['modules'] else 'single-module'}")
    print(f"workflows: {', '.join(info['workflows']) if info['workflows'] else 'none'}")
    tools = [name for name, present in info["existing_tools"].items() if present]
    print(f"existing tool markers: {', '.join(tools) if tools else 'none'}")
    print(f"git: {info['git_branch'] or 'not a git repository'} (dirty={info['git_dirty']})")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)

    inventory_parser = sub.add_parser("inventory", help="Inspect a target project without editing it.")
    inventory_parser.add_argument("target")
    inventory_parser.add_argument("--json", action="store_true")

    apply_parser = sub.add_parser("apply", help="Copy or patch the overlay into a target project.")
    apply_parser.add_argument("target")
    apply_parser.add_argument("--dry-run", action="store_true")
    apply_parser.add_argument("--force", action="store_true", help="Back up and overwrite conflicting files.")

    verify_parser = sub.add_parser("verify", help="Check that the overlay is installed.")
    verify_parser.add_argument("target")
    verify_parser.add_argument("--json", action="store_true")

    args = parser.parse_args(argv)

    if args.command == "inventory":
        info = inventory(Path(args.target))
        if args.json:
            print(json.dumps(info, indent=2, ensure_ascii=False))
        else:
            print_inventory(info)
        return 0

    if args.command == "apply":
        result = apply_overlay(Path(args.target), dry_run=args.dry_run, force=args.force)
        for action in result["actions"]:
            print(f"{action['action']:9} {action['path']}")
        if result["conflicts"]:
            print(f"\n{len(result['conflicts'])} conflict(s) left untouched. Merge them deliberately or rerun with --force to back up and overwrite.")
        print(f"\ndry-run={result['dry_run']} target={result['target']}")
        return 0

    if args.command == "verify":
        result = verify_overlay(Path(args.target))
        if args.json:
            print(json.dumps(result, indent=2, ensure_ascii=False))
        else:
            print(f"target: {result['target']}")
            print(f"ok: {result['ok']}")
            for problem in result["problems"]:
                print(f"problem: {problem}")
            if result["versions"]:
                print(f"harness versions: {json.dumps(result['versions'], ensure_ascii=False)}")
        return 0 if result["ok"] else 1

    return 2


if __name__ == "__main__":
    raise SystemExit(main())
