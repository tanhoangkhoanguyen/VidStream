#!/usr/bin/env bash
# Brings VidStream up on a local k3d cluster, or updates it: rerun after a code change.
# Usage: up.sh [k3d|smoke]. smoke: Box is fake (../smoke), for ./gradlew smokeTest.
# Needs docker, k3d, kubectl, mkcert (its CA: mkcert -install), openssl and a JDK (keytool).
set -euo pipefail
cd "$(dirname "$0")"
overlay=${1:-k3d}
[[ $overlay =~ ^(k3d|smoke)$ ]] || { echo "Usage: up.sh [k3d|smoke]" >&2; exit 2; }
root=../../..
cluster=vidstream
domain=vidstream.localhost
kc() { kubectl --context "k3d-$cluster" "$@"; }
hmac() { printf %s "$1" | openssl dgst -sha256 -hmac "$VIDSTREAM_LABELSTUDIO_KEY" | awk '{print $NF}'; }

# Secrets, once: all but Box's, which you fill in (README.md); smoke needs none.
if [[ ! -f .env ]]; then
  hex() { openssl rand -hex "$1"; }
  cat > .env <<EOF
BOX_CLIENT_ID=
BOX_CLIENT_SECRET=
VIDSTREAM_TOKEN_KEY=$(openssl rand -base64 32)
VIDSTREAM_LABELSTUDIO_KEY=$(hex 32)
POSTGRES_PASSWORD=$(hex 16)
VIDSTREAM_DB_PASSWORD=$(hex 16)
GARAGE_RPC_SECRET=$(hex 32)
GARAGE_ADMIN_TOKEN=$(hex 32)
GARAGE_KEY_ID=GK$(hex 12)
GARAGE_SECRET_KEY=$(hex 32)
EOF
  if [[ $overlay == k3d ]]; then
    echo "Wrote .env: set BOX_CLIENT_ID and BOX_CLIENT_SECRET, then rerun." >&2
    exit 1
  fi
fi
set -a; . ./.env; set +a
if [[ $overlay == k3d && (-z $BOX_CLIENT_ID || -z $BOX_CLIENT_SECRET) ]]; then
  echo "Set Box's client in .env." >&2
  exit 1
fi

# Derived from the key, as InstanceSecrets derives them.
worker_token=$(hmac worker:k3d)
cat > derived.env <<EOF
WORKER_TOKEN=$worker_token
WORKER_TOKEN_SHA256=$(printf %s "$worker_token" | openssl dgst -sha256 | awk '{print $NF}')
EOF

# The worker trusts the JDK's CAs (Box) and mkcert's (this cluster's hosts). Made once: each make
# differs, and a new one restarts the worker. Delete it for a new CA.
ca=$(mkcert -CAROOT)
[[ -f $ca/rootCA.pem ]] || { echo "No mkcert CA: run mkcert -install." >&2; exit 1; }
if [[ ! -f truststore.p12 ]]; then
  jdk=$(dirname "$(dirname "$(command -v keytool)")")
  keytool -importkeystore -noprompt -srckeystore "$jdk/lib/security/cacerts" -srcstorepass changeit \
    -destkeystore truststore.p12 -deststoretype PKCS12 -deststorepass changeit 2>/dev/null
  keytool -importcert -noprompt -alias mkcert -file "$ca/rootCA.pem" \
    -keystore truststore.p12 -storepass changeit >/dev/null
fi

if ! k3d cluster get "$cluster" >/dev/null 2>&1; then
  k3d cluster create "$cluster" --image rancher/k3s:v1.37.2-k3s1 \
    -p 80:80@loadbalancer -p 443:443@loadbalancer --wait
fi

kc apply -f https://github.com/cert-manager/cert-manager/releases/download/v1.21.3/cert-manager.yaml >/dev/null
kc -n cert-manager rollout status deploy/cert-manager-webhook --timeout=180s
kc -n cert-manager create secret tls vidstream-ca --cert "$ca/rootCA.pem" --key "$ca/rootCA-key.pem" \
  --dry-run=client -o yaml | kc apply -f -

# Pods resolve the domain and every host under it to Traefik, as browsers here do to 127.0.0.1:
# cert-manager checks each dataset's host before asking the CA. k3s installs Traefik after the
# cluster is up.
until kc -n kube-system get svc traefik >/dev/null 2>&1; do sleep 2; done
traefik=$(kc -n kube-system get svc traefik -o jsonpath='{.spec.clusterIP}')
kc -n kube-system create configmap coredns-custom --dry-run=client -o yaml \
  --from-literal=vidstream.server="$domain:53 {
  template IN A $domain {
    answer \"{{ .Name }} 60 IN A $traefik\"
  }
  template IN AAAA $domain {
    rcode NOERROR
  }
}" | kc apply -f -
kc -n kube-system rollout restart deploy/coredns

(cd "$root" && ./gradlew -q :server:bootJar)
docker build -q -t vidstream:dev "$root/server"
docker build -q -t vidstream-label-studio:1.23.2 "$root/deploy/label-studio"
k3d image import -c "$cluster" vidstream:dev vidstream-label-studio:1.23.2

kc apply -k "../$overlay"
# Same tag, new image: restart to take it.
kc -n vidstream rollout restart deploy/web deploy/worker deploy/operator
kc -n vidstream rollout status deploy/web --timeout=300s
kc -n vidstream rollout status deploy/operator --timeout=300s
[[ $overlay == k3d ]] || kc -n vidstream rollout status deploy/box --timeout=120s
echo "Up: https://$domain"
