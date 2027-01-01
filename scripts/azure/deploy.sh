#!/usr/bin/env bash
set -euo pipefail
[[ ${GITHUB_EVENT_NAME:-} == workflow_dispatch && ${GITHUB_REF:-} == refs/heads/main ]]
[[ ${AZURE_ENABLED:-} == true && ${CONFIRM:-} == APPLY-SECUREFLOW ]]
[[ $MODE == platform || $MODE == release ]]
: "${TF_VAR_platform:?Missing platform configuration}"
: "${STATE_ACCOUNT:?Missing storage account}" "${STATE_CONTAINER:?Missing blob container}"
tf() { terraform -chdir=infra/azure "$@"; }
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
export DOCKER_CONFIG="$work/docker"
mkdir -m 700 "$DOCKER_CONFIG"
tf init -input=false -lockfile=readonly \
  -backend-config="storage_account_name=$STATE_ACCOUNT" -backend-config="container_name=$STATE_CONTAINER"
unset TF_VAR_digest TF_VAR_services
image=
if [[ $MODE == release ]]; then
  : "${SERVICES:?Missing service endpoints}"
  [[ "$IMAGE_ID" =~ ^sha256:[a-f0-9]{64}$ ]]
  registry=$(tf output -raw registry)
  [[ "$registry" =~ ^[a-z0-9]+\.azurecr\.io$ ]]
  suffix=$(python3 -c 'import json,os;print(json.loads(os.environ["TF_VAR_platform"])["suffix"])')
  [[ "$registry" == "sf${suffix}acr.azurecr.io" ]]
  docker load -i "$RUNNER_TEMP/release.tar"
  [[ $(docker image inspect --format '{{.Id}}' "$IMAGE_ID") == "$IMAGE_ID" ]]
  az acr login --name "${registry%%.*}"
  tag="$registry/secureflow:$GITHUB_SHA-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT"
  docker tag "$IMAGE_ID" "$tag"
  docker push "$tag" | tee "$work/push"
  digest=$(sed -nE 's/^.*digest: (sha256:[0-9a-f]{64}) size: .*/\1/p' "$work/push")
  [[ "$digest" =~ ^sha256:[a-f0-9]{64}$ ]]
  image="$registry/secureflow@$digest"
  docker pull "$image"
  [[ $(docker image inspect --format '{{.Id}}' "$image") == "$IMAGE_ID" ]]
  export TF_VAR_digest="$digest" TF_VAR_services="$SERVICES"
fi
tf plan -input=false -lock-timeout=3m -out="$work/plan"
tf show -json "$work/plan" | python3 scripts/azure/guard.py "$MODE" "$image"
tf apply -input=false -lock-timeout=3m "$work/plan"
if [[ $MODE == release ]]; then
  app="sf-$suffix"
  group=$(python3 -c 'import json,os;print(json.loads(os.environ["TF_VAR_platform"])["resource_group"])')
  for attempt in {1..30}; do
    if az containerapp show -n "$app" -g "$group" -o json | python3 -c '
import json, sys
p = json.load(sys.stdin)["properties"]
assert p["provisioningState"] == "Succeeded" and p.get("latestRevisionName")
assert p["latestRevisionName"] == p.get("latestReadyRevisionName")
assert p["template"]["containers"][0]["image"] == sys.argv[1]' "$image"; then
      echo "Ready revision verified: $image"
      exit 0
    fi
    sleep 10
  done
  echo "Revision readiness not confirmed" >&2
  exit 1
fi
