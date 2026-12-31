#!/bin/sh
# Run in the disposable integration environment only.
set -eu
test "${SF_DISPOSABLE:-}" = 1
export VAULT_ADDR=${VAULT_ADDR:-http://127.0.0.1:8200}
login() {
    vault write -field=token auth/approle/login - < "${IDENTITY_DIR:-/identity}/login.json"
}
denied() {
    if result=$(VAULT_TOKEN="$token" vault "$@" 2>&1); then exit 1; fi
    case "$result" in
        *"Code: 403."*) ;;
        *) exit 1 ;;
    esac
}
token=$(login)
test "$(VAULT_TOKEN="$token" vault read -field=username database/static-creds/secureflow)" = sf_runtime
denied read database/static-creds/secureflow
token=$(login)
denied read database/config/secureflow
token=$(login)
denied write -force database/rotate-role/secureflow
echo "OK: AppRole read allowed, token reuse, config access and rotation denied (403)"
