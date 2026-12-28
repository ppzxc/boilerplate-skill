---
name: java-spring-harness
description: Apply, refresh, or audit the boilerplate Java 25 / Spring Boot 4 engineering-quality harness on an existing Gradle project. Use when asked to add or standardize static analysis, dynamic verification, property-based tests, CI gates, or AI coding constraints: Error Prone, NullAway, JSpecify, PMD, Spotless, ArchUnit, JUnit, jqwik, JaCoCo, PIT mutation testing, CodeQL, secret scanning, dependency scanning, policy exceptions, or AGENTS.md quality rules.
metadata:
  author: ppzxc
  version: "0.1.0"
---

# Java Spring Harness

Overlay the versioned quality harness in `assets/overlay/` onto a target repository, then prove it with the target's real Gradle build. The overlay is tool-versioned and portable; it does not replace the target's Spring Boot version or application design.

## Preconditions

Read `references/toolchain.md` before changing a rule or explaining a gate. Read `references/spring-boot-4.md` when the target uses Spring annotations, dependency injection, configuration, or Boot 4 conventions. Read `references/verification.md` before reporting results.

Run scripts with this skill's absolute directory. Paths inside the skill are relative to it.

## Workflow

1. **Inventory the target.** Do not edit yet.
   - Run `python3 <skill-dir>/scripts/harness.py inventory <target> --json`.
   - Confirm `supported` is true. Stop and report the adapter gap when the target is Maven or Groovy Gradle DSL instead of forcing a partial overlay.
   - Capture the existing modules, CI, quality tools, dirty files, and Java/Boot versions in the working notes.

2. **Dry-run the overlay.**
   - Run `python3 <skill-dir>/scripts/harness.py apply <target> --dry-run`.
   - Review every `copy`, `patch`, `skip`, and `conflict` line.

3. **Apply the overlay.**
   - Run `python3 <skill-dir>/scripts/harness.py apply <target>`.
   - Resolve conflicts by merging the target's intent into the overlay's config, never by deleting the target's file. Existing workflows or build config may be more specific; keep both behaviors where possible.
   - The script patches `settings.gradle.kts` and `build.gradle.kts` with `harness:begin` / `harness:end` markers for multi-module builds. Review the diff.

4. **Finish integration points the generic overlay cannot know.**
   - Add any project-specific ArchUnit tests in the test source set. The convention plugin generates and runs a baseline ArchUnit test for every Java module, covering field injection, standard streams, `java.util.logging`, and package cycles.
   - If the project has multiple modules, confirm every Java subproject receives `harness.java-conventions` and every non-Java module is untouched.
   - If the target already has tests, use its existing JUnit/Spring test setup. Do not add duplicate dependencies with conflicting versions.
   - Keep `.github/workflows/*` triggers aligned with the target's default branch. The overlay assumes `main`.

5. **Run the fast gate.**
   - Run `./gradlew spotlessApply` only if fixing formatting is in scope; otherwise run `./gradlew check`.
   - For a Boot app, also run the project's existing test task if `check` does not exercise it: `./gradlew test`.
   - Use `--continue` when collecting multiple independent failures.
   - Fix root causes. Do not disable a rule, exclude a source set, weaken a severity, or attach `@SuppressWarnings` without an approved registry entry.
   - Suppressions live in `config/quality/policy-exceptions.xml` with `rule`, `reason`, `approvedBy`, and an ISO-8601 `reviewBy` no more than one year away. The key is shown in the build failure as `<path> <member> <rule>`.

6. **Handle legacy debt deliberately.**
   - Existing violations are not permission to weaken the harness. Record the failing rules and files, fix what is in scope, and report the remaining debt.
   - If the target has pre-existing violations outside the change scope, create the smallest approved policy exceptions or report the onboarding gap. Do not mass-suppress rules or switch `harness.werror=false` permanently.

7. **Verify the installed files and report.**
   - Run `python3 <skill-dir>/scripts/harness.py verify <target>`.
   - Run the real `./gradlew check` command again after the last edit.
   - Report using `references/verification.md`: target, files applied/patched, commands actually run, results, remaining risks, and unresolved approvals. Never claim a command passed unless its output was observed.

## Rules that are not negotiable

- The harness applies to both `main` and `test` sources. Test code is where weak assertions and hidden suppressions otherwise accumulate.
- No comment-based suppression (`// NOPMD`, `//noinspection`), blanket `@SuppressWarnings("PMD")`, Lombok, or non-JSpecify nullness annotations.
- Keep tool versions in `gradle/harness.versions.toml`. Do not scatter version literals into module build files.
- CI must run the same `./gradlew check` as the agent. A workflow file that only exists is not a gate.
- Do not copy the reference repositories wholesale. The overlay contains only the portable harness; Spring application code stays in the target.

## Failure handling

- If the target cannot resolve Java 25, stop at inventory or report the toolchain gap. Do not downgrade the target's language version silently.
- If `check` fails on a rule that conflicts with a framework requirement, add a narrow registry entry with a reason and reviewer. Do not edit the rule set in place.
- If a tool is not compatible with the target's Spring Boot/Gradle version, report the exact versions and remove no gate silently. Use the compatibility notes in `references/spring-boot-4.md` and `references/toolchain.md`.
