#!/usr/bin/env bash
# Accept only the immutable ID of the local application build.
set -euo pipefail
image=${1:?Pass the application image ID}
[[ $image =~ ^sha256:[0-9a-f]{64}$ ]] || exit 1
output=target/security
mkdir -p "$output"
trivy image --image-src docker --scanners vuln --list-all-pkgs --timeout 12m \
  --no-progress --format json --output "$output/trivy.json" "$image"
trivy convert --format cyclonedx --output "$output/sbom.cdx.json" "$output/trivy.json"
python3 scripts/security/policy.py inventory "$image" "$output"
