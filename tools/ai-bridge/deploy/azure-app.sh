#!/usr/bin/env bash
# Deploy the verified amd64 image only after azure-prepare.sh and UID/GID checks.
set -euo pipefail
SUB="Azure for Students"
azs() { az "$@" --subscription "$SUB" --only-show-errors; }
[[ "$(az account show --only-show-errors --query name -o tsv)" == "$SUB" ]] &&
[[ "$(az account show --only-show-errors --query state -o tsv)" == Enabled ]] || { echo "STOP: student subscription not confirmed" >&2; exit 1; }
if [[ $# != 6 ]]; then
  echo "Usage: $0 RESOURCE_GROUP REGION REGISTRY_NAME IMAGE_TAG APP_UID APP_GID" >&2
  exit 2
fi
RG="$1"; LOC="$2"; ACR="$3"; TAG="$4"; APP_UID="$5"; APP_GID="$6"; APP=unfurl-ai
[[ "$APP_UID" =~ ^[1-9][0-9]*$ && "$APP_GID" =~ ^[1-9][0-9]*$ ]] || { echo "Non-root numeric UID and GID required"; exit 1; }
if [[ "$(azs containerapp list -g "$RG" --query "[?name=='$APP'] | length(@)" -o tsv)" != "0" ]]; then
  echo "STOP: app already exists; do not overwrite it or its secret"; exit 1
fi
REGISTRY="$(azs acr show -g "$RG" -n "$ACR" --query loginServer -o tsv)"
DIGEST="$(azs acr repository show -n "$ACR" --image "bridge:$TAG" --query digest -o tsv)"
[[ "$DIGEST" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "STOP: could not resolve immutable image digest" >&2; exit 1; }
if [[ -n "${EXPECTED_IMAGE_DIGEST:-}" && "$DIGEST" != "$EXPECTED_IMAGE_DIGEST" ]]; then
  echo "STOP: imported image digest differs from verified build" >&2; exit 1
fi
IDENTITY="$(azs identity show -g "$RG" -n unfurl-pull --query id -o tsv)"
ENV_SCOPE="$(azs containerapp env show -g "$RG" -n "${AZURE_ENVIRONMENT_NAME:-unfurl-env}" --query id -o tsv)"
# Contains a deliberately invalid placeholder only; no real key or credential.
SPEC="$(mktemp -t unfurl-azure-spec.XXXXXX)"
cat > "$SPEC" <<YAML
location: $LOC
identity:
  type: UserAssigned
  userAssignedIdentities:
    "$IDENTITY": {}
properties:
  managedEnvironmentId: "$ENV_SCOPE"
  workloadProfileName: Consumption
  configuration:
    activeRevisionsMode: Single
    ingress:
      external: true
      targetPort: 8080
      transport: auto
      allowInsecure: false
    registries:
      - server: "$REGISTRY"
        identity: "$IDENTITY"
    secrets:
      - name: gemini-api-key
        value: placeholder-not-a-real-key
  template:
    containers:
      - name: bridge
        image: "$REGISTRY/bridge@$DIGEST"
        resources:
          cpu: 0.25
          memory: 0.5Gi
        env:
          - name: GEMINI_API_KEY
            secretRef: gemini-api-key
          - name: TOTAL_USD_LIMIT
            value: "20"
          - name: DAILY_LIMIT
            value: "100"
          - name: MAX_PER_DAY_PER_CALLER
            value: "30"
          - name: MAX_PER_MINUTE
            value: "4"
          - name: MAX_CONCURRENT
            value: "4"
          - name: CLIENT_IP_HEADER
            value: X-Forwarded-For
          - name: LEDGER_PATH
            value: /data/gemini-usage.json
        volumeMounts:
          - volumeName: ledger
            mountPath: /data
        probes:
          - type: Readiness
            httpGet:
              path: /health
              port: 8080
    volumes:
      - name: ledger
        storageType: AzureFile
        storageName: ledger
        mountOptions: uid=$APP_UID,gid=$APP_GID,file_mode=0600,dir_mode=0700
    scale:
      minReplicas: 1
      maxReplicas: 1
YAML
azs containerapp create -g "$RG" -n "$APP" --yaml "$SPEC" \
  --query "{provisioning:properties.provisioningState,fqdn:properties.configuration.ingress.fqdn}" -o table
echo "Placeholder deployed only. Complete the preflight checks in docs/azure-hosting.md before enabling the real key."
