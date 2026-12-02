#!/usr/bin/env bash
# Runs Gradle in android/ with a canonical JDK 21 and a bounded multi-slot lock
# so parallel worktrees can share the machine without thrashing or cache-lock timeouts.
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
android_dir="$(cd -- "$script_dir/.." && pwd)"

if [[ -z "${JAVA_HOME:-}" ]] || ! "$JAVA_HOME/bin/java" -version 2>&1 | grep -qE '"2[1-9]\.|"[3-9][0-9]\.'; then
    for candidate in "$HOME/jdk21" "$HOME"/.jdks/jdk-21* /usr/lib/jvm/java-21-*; do
        if [[ -x "$candidate/bin/java" ]]; then
            JAVA_HOME="$(readlink -f "$candidate")"
            export JAVA_HOME
            break
        fi
    done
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
    [[ -z "$slot" ]] && sleep 1
done

cd "$android_dir"
./gradlew --max-workers="$workers" -PtestForks="$forks" "$@"
