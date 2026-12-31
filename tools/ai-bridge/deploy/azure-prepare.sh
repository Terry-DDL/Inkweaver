#!/usr/bin/env bash
# Run only after confirming available student credit and the approved region.
# All Azure operations are scoped to the existing student subscription.
set -euo pipefail
SUB="Azure for Students"
azs() { az "$@" --subscription "$SUB" --only-show-errors; }
if [[ "$(az account show --only-show-errors --query name -o tsv)" != "$SUB" ]] ||
   [[ "$(az account show --only-show-errors --query state -o tsv)" != "Enabled" ]]; then
  echo "STOP: active student subscription not confirmed" >&2; exit 1
fi
if [[ $# != 4 ]]; then
  echo "Usage: $0 RESOURCE_GROUP REGION REGISTRY_NAME STORAGE_ACCOUNT_NAME" >&2; exit 2
fi
RG="$1"; LOC="$2"; ACR="$3"; SA="$4"; APP=unfurl-ai; ENV="${AZURE_ENVIRONMENT_NAME:-unfurl-env}"; SHARE=unfurl-ledger
if [[ -z "$RG" || -z "$LOC" || -z "$ACR" || -z "$SA" ]]; then exit 2; fi
[[ -f tools/ai-bridge/Dockerfile ]] || { echo "Run from the repository root" >&2; exit 1; }
azs group create -n "$RG" -l "$LOC" -o none
for rp in Microsoft.ContainerRegistry Microsoft.App Microsoft.Storage Microsoft.ManagedIdentity; do
  azs provider register --namespace "$rp" --wait -o none
done
azs acr create -g "$RG" -n "$ACR" -l "$LOC" --sku Basic --admin-enabled false -o none
REGISTRY="$(azs acr show -n "$ACR" -g "$RG" --query loginServer -o tsv)"
TAG="${IMAGE_TAG:-$(git rev-parse --short HEAD)}"
if [[ "${SKIP_CLOUD_BUILD:-0}" == 1 ]]; then
  azs acr repository show --name "$ACR" --image "bridge:$TAG" --query name -o none
else
  azs acr build --registry "$ACR" --platform linux/amd64 --image "bridge:$TAG" --file tools/ai-bridge/Dockerfile .
fi
# If ACR Tasks is unavailable, stop here. No other paid resource is needed until an image exists.
azs storage account create -g "$RG" -n "$SA" -l "$LOC" --sku Standard_LRS --kind StorageV2 \
  --allow-blob-public-access false --allow-shared-key-access false --https-only true -o none
azs storage account update -g "$RG" -n "$SA" --enable-smb-oauth true -o none
azs storage share-rm create -g "$RG" --storage-account "$SA" -n "$SHARE" --quota 1 -o none
azs containerapp env create -g "$RG" -n "$ENV" -l "$LOC" --environment-mode WorkloadProfiles --logs-destination none -o none
azs containerapp env identity assign -g "$RG" -n "$ENV" --system-assigned -o none
ENV_PRINCIPAL="$(azs containerapp env show -g "$RG" -n "$ENV" --query identity.principalId -o tsv)"
STORAGE_SCOPE="$(azs storage account show -g "$RG" -n "$SA" --query id -o tsv)"
azs role assignment create --assignee-object-id "$ENV_PRINCIPAL" --assignee-principal-type ServicePrincipal \
  --role 'Storage File Data SMB MI Admin' --scope "$STORAGE_SCOPE" -o none
azs containerapp env storage set -g "$RG" -n "$ENV" --storage-name ledger --storage-type AzureFile \
  --azure-file-account-name "$SA" --azure-file-share-name "$SHARE" --azure-file-identity system --access-mode ReadWrite -o none
azs identity create -g "$RG" -n unfurl-pull -l "$LOC" -o none
APP_IDENTITY="$(azs identity show -g "$RG" -n unfurl-pull --query id -o tsv)"
APP_PRINCIPAL="$(azs identity show -g "$RG" -n unfurl-pull --query principalId -o tsv)"
ACR_SCOPE="$(azs acr show -g "$RG" -n "$ACR" --query id -o tsv)"
azs role assignment create --assignee-object-id "$APP_PRINCIPAL" --assignee-principal-type ServicePrincipal \
  --role AcrPull --scope "$ACR_SCOPE" -o none
ENV_SCOPE="$(azs containerapp env show -g "$RG" -n "$ENV" --query id -o tsv)"
echo "Provisioned registry and storage. Before deploying app: verify registry image architecture, user UID/GID and role propagation."
echo "Use a YAML app spec with identity $APP, one replica, /data mount, secret placeholder, and limits in docs/azure-hosting.md."
