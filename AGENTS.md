# Agent guidelines

Most of the code in this repository is written by AI coding agents. Read this first.

## Ground rules

- Everything in English: code, identifiers, comments, docs, commits and issues. Only `android/app/src/main/res/values-it/strings.xml`, `site/src/i18n/it.json` and test assertion literals are Italian.
- Every new user-facing string in `android/` or `site/` needs its English and Italian translations in the same change (`values/strings.xml` and `values-it/strings.xml`; `site/src/i18n/en.json` and `it.json` with the same keys and the app's Italian terms).
- Read [`docs/design.md`](docs/design.md) before starting. If a change contradicts a decision there, update the design doc in the same change and explain why.
- Never commit image data or anything derived from personal images (embeddings, thumbnails, label files). Keep it under `lab/data/`, which is ignored by git.
- Never write code that deletes files without going through the trash abstraction.
- Prefer `adb.exe` over `adb` when connecting to the phone, where available, since it is faster.

## Architecture rules

- Detectors emit `Signal`s and never decide on their own. Ranking lives in the `Ranker`.
- Recall over precision: no detector or ranker may drop a candidate because of protection signals. Protection signals only change the ordering.
- Photo and video age must not be used as a deletion signal.
- Keep the Python lab (`lab/`) and the Android app (`android/`) structurally parallel: same component names, same interfaces.

## Checks

All relevant checks must pass locally before a PR is ready (CI runs `lab`, `android`, `parity`, `site` and `commit-format`). Skip checks for areas you did not touch (for example, do not run Gradle for docs-only, `site/`-only or `lab/` changes outside `lab/src/`).

- `lab/`: `uv run ruff check && uv run ruff format --check && uv run pytest` (use `uv run pytest -n0 tests/test_foo.py` while iterating).
- `android/`: always invoke Gradle through `android/scripts/gradle-run.sh`, which uses JDK 21 or newer and runs at most two builds at once across worktrees, each with `--max-workers=4`.
  - While iterating, run only the targeted test or compile task (for example, `android/scripts/gradle-run.sh testDebugUnitTest --tests '*FooTest'`). Do not run `lintDebug`, `assembleDebug`, `:baselineprofile:...` or the full test suite on every edit.
  - Once ready for PR, run the full check in one call: `android/scripts/gradle-run.sh ktlintCheck testDebugUnitTest lintDebug assembleDebug compileDebugAndroidTestKotlin :baselineprofile:compileNonMinifiedReleaseKotlin` (`android/scripts/gradle-run.sh ktlintFormat` fixes formatting). If a run exceeds 15 minutes, check `ps` and `uptime` for a stuck build.
- `site/` (Node from `site/.nvmrc`): `npm ci && npm run check` (runs `build`, `check:i18n`, `check:links` and `check:contrast`).
- `python3 lab/scripts/check_parity.py`: checks that `lab/` and `android/` agree on detector ids, versions, media types, thresholds and constants. Bump the detector version if its output changes.

How often to run them:

- Run the full check once, when the PR is ready. After a review fix, rerun only the tasks the change affects and leave the rest to CI. After a rebase without conflicts, rely on CI. Treat a conflict resolution as a change. Run the full check again only if the PR will be merged before CI finishes.
- List the checks you ran and the ones you skipped in the PR description.

## Waiting and delegating

- Never poll CI or another thread with `sleep`, loops or repeated `gh pr checks`: every wake-up sends the whole context to the model again. In T3 Code, the thread that will merge pushes, calls `watch_pull_request` and ends its turn. Outside T3 Code, run one blocking `gh pr checks <n> --watch`.
- Delegated threads never watch. They report the PR URL, the head SHA and the state of the checks, then stop.
- Start independent delegates together and act when all of them are done. Act on an early result only if it blocks or changes the others. Otherwise end the turn without reading state again.
- Give a delegate the issue, the relevant parts of `docs/design.md` and one focused task. Summarize checks that passed and quote the output of those that failed.

## Reviews

- These need an independent `code-review` before merging: a code PR with more than 500 changed lines (without generated files, fixtures and lockfiles), and a change of any size to file deletion or restore, database migrations, the ranker or concurrency. For the rest, reading your own full diff is enough unless the issue or the maintainer asks for a review.
- Use a different model from the author (another provider when possible), at the tier that matches the change's difficulty.
- Start a new reviewer thread for each PR and send the re-check to that same thread. Replace it only if it is unavailable or has lost its context.
- Fix or answer every finding. After substantive fixes, one re-check is mandatory: send the original findings and the diff of the fixes. Repeat it only while a blocking finding is open. Check minor fixes yourself, with a test where one makes sense, without a new round.

## Skills

Project skills live in [`.agents/skills/`](.agents/skills/) (`.claude/skills/` holds symlinks). Read a skill's `SKILL.md` before the task it covers.

| Skill | Use it for |
|---|---|
| `tdd` | Building detectors and other features test-first |
| `ponytail` | Keeping a change to the smallest thing that works |
| `code-review` | Reviewing a branch against these guidelines and its GitHub issue |
| `code-simplification` | Simplifying working code without changing behavior |
| `deslop` | Removing AI boilerplate from code before committing |
| `unslop` | Removing AI tells from docs, issues and commit messages |
| `grilling` | Stress-testing a design decision before it goes into `docs/design.md` |
| `ui-council` | A UI/UX review of the Android app by two models, on the UI gallery |

`ui-council` is edited in this repository. The others come from [Bert0ns/agent-skills](https://github.com/Bert0ns/agent-skills), pinned in `skills-lock.json`; update them with `npx skills update -p` and never edit them in place.

## Which model does the work

| Tier | Models | Use them for |
|---|---|---|
| Light | Haiku 5.5 high, Codex Luna high | Small mechanical edits, translations, formatting, trivial fixes, and quick lookups |
| Workers | Sonnet 5.6 high, Gemini 4 Helium high, Codex Terra | Most features and fixes, UI changes, tests and docs |
| Senior | Opus 5.6 low, Gemini 4 Neon low, Codex Sol 6.2 medium | Tasks that need a bit more than a worker: features across several modules, tricky UI or state logic, non-trivial reviews, and orchestration |
| Strong | Opus 5.6 medium or high, Gemini 4 Neon medium or high, Codex Astra 6.3 low, Codex Sol 6.2 high | The ranker and its scoring, concurrency and the scan worker, database migrations, design decisions, performance work whose output must not change, and tasks a worker got wrong |

- Gemini 4 Helium high gets simpler worker tasks than Sonnet 5.6 high. Opus 5.6 medium fits moderate logic changes, and Opus 5.6 high or Gemini 4 Neon the hardest ones. Heavy phone work (installing builds, driving the app, measuring) needs at least Opus 5.6 medium.
- Editing `docs/design.md` alone takes a worker; a new design decision takes a strong model. If a model is out of credits, pick another in the same tier. If it gets a task wrong, move the task up one tier.
- In T3 Code, start each issue as its own top-level thread in a worktree, not a subagent or delegated task. Reviews can run as delegated tasks.

## Commits and pull requests

Every commit subject and PR title must pass `commit-format`: `type(scope): subject` (at most 72 characters, imperative, lowercase after the colon, no trailing period; `!` before `:` for breaking changes).

Install the commit hook once per clone with `.github/scripts/check-commit.sh --install`. It covers every worktree and runs the same script as CI. Never skip it with `--no-verify`. The hook does not see the PR title, so run `.github/scripts/check-commit.sh --title "<title>"` before opening the PR.

- Types: `feat`, `fix`, `docs`, `test`, `refactor`, `perf`, `build`, `ci`, `chore`.
- Scopes: `android`, `lab`, `site`, `skills` (omit when a change spans the repo).
- Body: explain why, and follow `unslop` (plain words, no em dashes).
- Never credit an AI agent: no `Co-Authored-By` line for a model and no "Generated with" line, in commits and in PRs, even if your tool adds one by default. GitHub lists co-authors as contributors, and `commit-format` rejects Claude.
- Small PRs squash merge, medium ones rebase merge, and large ones merge commit, so every commit in a PR must follow the format.
- Rulesets protect `main`. Nobody can force push or delete it. Changes need a PR with the `android`, `lab`, `parity`, `site` and `commit-format` checks, which repository admins can bypass.
- Never push to `main` directly unless the maintainer asks for it in that moment: open a PR. Agents push with the maintainer's account, so GitHub does not stop them.
- With the maintainer's OK, a reviewed PR may be merged before CI finishes, never over a failed check.
- When reviewing UI changes, run `UiGallery` in parallel. Stack PRs when a step builds on an unmerged one.
- After a merge, delete the branch, locally and on GitHub, only if no thread, worktree or open PR uses it and its tip is the merged PR's head. Check with `gh pr list --state merged --head <branch> --json number,headRefOid`, because `git branch --merged` misses squash merges.

## Layout

- `lab/`: Python 3.12+, `src/` layout, tests under `lab/tests/` (pytest).
- `android/`: Kotlin + Jetpack Compose, tests under `android/app/src/test/` (JUnit and Robolectric). See [`android/README.md`](android/README.md).
- `fixtures/`: golden test images and videos shared by the lab and Android tests.
- `site/`: Astro static site (`/` in English, `/it/` in Italian, strings in `site/src/i18n/`). Read [`site/VISUAL-SYSTEM.md`](site/VISUAL-SYSTEM.md) before styling.
