# Toolchain reference

The overlay targets Java 25 and Gradle Kotlin DSL. Spring Boot 4 is managed by the target; the harness never upgrades or replaces `org.springframework.boot`.

## Single source of versions

`gradle/harness.versions.toml` is the only place for harness tool versions. The included `build-logic` build reads it through its own version catalog and the convention plugin reads the same file for target-project dependencies. Change a version there and rerun `./gradlew check`; never add a version literal to a module build file.

Pinned defaults:

| Tool | Responsibility | Default behavior |
|---|---|---|
| Java compiler | language/type warnings, `-parameters` | `--release 25`, `-Xlint:all,-options,-processing`, `-Werror` on main |
| Error Prone | AST/type defects | explicit checks from `config/quality/errorprone/checks.cfg` are `ERROR` |
| NullAway + JSpecify | nullness contract | `OnlyNullMarked=true`, explicit `@NullMarked` required in main |
| PMD 7 | bugs, design, style, security rules | MUST rules on `main`+`test`; SHOULD rules on `main`+`test`, both fail `check` |
| Spotless + Palantir Java Format | format and import order | `spotlessCheck` on `check`; `spotlessApply` is an explicit edit |
| Gradle source policy task | suppression registry, Lombok ban, JSpecify-only imports | fails on unregistered/expired suppressions and forbidden sources |
| ArchUnit | architecture/package/type rules | dependency provided; adapt the project test template to real packages |
| JUnit Jupiter + AssertJ + jqwik | unit tests and property-based tests | test dependencies added; jqwik runs through JUnit Platform; Boot's existing test stack is kept |
| JaCoCo | line/branch coverage | thresholds in `config/quality/coverage.properties`, enforced by `check`; excludes `*Application`, `*Configuration`, and generated classes |
| PIT | mutation score | not in `check`; run `./gradlew pitest` locally or in the scheduled workflow |
| CycloneDX | resolved dependency SBOM | `cyclonedxBom` task per Java module |
| CodeQL | semantic SAST | separate workflow, `build-mode: none` for Java/Kotlin |
| Trivy | SCA over SBOM | fails on HIGH/CRITICAL findings from the dependency-scan workflow |
| Gitleaks | secret scan | installed at a pinned version in the secret-scan workflow |

## Rule ownership and scope

- **Compiler + Error Prone + NullAway:** correctness that a type-aware check can prove. Keep explicit check severities in `config/quality/errorprone/checks.cfg` and `config/quality/nullaway/options.cfg`.
- **PMD:** mechanical style, maintainability, and security rules. `must.xml` is the blocking baseline; `should.xml` adds review-worthy design and style checks. The overlay keeps both as blocking gates because agent-generated code should not add debt.
- **Spotless:** formatting only. Do not use it as a semantic lint gate. Do not run `spotlessApply` as a substitute for understanding a failing check.
- **Source policy task:** catches source constructs the other tools cannot reliably tie to an approval record. It parses Java ASTs with the JDK compiler API, checks every `@SuppressWarnings` value against `config/quality/policy-exceptions.xml`, rejects blanket `PMD` suppressions, comment-based suppressions, `lombok.` imports/annotations, and non-JSpecify nullness imports.
- **ArchUnit:** every Java module gets a generated `HarnessArchitectureTest` in its test source set, wired into `test`/`check`. It derives the module package root from main sources and enforces no field injection, no standard streams, no `java.util.logging`, and package cycles. Add project-specific rules in normal tests.
- **PIT:** expensive and area-specific. Running it on every PR makes the fast gate slow and noisy. Run it on a schedule or on core packages with `-Pharness.pitest.targetClasses=...`.
- **jqwik PBT:** use `@Property` with `@ForAll` for invariants over generated values, and keep explicit `@Example` or `@ParameterizedTest` cases for null, empty, min/max, and encoding boundaries. Keep a failing counterexample as a regression test. jqwik runs in the normal `test` task through JUnit Platform. PMD `TestClassWithoutTestCases` is omitted because it does not recognize jqwik properties.
- **Security gates:** CodeQL, Gitleaks, and Trivy run in CI. They are not replaced by local prose in `AGENTS.md`.

## Suppression contract

`config/quality/policy-exceptions.xml` is an explicit, reviewed registry. Example:

```xml
<policyExceptions>
    <entry path="src/main/java/com/example/order/OrderAdapter.java"
           member="OrderAdapter#parse(String)"
           rule="NullAway"
           approvedBy="platform-team"
           reviewBy="2027-06-30">External payload is validated by the gateway contract.</entry>
</policyExceptions>
```

- `path` is relative to the repository root, using `/` separators.
- `member` is the exact key printed by `verifyPolicyExceptions`, for example `OrderAdapter#parse(java.lang.String)`.
- `rule` is the exact `@SuppressWarnings` value, such as `NullAway`, `PMD.SystemPrintln`, or `unchecked`.
- `reason` is the element text. It must explain why the warning is not a defect or accepted risk.
- `approvedBy` and `reviewBy` are required. `reviewBy` must be ISO-8601, not expired, and no more than one year ahead.
- Do not use comment suppressions or edit a ruleset to hide a single finding. If a rule is wrong for the whole project, change the shared ruleset deliberately and document the decision in the target repository.

## Deliberately optional tools

These are not in the default overlay because they cost time, duplicate an existing gate, or need project-specific credentials/profile decisions:

- **Qodana:** JetBrains IDE inspection profile. Add it only when the project already uses JetBrains tooling or accepts the profile/token maintenance; it overlaps PMD, Error Prone, and CodeQL and is not a substitute for them.
- **SpotBugs and Checkstyle:** historically used in some Java repositories. The default harness keeps PMD 7 + Error Prone + NullAway as the owners of their rule areas. Add one only for a rule that has no equivalent in the existing gates, with the same exception registry and CI discipline.
- **OpenRewrite and Refaster:** migration tools, not continuous gates. Do not add them to the default check path.
- **Testcontainers:** add it for real DB/broker boundaries, not as a blanket dependency for every Spring Boot service.

## Existing project onboarding

The harness reports violations; it does not auto-suppress them. For a legacy project:

1. Fix violations in the touched area.
2. Approve narrow exceptions only for framework constraints or accepted risk.
3. Report the remaining debt with exact commands and outputs.
4. Do not lower rule severity or exclude source sets to make onboarding green. That turns a gate into decoration.

## Verification commands

```bash
./gradlew check
./gradlew spotlessCheck
./gradlew pmdMain pmdTest pmdShouldMain pmdShouldTest
./gradlew verifyPolicyExceptions
./gradlew pitest
./gradlew cyclonedxBom
```

`check` is the fast gate and must be the same command used by local agents and CI.
