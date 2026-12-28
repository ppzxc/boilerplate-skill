# boilerplate-skill

Repository for portable coding-agent skills that apply engineering harnesses to existing projects.

## Skill contract

- This repository is a single skill. Keep `SKILL.md` at the repository root and short and imperative. Put branch-specific detail in `references/`.
- Keep deterministic work in `scripts/`. Do not make the agent copy overlay files by hand.
- Never overwrite target-project files silently. Preserve existing content and report conflicts.
- Pin every tool version in one source. For the Java overlay that source is `assets/overlay/gradle/harness.versions.toml`.
- Keep the skill portable across Claude Code, Codex, Cursor, Gemini CLI, and OpenCode. Do not depend on Claude-only frontmatter or paths.
- Run `python3 -m unittest discover -s tests -v` after changing the skill or overlay.

## Editing rules

- Change the harness in `assets/overlay/`, then re-run the fixture test.
- If a rule changes a target project's behavior, update both the overlay and `references/toolchain.md`.
- Keep generated CI actions pinned to immutable commits.
