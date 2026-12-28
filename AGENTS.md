# Agent guidelines

## Ground rules

- Write everything in English: code, comments, docs, commits and issues. Only `android/app/src/main/res/values-it/strings.xml`, `site/src/i18n/it.json` and test assertion literals are Italian.
- Add every user-facing string in `android/` or `site/` in English and Italian in the same change: `values/strings.xml` and `values-it/strings.xml`, or `site/src/i18n/en.json` and `it.json` (same keys, the app's Italian terms).
- Read [`docs/design.md`](docs/design.md) before starting. If a change contradicts a decision there, update it in the same change and explain why.
- Never commit image data or anything derived from personal images (embeddings, thumbnails, label files). Keep it in `lab/data/`, which git ignores.
- Never write code that deletes files without going through the trash abstraction.
- Prefer `adb.exe` over `adb` where available: it is faster.

## Architecture rules

- Detectors emit `Signal`s and never decide. Ranking lives in the `Ranker`.
- Recall over precision: protection signals only change the ordering. No detector or ranker may drop a candidate because of them.
- Never use photo or video age as a deletion signal.
- Keep `lab/` and `android/` structurally parallel: same component names, same interfaces.

## Checks

All relevant checks must pass locally before a PR is ready. Run the full check of every area you touched once, at that point, and list in the PR the checks you ran and skipped. Skip the other areas (no Gradle for docs-only, `site/`-only or `lab/` changes outside `lab/src/`). After a review fix or a conflict resolution, rerun only the affected tasks. After a clean rebase, rely on CI.

- `lab/`: `uv run ruff check && uv run ruff format --check && uv run pytest` (while iterating, `uv run pytest -n0 tests/test_foo.py`).
- `android/`: always run Gradle through `android/scripts/gradle-run.sh` (JDK 21 or newer, at most two builds at once across worktrees).
  - While iterating, run only the targeted test or compile task, such as `android/scripts/gradle-run.sh testDebugUnitTest --tests '*FooTest'`.
  - Full check, in one call: `android/scripts/gradle-run.sh ktlintCheck testDebugUnitTest lintDebug assembleDebug compileDebugAndroidTestKotlin :baselineprofile:compileNonMinifiedReleaseKotlin`. `ktlintFormat` fixes formatting. If a run exceeds 15 minutes, check `ps` and `uptime` for a stuck build.
- `site/` (Node from `site/.nvmrc`): `npm ci && npm run check`.
- `lab/` and `android/` parity: `python3 lab/scripts/check_parity.py` compares detector ids, versions, media types, thresholds and constants. Bump a detector's version if its output changes.

## Waiting and delegating

- Never poll CI or another thread with `sleep`, loops or repeated checks. In T3 Code, the thread that will merge pushes, calls `watch_pull_request` and ends its turn. Elsewhere, run one blocking `gh pr checks <n> --watch`.
- Delegated threads never watch. They report the PR URL, head SHA and state of the checks, then stop.
- Start independent delegates together and act when all are done. If one finishes early, act only if its result blocks or changes the others. Otherwise end the turn without reading state again.
- Give a delegate the issue, the relevant parts of `docs/design.md` and one focused task. Summarize checks that passed and quote the output of those that failed.

## Reviews

- An independent `code-review` is required for code PRs over 500 additions plus deletions (without generated files, fixtures and lockfiles), for any change to file deletion or restore, database migrations, the ranker or concurrency, and when the issue or the maintainer asks. Otherwise, read your own full diff.
- The reviewer is a different model from the author, from another provider when possible, at the tier that matches the change's difficulty.
- Use a new reviewer thread for each PR and send re-checks to the same thread, unless it is unavailable or has lost its context.
- Fix or answer every finding. After substantive fixes, one re-check is mandatory: send the original findings and the diff of the fixes. Repeat it only while a blocking finding is open. Check minor fixes yourself, with a test where useful.
- When reviewing UI changes, run `UiGallery` in parallel.

## Skills

Read `.agents/skills/<skill>/SKILL.md` before the task it covers (`.claude/skills/` holds symlinks).

| Skill | Use it for |
|---|---|
| `tdd` | Building detectors and other features test-first |
| `ponytail` | Keeping a change to the smallest thing that works |
| `code-review` | Reviewing a branch against these guidelines and its issue |
| `code-simplification` | Simplifying code without changing behavior |
| `deslop` | Removing AI boilerplate from code before committing |
| `unslop` | Removing AI tells from docs, issues and commit messages |
| `grilling` | Stress-testing a design decision before it goes into `docs/design.md` |
| `ui-council` | A UI/UX review of the Android app by two models, on the UI gallery |

Edit only `ui-council` here. The others are pinned in `skills-lock.json` from [Bert0ns/agent-skills](https://github.com/Bert0ns/agent-skills): update them with `npx skills update -p`.

## Which model does the work

| Tier | Models | Use them for |
|---|---|---|
| Light | Haiku 5.5 high, Codex Luna high | Small mechanical edits, translations, formatting, trivial fixes, quick lookups |
| Workers | Sonnet 5.6 high, Gemini 4 Helium high (simpler tasks), Codex Terra | Most features and fixes, UI changes, tests, docs, edits to `docs/design.md` |
| Senior | Opus 5.6 low, Gemini 4 Neon low, Codex Sol 6.2 medium | Features across several modules, tricky UI or state logic, non-trivial reviews, orchestration |
| Strong | Opus 5.6 medium (moderate logic) or high (hardest), Gemini 4 Neon medium or high (also for the hardest), Codex Astra 6.3 low, Codex Sol 6.2 high | The ranker and its scoring, concurrency and the scan worker, database migrations, new design decisions, performance work whose output must not change |

- Heavy phone work (installing builds, driving the app, measuring) needs at least Opus 5.6 medium.
- If a model is out of credits, pick another in the same tier. If it gets a task wrong, move the task up one tier. If a strong model fails, ask the maintainer.
- In T3 Code, start each issue as its own top-level thread in a worktree, not a subagent or delegated task. Reviews can be delegated tasks.

## Commits and pull requests

- Commit subjects and PR titles use `type(scope): subject`: at most 72 characters, imperative, lowercase after the colon, no trailing period, `!` before `:` for breaking changes. `commit-format` checks every commit in a PR.
- Types: `feat`, `fix`, `docs`, `test`, `refactor`, `perf`, `build`, `ci`, `chore`. Scopes: `android`, `lab`, `site`, `skills` (omit when a change spans the repo).
- Install the commit hook once per clone with `.github/scripts/check-commit.sh --install`, and never skip it with `--no-verify`. It does not see the PR title: run `.github/scripts/check-commit.sh --title "<title>"` before opening the PR.
- In the body, explain why and follow `unslop` (plain words, no em dashes).
- Never credit an AI agent in commits or PRs: no `Co-Authored-By` line for a model and no "Generated with" line, even if your tool adds them by default.
- Never push to `main` unless the maintainer asks for it in that moment: open a PR. Agents push with the maintainer's admin account, so GitHub does not stop them. Never force push or delete `main`. Stack PRs when a step builds on an unmerged one.
- Merge only with the maintainer's OK: squash small PRs, rebase medium ones, use a merge commit for large ones. With that OK, a reviewed PR may be merged before CI finishes if the full check passes locally on its final head. Never merge over a failed check (`android`, `lab`, `parity`, `site` and `commit-format` are required).
- After a merge, delete the branch, locally and on GitHub, only if no thread, worktree or open PR uses it and its tip is the merged PR's head. Check with `gh pr list --state merged --head <branch> --json number,headRefOid`, because `git branch --merged` misses squash merges.

## Layout

- `lab/`: Python 3.12+, `src/` layout, pytest in `lab/tests/`.
- `android/`: Kotlin and Jetpack Compose, JUnit and Robolectric in `android/app/src/test/`. See [`android/README.md`](android/README.md).
- `fixtures/`: golden test images and videos shared by the lab and Android tests.
- `site/`: Astro static site (`/` in English, `/it/` in Italian). Read [`site/VISUAL-SYSTEM.md`](site/VISUAL-SYSTEM.md) before styling.
