#!/bin/sh
set -eu
export VAULT_ADDR=${VAULT_ADDR:-http://127.0.0.1:8200}
export VAULT_TOKEN=$(cat "${SECRETS_DIR:-/run/secrets}/vault-root")
vault write -force database/rotate-role/secureflow >/dev/null
echo "PostgreSQL rotation requested."
