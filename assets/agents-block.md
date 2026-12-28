## Quality harness

- Run `./gradlew check` before handoff.
- Use Java 25 and Spring Boot 4 conventions already configured by the project. Do not change the toolchain silently.
- Keep `@NullMarked` on new or migrated packages and use JSpecify nullness annotations.
- Do not add Lombok, comment-based suppressions (`// NOPMD`, `//noinspection`), or blanket suppressions.
- An approved suppression requires a matching entry in `config/quality/policy-exceptions.xml` with rule, reason, approver, and ISO-8601 review date. Do not edit rulesets or downgrade checks to hide a finding.
- Run `./gradlew spotlessApply` only when formatting changes are part of the task; then rerun `./gradlew check`.
- Report commands actually run, failures, and remaining risk. Never report an unexecuted check as passed.
