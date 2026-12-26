#!/bin/bash
set -eu
cd "$(dirname "$0")"
./build.sh
app="$HOME/Applications/Alpha Remote.app"
mkdir -p "$HOME/Applications"
if [[ -e "$app" ]] && [[ "$(defaults read "$app/Contents/Info" CFBundleIdentifier)" != kr.local.alpharemote ]]; then
    echo "Another app occupies $app." >&2
    exit 1
fi
rsync -a --delete .build/Alpha Remote.app/ "$app/"
codesign --verify --deep --strict "$app"

cli_target="$app/Contents/MacOS/AlphaRemote"
if [[ -d /opt/homebrew/bin && -w /opt/homebrew/bin ]]; then
    ln -sf "$cli_target" /opt/homebrew/bin/alpharemote
    printf 'Installed %s (CLI: /opt/homebrew/bin/alpharemote)\n' "$app"
else
    mkdir -p "$HOME/.local/bin"
    ln -sf "$cli_target" "$HOME/.local/bin/alpharemote"
    printf 'Installed %s (CLI: %s/.local/bin/alpharemote)\n' "$app" "$HOME"
fi
