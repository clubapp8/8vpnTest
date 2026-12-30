#!/usr/bin/env bash
# Copies the radiance module named in go.mod to ./radiance-patched, patches it
# and points go.mod at the copy. Run once, from lancore/, before "go mod tidy".
#
# The patch: radiance always sets AutoDetectInterface, which needs the network
# monitor that an Android app cannot start without root or a PlatformInterface.
# The novpn build has no TUN device, so it is only needed when there is one.
set -euo pipefail

module=github.com/getlantern/radiance
version=$(awk -v m="$module" '$1 == "require" && $2 == m { print $3 }' go.mod)
[ -n "$version" ] || { echo "$module not found in go.mod" >&2; exit 1; }

src=$(go mod download -json "$module@$version" | sed -n 's/^[[:space:]]*"Dir": "\(.*\)",\{0,1\}$/\1/p')
[ -d "$src" ] || { echo "module folder not found" >&2; exit 1; }

rm -rf radiance-patched
cp -r "$src" radiance-patched
chmod -R u+w radiance-patched

file=radiance-patched/vpn/boxoptions.go
sed -i 's/AutoDetectInterface: true,/AutoDetectInterface: hasTunInbound(inbounds),/' "$file"
grep -q 'AutoDetectInterface: hasTunInbound(inbounds),' "$file" || { echo "patch did not apply" >&2; exit 1; }

go mod edit -replace "$module=./radiance-patched"
