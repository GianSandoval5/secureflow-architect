#!/usr/bin/env bash
set -euo pipefail
[[ $(uname -sm) == "Linux x86_64" ]]
dest=${1:?Provide a private tool directory}
mkdir -p "$dest"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
version=2.4.0
archive="k6-v$version-linux-amd64"
curl --proto '=https' --location --retry 3 --fail --silent --show-error --max-time 180 \
  "https://github.com/grafana/k6/releases/download/v$version/$archive.tar.gz" -o "$work/k6.tar.gz"
(cd "$work" && echo '5a5ecf23529ccf93135bc7e5b0c1cd5126ecf5f2672e22eed1556a0ab74abb87  k6.tar.gz' | sha256sum -c -)
tar -xzf "$work/k6.tar.gz" -C "$work" "$archive/k6"
install -m 755 "$work/$archive/k6" "$dest/k6"
"$dest/k6" version
