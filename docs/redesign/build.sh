#!/bin/bash
# build.sh [REGEX]: checks the numbers, writes the screens, renders them, measures contrast, targets and text. Fails if a check fails
M=$(dirname "$(realpath "$0")")
python3 "$M/data.py" > "$M/numbers.txt" || exit 1
"$M/render.sh" "$1" || exit 1
python3 "$M/contrast.py" > "$M/contrast.txt" & python3 "$M/audit.py" > /dev/null & wait
tail -1 "$M/audit.txt"; tail -1 "$M/contrast.txt"; echo "numbers: $(grep -c ^ok "$M/numbers.txt") ok, $(grep -vc ^ok "$M/numbers.txt") wrong"
grep -q "'issues': 0}" "$M/audit.txt" && grep -q "failures 0" "$M/contrast.txt" && ! grep -qv ^ok "$M/numbers.txt"
