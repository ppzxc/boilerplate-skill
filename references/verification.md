# Verification and reporting

## Commands

Use the target repository root:

```bash
python3 <skill-dir>/scripts/harness.py inventory <target> --json
python3 <skill-dir>/scripts/harness.py apply <target> --dry-run
python3 <skill-dir>/scripts/harness.py apply <target>
python3 <skill-dir>/scripts/harness.py verify <target>
./gradlew check --no-daemon --stacktrace
```

For a Boot app with tests that may not be wired into `check`, also run `./gradlew test --no-daemon`. Use `--continue` when you want all independent failures in one run.

The repository-level fixture test is:

```bash
python3 -m unittest discover -s tests -v
```

## What counts as verified

A gate is verified only when the command was run in the target and its real exit status and output were observed. A copied workflow file, a template file, or “it compiles” is not verification.

Record:

- target path and branch
- installed overlay version from `harness.py verify`
- files copied, patched, skipped, or left as conflicts
- exact commands executed and pass/fail results
- report paths for failures (PMD, tests, JaCoCo, PIT, SBOM)
- remaining legacy violations or unresolved policy approvals

## Report template

```markdown
# Java Spring Harness 적용 결과

## 대상
- 경로/브랜치:
- Java / Gradle / Spring Boot:
- 기존 품질 도구:

## 적용
- 복사한 파일:
- 패치한 파일:
- 건너뛴 파일 / 충돌:

## 검증
| 명령 | 결과 | 증거 |
|---|---|---|
| `python3 .../harness.py verify <target>` | PASS/FAIL | ... |
| `./gradlew check --no-daemon --stacktrace` | PASS/FAIL | ... |
| `./gradlew test --no-daemon` | PASS/FAIL/NOT RUN | ... |

## 남은 위험과 미검증 항목
- ...
```

## Honesty rules

- Mark unexecuted checks as `NOT RUN`, not as passed.
- If the toolchain is missing, say which command failed and why. Do not downgrade Java or replace the target's build tool to get a green result.
- If a policy exception was added, list its rule, path, member, reviewer, and review date.
- If a workflow file was copied but CI was not run, say the workflow is installed but not observed in CI.
