# Azure Container Apps deployment

This is a deployment guide for the frozen Unfurl application. It does not change the application or bridge code. Do not treat this document as evidence of a live deployment.

## Cost and account boundary

Use the existing Azure for Students credit and leave its spending limit enabled. Do not upgrade its plan or attach a payment card. The Consumption workload with one resident replica, Basic container registry, Azure Files share and builds can consume the student credit. The application budget below covers Gemini API usage only and is NOT an Azure budget.

Use Azure Cloud Shell in Bash mode, or install the official Azure CLI and its current Container Apps extension. Sign in yourself, then select the existing student subscription. Stop if the name or state is not correct. An ephemeral Cloud Shell session may require uploading local scripts again.

```bash
az account set --subscription "Azure for Students"
az account show --query '{name:name,state:state}' -o table
az extension add --name containerapp --upgrade --allow-preview true
```

Choose a permitted region; the subscription policy can restrict the available list. Avoid paid workload profiles or premium registries. Provider registration is a prerequisite. Keep all resources in a dedicated resource group and do not turn on registry admin credentials.

## Build and configure

Build the public source from the frozen main commit with `tools/ai-bridge/Dockerfile`. The required architecture is linux/amd64. If Azure Container Registry Tasks are unavailable on the student subscription, use a local Docker buildx build and ordinary authenticated registry push after signing into the Azure CLI; never retrieve or print an ACR token or password.

Create the Container Apps environment in WorkloadProfiles mode with only the included Consumption workload profile, no dedicated profile, no Log Analytics workspace, and a dedicated classic Standard Azure Files SMB share with a managed identity. The environment identity requires Storage File Data SMB MI Admin on the storage account, with SMBOAuth enabled. The app needs a separate managed identity with AcrPull on the registry. See [Azure Files volume configuration](https://learn.microsoft.com/en-us/azure/container-apps/storage-mounts). The Express environment does not support environment-level managed identity, so do not use the CLI default. If an empty environment was created in Express mode, convert that existing environment with `az containerapp env update --subscription "Azure for Students" -g "$RESOURCE_GROUP" -n "$ENVIRONMENT" --environment-mode WorkloadProfiles`. The control plane can continue updating after the CLI wait times out. Query the actual provisioning state and workload profile types before retrying or creating another environment; proceed only when the state is Succeeded and the only profile is Consumption. Avoid duplicate environments. No storage key, ACR password, or key vault key is required for the managed identity design. If keyless SMB is not supported in the region or subscription, stop before deploying a service with ephemeral ledger storage.

The volume mount must use storage type AzureFile, access ReadWrite, and mount path /data. Set the UID and GID to the Docker image's actual app user, and use owner-only file and directory permissions (for example uid=1000,gid=1000,file_mode=0600,dir_mode=0700,if that image's identity is verified). The ledger uses an atomic replacement and both writes and rename must work.

Use external HTTPS ingress on port 8080, no insecure HTTP, one active revision only and minReplicas=maxReplicas=1. Configure the variables below. The application starts with a deliberately invalid placeholder stored in a secret named gemini-api-key. Use only synthetic valid PNGs with the invalid placeholder during the ingress preflight. Do not install the real key until preflight is complete. If this is not an empty new Container App, do not overwrite its secrets.

| Variable | Value |
| --- | --- |
| GEMINI_API_KEY | secretRef: gemini-api-key |
| TOTAL_USD_LIMIT | 20 |
| DAILY_LIMIT | 100 |
| MAX_PER_DAY_PER_CALLER | 30 |
| MAX_PER_MINUTE | 4 |
| MAX_CONCURRENT | 4 |
| LEDGER_PATH | /data/gemini-usage.json |
| CLIENT_IP_HEADER | X-Forwarded-For |

Microsoft's [ingress documentation](https://learn.microsoft.com/en-us/azure/container-apps/ingress-overview) says only the rightmost value of X-Forwarded-For is added by Azure Container Apps. The existing bridge's caller_address() selects the rightmost comma-separated element and applies IPv4 or IPv6 /64 grouping. Use direct HTTPS ingress only. This is a documentation/code match, not a deployment proof. Duplicate header lines and any additional proxy need testing before the key is inserted. If spoofing works or unrelated clients accumulate under a single identity, stop and correct the ingress design rather than raising the limits.

## Preflight before enabling real Gemini access

- Confirm the live app configuration has one active revision, one replica, the specified limits, and the persistent writable mount. Inspect only config metadata, never the secret values.
- Send a request to HTTPS /health and check status ok.
- POST non-PNG bytes labelled image/png to /design. Expect HTTP 400. This exercises input validation without an upstream request.
- With no real key installed, use a locally generated valid small PNG and send four requests from the same network then a fifth promptly with a fabricated X-Forwarded-For prefix. The fifth must return HTTP 429 rate_limit; repeat with duplicate header lines to make sure the spoof does not evade the limit. Watch rate limits, avoid sending many requests, and only use a test endpoint you own. Repeat from a different network during the first caller's rate exclusion; that visitor should not receive the first caller's rate limit. A bad key upstream may return 429 or 503, so inspect the response error token and distinguish it from the bridge's own rate_limit.
- Confirm non-root app UID and persistence. In the running container verify the UID/GID and that /data is writable. After the placeholder probes, inspect only the usage ledger day, request count and reserved amounts. Restart the active revision, wait for a replacement replica, and confirm the existing usage record remains and /health is healthy. If there is no usage record, a separate harmless marker may serve as a mount test, but it does not by itself prove budget-ledger persistence. Do not edit the actual budget ledger by hand.
- Do not enable the key until the above verification has been completed. The owner-only set-key.sh is kept locally outside the repository. It prompts without echo, updates the dedicated secret, restarts the existing single revision, then checks /health. It does not prove that Gemini has accepted a valid key; the owner must test with a real drawing afterward.
- Build from frozen main with the live HTTPS address per [release.md](release.md). Do not claim live cloud AI unless the signed release on a clean device has successfully reached the hosted service.

## Operations

The fixed replica count and persistent ledger are necessary because the bridge's per-caller counters remain in memory and total budget is stored in a single persistent file. A restart resets minute/day per-caller counters but not the persisted total and daily ledger. Keep a daily watch on Azure credit and Gemini cost independently. Soft stop via SERVICE_PAUSED; turn off compute when no longer needed only with the owner's approval. Do not delete resources or deploy another revision concurrently without checking the ledger and single-instance constraint.


The deployment-only workflow builds the five public Docker context inputs from the pinned frozen source on a standard Linux GitHub-hosted runner. Its published container is solely a deployment artifact, not a GitHub Release. If the image has intentionally been made public, import it into the student registry with the native ACR import command and no credentials, then use SKIP_CLOUD_BUILD=1 and IMAGE_TAG to continue the preparation script. Verify architecture and UID/GID from the workflow output and import digest before applying the app script. Set EXPECTED_IMAGE_DIGEST to the verified build digest; the deployment script resolves the registry tag and pins the image by digest.
