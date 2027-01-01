#!/usr/bin/env bash
# Install release binaries without piping remote scripts into the shell.
set -euo pipefail
[[ $(uname -sm) == "Linux x86_64" ]] || { echo "Requires Linux x86_64" >&2; exit 1; }
dest=${1:?Provide a private destination directory}
mkdir -p "$dest"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
install_tool() {
  local repo=$1 version=$2 archive=$3 checksum=$4 bin=${1##*/}
  curl --fail --silent --show-error --location --proto '=https' --retry 3 --max-time 180 \
    "https://github.com/$repo/releases/download/v$version/$archive" -o "$work/$archive"
  (cd "$work" && printf '%s  %s\n' "$checksum" "$archive" | sha256sum --check -)
  tar -xzf "$work/$archive" -C "$work" "$bin"
  install -m 755 "$work/$bin" "$dest/$bin"
}
install_tool aquasecurity/trivy 0.77.0 trivy_0.77.0_Linux-64bit.tar.gz \
  c9504e6ff8184b91e8e7266c84ad8538f76347f1e5488e07cb083855883cd9a6
if [[ ${2:-all} == all ]]; then
  install_tool gitleaks/gitleaks 8.30.1 gitleaks_8.30.1_linux_x64.tar.gz \
    551f6fc83ea457d62a0d98237cbad105af8d557003051f41f3e7ca7b3f2470eb
fi
