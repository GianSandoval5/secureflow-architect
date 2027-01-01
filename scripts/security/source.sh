#!/usr/bin/env bash
# Run from the repository root. All controls fail closed on scanner errors.
set -euo pipefail
umask 077
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
if [[ $(git rev-parse --is-shallow-repository) != false ]]; then
  echo 'A complete checkout is required.' >&2
  exit 1
fi

# Only accept an actual detection (42), never a crashed or missing scanner.
expect_block() {
  local code=0
  "$@" >"$work/negative.log" 2>&1 || code=$?
  [[ $code == 42 ]] || { echo "Expected rejection, got status $code" >&2; exit 1; }
}

mkdir "$work/fixture"
python3 - "$work/fixture" <<'PY'
from pathlib import Path
import secrets
import sys
# Disposable pattern match, never issued by any service.
value = "ghp_" + secrets.token_hex(18)
Path(sys.argv[1], "fixture.txt").write_text("token=" + value + "\n")
PY
expect_block gitleaks dir --no-banner --redact=100 --exit-code 42 "$work/fixture"
printf '%s\n' 'FROM alpine:3.23' 'USER root' > "$work/fixture/Dockerfile"
expect_block trivy config --quiet --skip-check-update --severity HIGH,CRITICAL \
  --exit-code 42 "$work/fixture/Dockerfile"
echo 'OK: synthetic secret and root Dockerfile rejected'

# The full Git history includes files deleted in subsequent commits.
gitleaks git --no-banner --redact=100 --log-opts="--all" --exit-code 42 .
trivy config --quiet --skip-check-update --include-non-failures --format json \
  --output "$work/dockerfile.json" --exit-code 42 Dockerfile
python3 - "$work/dockerfile.json" <<'PY'
import json
import sys
from pathlib import Path
reports = json.loads(Path(sys.argv[1]).read_text())["Results"]
checks = [r["MisconfSummary"] for r in reports if r.get("Type") == "dockerfile"]
if len(checks) != 1 or not checks[0].get("Successes") or checks[0].get("Failures"):
    raise SystemExit("Missing or unsuccessful Dockerfile checks")
print("OK: Dockerfile checks passed", checks[0]["Successes"])
PY
