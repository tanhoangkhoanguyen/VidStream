#!/bin/bash
# Each boot of a worker VM (Container-Optimized OS): its token from Secret Manager, as the VM's
# service account, then the worker container. Rendered by Terraform (workers.tf).
set -euo pipefail
metadata=http://metadata.google.internal/computeMetadata/v1
access=$(curl -fsS -H "Metadata-Flavor: Google" "$metadata/instance/service-accounts/default/token" |
  sed -nE 's/.*"access_token": *"([^"]+)".*/\1/p')
token=$(curl -fsS -H "Authorization: Bearer $access" \
  "https://secretmanager.googleapis.com/v1/${secret}/versions/latest:access" |
  sed -nE 's/.*"data": *"([^"]+)".*/\1/p' | base64 -d)

docker rm -f worker 2> /dev/null || true
# Its stop timeout covers the worker's own (25 s, Worker.STOP_TIMEOUT): it releases its jobs.
docker run -d --name worker --restart unless-stopped --stop-timeout 28 \
  -e VIDSTREAM_ROLE=worker \
  -e VIDSTREAM_WORKER_SERVER=${server} \
  -e VIDSTREAM_WORKER_SLOTS=${slots} \
  -e VIDSTREAM_WORKER_TOKEN="$token" \
  -e JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75 \
  ${image}
