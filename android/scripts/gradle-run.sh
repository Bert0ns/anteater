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

# The UI gallery renders in four parts. Its test JVMs stay under 2 GB, while those of the full suite grow to 3 GB, so
# only a run of the gallery alone gets four, and only with enough memory left for a build in the other slot.
forks="${ANTEATER_TEST_FORKS:-}"
if [[ -z "$forks" ]]; then
    forks=2
    if [[ (" $*" == *" -PuiGallery"* || " $*" == *" -P uiGallery"*) && "$*" == *UiGallery* ]] &&
        awk '/^MemAvailable/ { found=1; ok=($2 >= 14 * 1024 * 1024) } END { exit !(found && ok) }' /proc/meminfo 2>/dev/null; then
        forks=4
    fi
fi

cd "$android_dir"
# Each worktree has its own daemon. A shared one belongs to the agent that started it, and ends with that agent's
# session, in the middle of another worktree's build. It leaves after ten idle minutes, to give back its memory.
./gradlew --max-workers="$workers" -PtestForks="$forks" \
    -Dorg.gradle.daemon.registry.base="$android_dir/.gradle/daemon" -Dorg.gradle.daemon.idletimeout=600000 "$@"
