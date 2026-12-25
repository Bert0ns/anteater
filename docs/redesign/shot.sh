#!/bin/bash
# shot.sh NAME WIDTH HEIGHT: screens/NAME.html becomes png/NAME.png, at twice the size
M=$(dirname "$(realpath "$0")"); C=$("$M/chrome.sh") || exit 1
"$C" --headless --no-sandbox --hide-scrollbars --allow-file-access-from-files --virtual-time-budget=3000 --force-device-scale-factor=2 --window-size=$2,$3 --screenshot="$M/png/$1.png" "file://$M/screens/$1.html" 2>&1 | grep -i "error" | grep -v dbus
exit 0
