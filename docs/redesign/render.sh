#!/bin/bash
# render.sh [REGEX]: writes the screens and renders the ones whose name matches, or all of them
M=$(dirname "$(realpath "$0")"); mkdir -p "$M/png"; python3 "$M/gen.py" || exit 1; "$M/chrome.sh" > /dev/null || exit 1
while read n w h; do [[ -z $1 || $n =~ $1 ]] && echo "$n $w $h"; done < "$M/sizes.txt" | xargs -P4 -L1 "$M/shot.sh"
