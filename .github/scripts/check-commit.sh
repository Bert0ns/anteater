#!/usr/bin/env bash
# Checks commit subjects, PR titles and Claude credits (AGENTS.md, "Commits and pull requests").
# The commits workflow and the local commit-msg hook both run this file.
#
#   check-commit.sh --install          install the hook, once per clone (covers every worktree)
#   check-commit.sh --title "<title>"  check a PR title
#   check-commit.sh --range A..B       check every commit in a range
#   check-commit.sh --hook <file>      check a commit message file (called by the hook)
set -euo pipefail

format='^(feat|fix|docs|test|refactor|perf|build|ci|chore)(\((android|lab|site|skills)\))?!?: [a-z](.*[^.])?$'
skip='^(Merge (pull request #[0-9]+ from |branch |remote-tracking branch )|Revert ")'
# GitHub lists a commit's author and its co-authors as contributors (#702).
credit='^(author|co-authored-by):.*(@anthropic\.com>|claude\[bot\]|[+<]claude@users\.noreply\.github\.com>)'

bad=0

report() {
  [ "${GITHUB_ACTIONS:-}" = true ] && printf '::error::' >&2
  printf '%s\n' "$1" >&2
  bad=1
}

check_subject() { # label, subject, maximum length
  grep -Eq "$skip" <<<"$2" && return
  if ! grep -Eq "$format" <<<"$2" || [ "${#2}" -gt "$3" ]; then
    report "$1 does not follow 'type(scope): subject' (lowercase, no final period, at most $3 characters): $2"
  fi
}

check_credit() { # label, "author: name <email>" followed by the message
  if grep -Eiq "$credit" <<<"$2"; then
    report "$1 credits Claude. Remove its Co-Authored-By line, or reset its author (git commit --amend --reset-author)."
  fi
}

install_hook() {
  if git config --get core.hooksPath >/dev/null; then
    echo "core.hooksPath is set: call this script from your own commit-msg hook." >&2
    exit 1
  fi
  local hook marker='# Managed by .github/scripts/check-commit.sh'
  hook=$(git rev-parse --git-path hooks/commit-msg)
  if [ -L "$hook" ] || { [ -e "$hook" ] && ! grep -Fxq "$marker" "$hook"; }; then
    echo "$hook already exists and is not ours: look at it before replacing it." >&2
    exit 1
  fi
  mkdir -p "$(dirname "$hook")"
  # Git runs hooks from the root of the worktree. Branches older than the script skip the check.
  cat >"$hook" <<HOOK
#!/bin/sh
$marker
script=.github/scripts/check-commit.sh
[ -f "\$script" ] || exit 0
exec bash "\$script" --hook "\$1"
HOOK
  chmod +x "$hook"
  echo "Installed $hook"
}

case "${1:-}" in
  --install) install_hook ;;
  --title) check_subject "PR title" "$2" "${TITLE_MAX:-72}" ;;
  --range)
    commits=$(git rev-list "$2")
    for commit in $commits; do
      # Assigned on their own lines, so that a failing git stops the script.
      subject=$(git show -s --format=%s "$commit")
      message=$(git show -s --format='author: %an <%ae>%n%B' "$commit")
      check_subject "Commit $commit" "$subject" 72
      check_credit "Commit $commit" "$message"
    done
    ;;
  --hook)
    # Not visible here, so left to CI: --cleanup, commit.cleanup and core.commentChar=auto.
    author=$(git var GIT_AUTHOR_IDENT)
    raw=$(cat "$2")
    if [ "${GIT_EDITOR:-}" = : ]; then
      # Git sets this when no editor opens (`-m`, `-F`), and then keeps the comment lines.
      message=$(git stripspace <"$2")
    else
      # `git commit -v` puts the diff below the scissors line.
      scissors=$(git stripspace --comment-lines <<<"------------------------ >8 ------------------------")
      message=$(awk -v marker="$scissors" '$0 == marker { exit } { print }' "$2" | git stripspace --strip-comments)
    fi
    # Like git's %s, the subject is the whole first paragraph.
    subject=$(awk 'NF == 0 { exit } { printf "%s%s", (NR > 1 ? " " : ""), $0 }' <<<"$message")
    check_subject "The commit" "$subject" 72
    # The whole file, since git may keep what is below a scissors line. Diff lines have a prefix and never match.
    check_credit "The commit" "author: $author"$'\n'"$raw"
    ;;
  *)
    echo "usage: check-commit.sh --install | --title <title> | --range <A..B> | --hook <file>" >&2
    exit 2
    ;;
esac
exit "$bad"
