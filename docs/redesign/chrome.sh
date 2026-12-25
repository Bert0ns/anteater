#!/bin/bash
# Prints the browser to use: $CHROME, or the newest headless shell installed by Playwright
c=${CHROME:-$(ls -d ~/.cache/ms-playwright/chromium_headless_shell-*/*/chrome-headless-shell 2>/dev/null | sort -V | tail -1)}
[[ -n $c ]] || { echo "No browser found. Set CHROME to a Chromium or Chrome executable." >&2; exit 1; }
echo "$c"
