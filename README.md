# boilerplate-skill

Single-skill repository for the `java-spring-harness` coding-agent skill.

The skill overlays a strict, pinned Java 25 / Spring Boot 4 quality harness onto an existing Gradle Kotlin DSL project:

- compiler warnings, Error Prone, NullAway + JSpecify
- PMD 7 MUST/SHOULD rule sets with scoped suppressions
- Spotless + Palantir Java Format
- ArchUnit baseline test generated per module, JUnit Jupiter, AssertJ, jqwik PBT
- JaCoCo coverage and PIT mutation testing
- CycloneDX SBOM, CodeQL, secret scanning, dependency scanning
- agent contract in `AGENTS.md` / `CLAUDE.md`

## Structure

```text
.
├── SKILL.md                 # agent workflow
├── references/              # loaded on demand
│   ├── toolchain.md
│   ├── spring-boot-4.md
│   └── verification.md
├── scripts/
│   └── harness.py           # inventory, apply, verify
├── assets/
│   ├── agents-block.md
│   └── overlay/             # files copied into the target project
└── tests/
    └── test_harness.py
```

The repository root is the skill root. It follows the Agent Skills open format (`SKILL.md` + `references/`, `scripts/`, `assets/`) so the same folder works in Claude Code, Codex, Cursor, Gemini CLI, OpenCode, and other tools that discover `.agents/skills/<name>/SKILL.md`.

## Install

### Claude Code plugin

The repository exposes a single-skill Claude Code plugin at `.claude-plugin/plugin.json` and `.claude-plugin/marketplace.json`:

```text
/plugin marketplace add ppzxc/boilerplate-skill
/plugin install java-spring-harness@boilerplate-skill
```

### Any agent using the `.agents/skills` convention

From this repository:

```bash
mkdir -p ~/.agents/skills
ln -sfn "$PWD" ~/.agents/skills/java-spring-harness
```

For a single project, link it into the project instead:

```bash
mkdir -p .agents/skills
ln -sfn /path/to/boilerplate-skill .agents/skills/java-spring-harness
```

Claude Code also reads `~/.claude/skills`; OpenCode additionally reads `.opencode/skills` and `~/.config/opencode/skills`. The skill itself contains no tool-specific paths or commands.

## Use

Ask the agent to apply the harness, for example:

```text
이 프로젝트에 java-spring-harness 스킬을 적용해줘.
```

From the skill repository:

```bash
python3 scripts/harness.py inventory .
python3 scripts/harness.py apply . --dry-run
python3 scripts/harness.py apply .
python3 scripts/harness.py verify .
./gradlew check
```

`apply` never overwrites a file that already exists with different content. It copies missing files, patches the root Gradle settings/build files, and reports conflicts for the agent to resolve.

## Supported target

- Gradle Kotlin DSL (`settings.gradle.kts`, `build.gradle.kts`)
- Java 25 toolchain
- Spring Boot 4.x (the overlay does not replace the project's Boot plugin or version)
- single-module and multi-module builds

The overlay was validated with Gradle 9.9.3, Temurin/OpenJDK 25, and Spring Boot 4.2.1. `./gradlew check`, the generated ArchUnit baseline test, `verifyPolicyExceptions`, `cyclonedxBom`, and `pitest` were run against the fixture.

Groovy Gradle builds and Maven are rejected in preflight in this version. Add adapters under `assets/overlay/` and `scripts/harness.py` rather than weakening the supported path.

## Validate this repository

```bash
python3 -m unittest discover -s tests -v
```

See `references/verification.md` for the manual end-to-end check.
