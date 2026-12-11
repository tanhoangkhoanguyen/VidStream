#!/usr/bin/env bash
# The deploy user's only command (cloud-init.yaml), run by CI (#140) as root: brings the host to
# one release. SSH_ORIGINAL_COMMAND: <tag> <vidstream digest> <vidstream-label-studio digest>.
set -euo pipefail
images=ghcr.io/tanhoangkhoanguyen
digest='^sha256:[0-9a-f]{64}$'

read -r tag app ls extra <<< "${SSH_ORIGINAL_COMMAND:-}"
if ! [[ $tag =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ && $app =~ $digest && $ls =~ $digest && -z $extra ]]; then
  echo "Usage: vX.Y.Z sha256:<vidstream> sha256:<vidstream-label-studio>" >&2
  exit 2
fi
# One deploy at a time.
exec 9> /run/vidstream-deploy.lock
flock -n 9 || { echo "Another deploy is running." >&2; exit 1; }

# The release's manifests, with the host's config and secrets (docs/ops.md).
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git clone -q --depth 1 --branch "$tag" https://github.com/tanhoangkhoanguyen/VidStream.git "$work/repo"
prod=$work/repo/deploy/overlays/prod
install -m 600 /etc/vidstream/.env "$prod/.env"
cp /etc/vidstream/config.env "$prod/config.env"
echo "LABEL_STUDIO_IMAGE=$images/vidstream-label-studio@$ls" >> "$prod/config.env"
mkdir "$work/release"
cat > "$work/release/kustomization.yaml" <<END
resources: [../repo/deploy/overlays/prod]
images: [{name: $images/vidstream, digest: $app}]
END

kubectl apply -f https://github.com/cert-manager/cert-manager/releases/download/v1.21.3/cert-manager.yaml > /dev/null
kubectl -n cert-manager rollout status deploy/cert-manager-webhook --timeout=180s
kubectl apply -k "$work/release"
# Ready means each pod's readiness probe passes: the web's is its health.
for w in statefulset/postgres statefulset/garage deploy/operator deploy/web; do
  kubectl -n vidstream rollout status "$w" --timeout=300s
done
echo "Deployed $tag"
