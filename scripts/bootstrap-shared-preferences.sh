#!/usr/bin/env bash
set -euo pipefail
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mapfile -t pin < "$repo_root/shared-preferences.rev"
if [[ ${#pin[@]} -ne 2 || ! "${pin[0]}" =~ ^[0-9a-f]{40}$ || ! "${pin[1]}" =~ ^[0-9a-f]{64}$ ]]; then
    echo "Invalid shared Android preferences source pin" >&2
    exit 1
fi
revision="${pin[0]}"
digest="${pin[1]}"
cache="$repo_root/.gradle/beatdrop-preferences/$revision"
relative="com/alroy/foundation/preferences/PreferencePolicy.java"
target="$cache/$relative"
verify() {
    printf '%s  %s\n' "$digest" "$1" | sha256sum --check --status
}
if [[ -f "$target" ]] && verify "$target"; then
    exit 0
fi
mkdir -p "$(dirname "$target")"
stage="$(mktemp "$cache/shared-preferences.XXXXXXXX")"
trap 'rm -f -- "$stage"' EXIT
curl --disable --proto '=https' --tlsv1.2 --fail --silent --show-error --max-time 45 \
    "https://raw.githubusercontent.com/alroy214/Pointify/$revision/shared/android-preferences/src/main/java/com/alroy/foundation/preferences/PreferencePolicy.java" \
    --output "$stage"
if ! verify "$stage"; then
    echo "Shared source checksum does not match the pin" >&2
    exit 1
fi
mv -f -- "$stage" "$target"
