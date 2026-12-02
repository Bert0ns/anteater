#!/usr/bin/env bash
# Runs Gradle in android/ with JDK 21+ and a bounded multi-slot lock (Linux / bash 4.1+)
# so parallel worktrees can share the machine without thrashing or cache-lock timeouts.
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
android_dir="$(cd -- "$script_dir/.." && pwd)"

is_jdk21_plus() {
    [[ -n "${1:-}" && -x "$1/bin/java" ]] &&
        "$1/bin/java" -version 2>&1 | grep -qE '"(2[1-9]|[3-9][0-9])([."])'
}

if ! is_jdk21_plus "${JAVA_HOME:-}"; then
    for candidate in "$HOME/jdk21" "$HOME"/.jdks/jdk-21* "$HOME"/.local/jdks/jdk-21* /usr/lib/jvm/java-21-*; do
        if is_jdk21_plus "$candidate"; then
            JAVA_HOME="$(readlink -f "$candidate")"
            export JAVA_HOME
            break
        fi
    done
fi

if ! is_jdk21_plus "${JAVA_HOME:-}"; then
    echo "gradle-run.sh: JDK 21 or newer not found; set JAVA_HOME to a JDK 21+ install." >&2
    exit 1
fi

if [[ -z "${ANDROID_HOME:-}" ]]; then
    for candidate in "$HOME/Android/Sdk" "$HOME/android-sdk"; do
        if [[ -d "$candidate" ]]; then
            export ANDROID_HOME="$candidate"
            export ANDROID_SDK_ROOT="$candidate"
            break
        fi
    done
fi

slots="${ANTEATER_GRADLE_SLOTS:-2}"
workers="${ANTEATER_GRADLE_WORKERS:-4}"
forks="${ANTEATER_TEST_FORKS:-2}"

slot=""
waited=0
while [[ -z "$slot" ]]; do
    for ((i = 0; i < slots; i++)); do
        lock="/tmp/anteater-gradle-slot-${i}.lock"
        exec {fd}>"$lock"
        if flock -n "$fd"; then
            slot="$i"
            break
        fi
        exec {fd}>&-
    done
    if [[ -z "$slot" ]]; then
        if ((waited == 0)); then
            echo "gradle-run.sh: waiting for a free Gradle slot (0..$((slots - 1)))..." >&2
            waited=1
        fi
        sleep 1
    fi
done

cd "$android_dir"
./gradlew --max-workers="$workers" -PtestForks="$forks" "$@"
