# k3s and a dataset operator

Goal (#167): before building it, know that k3s can run VidStream and bring up a Label Studio per dataset with no one at the keyboard. Checked 2026-11-28 on local k3d **5.9.0**: k3s **v1.37.2+k3s1** with its Traefik **3.7.15** (amd64, WSL2), cert-manager **1.21.3** against Pebble **2.10.3**, Java Operator SDK **5.7.0** (fabric8 **8.0.0**) with Spring Boot **4.1.2** and Java 25, Testcontainers k3s **2.0.5**. The Label Studio was the patched image (`vidstream-label-studio:it`); the gate was a stand-in (nginx). Test users only.

Then on the A1 host (arm64), 2026-11-29: see [On A1](#on-a1).

## Gate: Traefik ForwardAuth

The dataset host goes through a `forwardAuth` Middleware to the gate, then to Label Studio. The gate answers 200 with both the user and the instance's secret, and Traefik copies them:

```yaml
forwardAuth:
  address: http://web.<ns>.svc:8080/internal/gate
  authResponseHeaders: [X-Vidstream-User, X-Vidstream-Gate]
```

So the secret is in no proxy config: only the gate (which derives it, `InstanceSecrets`) and the instance's Secret have it.

| Test (as in [sso.md](label-studio/sso.md)) | Result |
|---|---|
| No session | 401 |
| No session; the client sends a user and the secret | 401 |
| Session; the client sends another user and a guessed secret | Both replaced by the gate's |
| Gate 200 without a user; the client sends one and the secret | Both removed: a header in `authResponseHeaders` is deleted, then set only from the gate's answer |
| Header names in other case (`x-vidstream-user`, `X-VIDSTREAM-USER`) | Replaced: Go canonicalizes them |
| **Underscores** (`X_Vidstream_User`, `X-Vidstream_User`, …) | **Reach Label Studio** (pitfalls) |
| The gate receives | `X-Forwarded-Host`, `-Uri`, `-Method` and the cookie |

## Routes

| Rule | Result |
|---|---|
| VidStream host: `` Host(`d`) && !PathPrefix(`/internal/`) `` | `/internal/gate` 404, also as `//internal/gate`, `/%69nternal/gate`, `/x/../internal/gate`. `/INTERNAL/gate` passes: Spring matches paths case-sensitively, so it is 404 there |
| `s3.` host: `` Host(…) && Method(`PUT`) && QueryRegexp(`X-Amz-Signature`, `.+`) `` | Signed PUT passes; unsigned, empty signature or GET: 404. `Host` reaches the backend unchanged (the signature covers it) |
| gRPC to the web node | Checked in [grpc.md](grpc.md) (Traefik `h2c` service) |

## Label Studio's outbound calls

Checked 2026-11-29 on k3d, upstream image 1.23.2, stand-in servers (`traefik/whoami`). Compose put web and Garage on a `/29` carved out of the SSRF list; k3s has no such network. Instead, Services with a fixed `clusterIP` in `10.43.250.0/29`, carved out of `10.0.0.0/8` in the list (the other defaults kept, `192.168.0.0/16` whole):

| Target | S3 storage validate | Webhook |
|---|---|---|
| Fixed ClusterIP in the hole, by its Service FQDN | Passes | Created, delivered on an annotation |
| Another Service's ClusterIP | 403 "reserved network address" | 403 |
| A pod IP | 403 | 403 |

A NetworkPolicy on Label Studio's egress (DNS, and the web pod only) is enforced by k3s: other Services, the API server (`10.43.0.1`) and the internet are refused; web still answers.

## Garage admin API

Garage **v2.5.0**, `[admin] api_bind_addr` with `GARAGE_ADMIN_TOKEN`; no token → 403.

| Call | Result |
|---|---|
| `GET /v2/GetClusterLayout` on a new node | `roles: []`; `GetClusterStatus` gives the node `id` |
| `POST /v2/UpdateClusterLayout` (the node, a zone, a capacity), then `ApplyClusterLayout` `version + 1` | Ready. Applying again → 500 "Invalid new layout version": check `roles` first |
| Any key or bucket call before the layout | 500 "Layout not ready" |
| `POST /v2/ImportKey` | 200; again → 409 `KeyAlreadyExists` |
| `POST /v2/UpdateKey?id=` `allow.createBucket` | 200, also again |
| `POST /v2/CreateBucket` | 200; again → 409 `BucketAlreadyExists`. `GetBucketInfo?globalAlias=` gives its `id` (404 if none) |
| A bucket made by S3's `CreateBucket` | Named for the creating key only (a local alias): no other key finds it by name, and `GetBucketInfo?globalAlias=` → 404. Make buckets through the admin API |
| `POST /v2/AllowBucketKey` read only | 200, also again; Label Studio then validates the bucket with that key (a wrong secret fails) |

## Local images

`k3d image import` of a single-platform image built locally works. A pulled multi-platform image (`heartexlabs/label-studio`) reports success but is missing from the node (Docker Desktop's containerd store); `docker save --platform linux/amd64` then `ctr -n k8s.io images import` works. Pulled images need neither: the node pulls them.

## Certificates per dataset host

cert-manager, a `Certificate` per `<dataset>.<domain>` (HTTP-01 through Traefik), served by the route's `tls.secretName`.

| Test | Result |
|---|---|
| New host | Certificate `Ready` in ~22 s; Traefik serves it with no restart |
| 3 hosts | One certificate each, SAN = the host |
| RAM | 3 pods, ~53 MiB |

Chosen over Traefik's own ACME: a `Certificate` has a `Ready` condition the operator can wait on, the certificate is a Secret (kept if Traefik is reinstalled), and it costs ~53 MiB. Traefik's ACME was not tried.

## Operator

A Spring Boot app with JOSDK (no starter) and the fabric8 JDK HTTP client, a `Dataset` CRD generated from the class (`crd-generator-api-v2`), and a Deployment as a JOSDK dependent:

| Test | Result |
|---|---|
| `Dataset` created | Deployment created, owned by the `Dataset`; status `ready` ~16–24 s later (image pull included) |
| Re-reconcile with nothing changed | Deployment not written (same `resourceVersion`) |
| Deployment scaled by hand | Put back |
| `Dataset` deleted | Deployment removed (owner reference) |
| IT on Testcontainers k3s | k3s up in 18–23 s |

## Scale to zero

| Test | Result |
|---|---|
| Label Studio Deployment 0 → 1, database already migrated (SQLite on a PVC) | 200 through the gate after 31–36 s (3 runs) |
| First start (migrations) | ~110 s |
| At 0 replicas | Traefik answers 503 |

## Memory, idle

| Process (RSS in the k3s node) | MiB |
|---|---|
| k3s (server and agent) | ~800 |
| containerd and shims | ~320 |
| Traefik | ~110 |
| CoreDNS, metrics-server, local-path | ~170 |
| One Label Studio (2 uwsgi processes) | ~410 (`kubectl top`) |

RSS counts shared pages more than once: an upper bound.

## On A1

Oracle A1 ([oracle.md](oracle.md)): 2 OCPU, 12 GB, Ubuntu 24.04 arm64; k3s **v1.37.2+k3s1**, removed afterwards.

| Test | Result |
|---|---|
| Install to Traefik ready | Under 1 min |
| Idle, no app | +0.84 GiB used: k3s ~660 MiB, containerd ~240, Traefik ~100, CoreDNS ~60, metrics-server ~65 (RSS) |
| Patched Label Studio image | Builds on arm64 in 35 s (the base image is multi-arch); needs buildx (the Dockerfile's heredocs) |
| Label Studio first start (migrations, SQLite on a PVC) | 75 s |
| Scale 0 → 1, migrated | `/health` 200 after 31–34 s in 9 of 10 runs; once 168 s, with no restart (cause not caught) |
| One Label Studio, idle | 408 MiB; node at 137m CPU (6 %), 1.8 GiB used of 11.6 |
| Let's Encrypt (production), cert-manager HTTP-01 through Traefik, host `echo.<ip>.sslip.io` | `Ready` in 23 s; trusted from the internet (issuer Let's Encrypt, 90 days). cert-manager ~55 MiB |

Ports 80 and 443 were opened for it (OCI security list and the host's iptables), then closed.

## Pitfalls

| Pitfall | Effect | Fix |
|---|---|---|
| uwsgi maps `X_Vidstream_User` and `X-Vidstream-User` to the same `HTTP_X_VIDSTREAM_USER`, joined with `, ` | A member who adds `X_Vidstream_User: x` is signed in as a new user `alice@…, x` (reproduced). Not an existing user: the gate's value comes first. The same through Caddy today | The middleware takes only a single valid email. A joined `X-Vidstream-Gate` already fails the secret check (401) |
| Stripping underscore names at the proxy | Each `-`/`_` mix is another name; a list misses some (reproduced) | Fix in the middleware, not the proxy |
| `command:` in a pod replaces the image's entrypoint | `label-studio-uwsgi` not found | `args:`, as Docker's `command` |
| `X-Forwarded-Host` keeps a non-default port | `echo.vs.test:18080` | The gate drops the port before matching a dataset |
| fabric8 8.0 asks for Jackson 3.2.3; Boot 4.1.2 manages 3.1.7 | Gradle takes 3.2.3 | Pass with either; keep Boot's |
| cert-manager checks HTTP-01 itself before asking the CA | Fails while the host does not resolve inside the cluster | Real DNS; in k3d, a CoreDNS `coredns-custom` entry |
| JOSDK patches status after the `Dataset` is deleted | One `404` warning in the log | Harmless |

## Consequences for the build

- Fix first, on the current stack: the middleware rejects a user header that is not a single email (#169 does not depend on it).
- #169: Traefik IngressRoutes and Middlewares as above; the gate answers the instance's secret; cert-manager with a `ClusterIssuer` (Let's Encrypt). Web and Garage Services on fixed ClusterIPs carved out of `ssrf.env`, and a NetworkPolicy on Label Studio's egress. The web node sets Garage up through its admin API: the layout and its own key at startup, each dataset's read key with its bucket; no init script.
- #170: JOSDK without the starter, fabric8 JDK client, `Dataset` CRD from the class; the operator owns each instance's Deployment, Service, PVC, IngressRoute and Certificate, and reports `Ready` once Label Studio answers and the certificate is issued.
- #155: waking an instance takes ~30 s, on A1 too (once 168 s): the gate answers a "starting" page while it scales up, as Traefik only answers 503.
- A1 fits the platform with room to spare: ~0.8 GiB for k3s, ~0.4 GiB per running Label Studio.
- The A1 deploy opens 80 and 443 (OCI security list and iptables) for Let's Encrypt.
