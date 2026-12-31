#!/bin/sh
set -eu
umask 077
cd "$(dirname "$0")"
secrets=${SECRETS_DIR:-/run/secrets}
identity=${IDENTITY_DIR:-/identity}
ready=${READY_FILE:-/tmp/ready}
rm -f "$ready"
export VAULT_ADDR=${VAULT_ADDR:-http://127.0.0.1:8200}
export VAULT_TOKEN=$(cat "$secrets/vault-root")
# Dev server output contains bootstrap material. Never forward it to container logs.
VAULT_DEV_ROOT_TOKEN_ID="$VAULT_TOKEN" vault server -dev -dev-no-store-token \
    -dev-listen-address="${VAULT_LISTEN:-0.0.0.0:8200}" >/dev/null 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
trap 'exit 0' INT TERM
until vault status >/dev/null 2>&1; do kill -0 "$pid"; sleep 1; done

vault secrets enable database
vault write database/config/secureflow plugin_name=postgresql-database-plugin \
    allowed_roles=secureflow username=sf_rotator password=- \
    connection_url="postgresql://{{username}}:{{password}}@${DB_ADDRESS:-postgres:5432}/secureflow?sslmode=disable" \
    < "$secrets/rotator" >/dev/null
vault write database/static-roles/secureflow db_name=secureflow username=sf_runtime \
    rotation_period="${ROTATION_PERIOD:-24h}" \
    rotation_statements="SELECT public.rotate_runtime('{{password}}')" >/dev/null
vault policy write sf-runtime runtime.hcl
vault auth enable approle
vault write auth/approle/role/secureflow token_policies=sf-runtime \
    token_no_default_policy=true token_ttl=60s token_num_uses=1 >/dev/null
role=$(vault read -field=role_id auth/approle/role/secureflow/role-id)
secret=$(vault write -force -field=secret_id auth/approle/role/secureflow/secret-id)
printf '{"role_id":"%s","secret_id":"%s"}' "$role" "$secret" > "$identity/login.tmp"
chown "${APP_OWNER:-10001:10001}" "$identity/login.tmp"
mv "$identity/login.tmp" "$identity/login.json"
unset VAULT_TOKEN secret role
touch "$ready"
wait "$pid"
