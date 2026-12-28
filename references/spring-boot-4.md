# Spring Boot 4 integration notes

The overlay is a quality layer, not a Spring Boot starter. The target keeps its `org.springframework.boot` plugin, dependency management, application entry point, and tests.

## Version compatibility

- Java 25 is the toolchain and `--release` target. Spring Boot 4 requires a modern baseline; do not lower the project to an older Java release to satisfy a tool.
- Spring Boot 4 applications commonly use Gradle 8/9 and Kotlin DSL. The overlay is tested with Gradle 9.9.3 and Boot 4.x.
- Error Prone, NullAway, PMD, Spotless, and PIT are pinned in `gradle/harness.versions.toml`. If a future Boot/Gradle upgrade conflicts with a pinned plugin, report the exact incompatibility and update the catalog in one place.
- The convention plugin adds JUnit, AssertJ, jqwik, and ArchUnit test dependencies. Spring Boot's test starter may already bring JUnit; Gradle resolves the version from the highest compatible constraint. If the target has a strict dependency policy, align the BOM in the target rather than duplicating versions in module build files.

## Java 25 and Spring code

- `-parameters` is enabled for Spring constructor binding, records, and parameter-name-based configuration binding.
- NullAway runs with `OnlyNullMarked=true`. Spring Framework 7 and Boot 4 use JSpecify; add `@NullMarked` to `package-info.java` for new or migrated packages. Start with the packages being changed rather than annotating the whole legacy tree blindly.
- `@Autowired` field injection is disallowed by the ArchUnit starter rule. Prefer constructor injection with `final` fields. Optional or framework-required injection belongs in a narrow, reviewed exception record, not a blanket suppression.
- Do not use Lombok. Records and plain Java remove the generated-code blind spot. The source policy task fails on `lombok.` imports, annotations, and `lombok.config`.
- Time and identifiers that affect domain results must be injected (`Clock` / `InstantSource`) rather than calling `Instant.now()` or `UUID.randomUUID()` directly. Add ArchUnit or PMD rules in the target if these are project invariants.
- Virtual threads are not automatically compatible with fixed thread pools, large `ThreadLocal` caches, or request-scoped mutable state. Keep those decisions in reviewable code; the baseline harness does not pretend a linter can prove them.

## Tests and Spring context

- Unit tests should not boot a Spring context unless they exercise wiring, transactions, security, or configuration. A context-load test is an integration test and belongs in the integration gate.
- Use `@SpringBootTest` with a narrow slice only when the behavior needs the container. Prefer plain JUnit for domain and application logic.
- Use jqwik `@Property` with `@ForAll` for domain invariants and round-trip/parser/normalizer behavior. Keep explicit boundary cases in ordinary JUnit tests and add any discovered counterexample as a regression test.
- For database or broker changes, add Testcontainers tests to the integration gate when the target already uses those technologies. The overlay does not add Testcontainers to every project because it is expensive and only useful for real external-system boundaries.
- The convention plugin generates the baseline ArchUnit test from the module's actual main packages and runs it in `test`/`check`. Add project-specific architecture rules in normal tests.

## Reports and failures

- Compile and Error Prone failures appear on `compileJava` / `compileTestJava`.
- PMD reports: `**/build/reports/pmd/*.html` and XML.
- Spotless: run `./gradlew spotlessApply` only when formatting changes are in scope, then rerun `check`.
- JaCoCo: `**/build/reports/jacoco/test/html/index.html`.
- PIT: `**/build/reports/pitest/index.html`.
- CycloneDX: `**/build/reports/cyclonedx/bom.json`.
