# Operations

The web stack runs on one k3s host, on Oracle Always Free ([infra/oci](../infra/oci/README.md)) or Google Cloud ([infra/gcp](../infra/gcp/README.md)); workers run on Google Cloud (#162). Nothing is deployed since December 2026.

## Always Free limits relied on

From Oracle's Always Free page (checked 2026-12). A Free Tier account cannot create paid resources.

| Resource | Limit | VidStream |
|---|---|---|
| A1 compute | 1,500 OCPU hours and 9,000 GB hours a month: 2 OCPU, 12 GB | One host, 2 OCPU, 12 GB |
| Block volumes | 200 GB, boot included; 5 backups | Boot 50 GB, data 150 GB |
| Object Storage | 20 GB; 50,000 requests a month | Terraform state; 14 days of backups |
| VCNs | 2 | 1 |

Terraform refuses other values (`infra/oci/variables.tf`).

**Idle reclamation.** Oracle may reclaim an Always Free instance idle for 7 days: CPU (95th percentile), network and, on A1, memory all under 20 %. The running stack (k3s, Postgres, the JVMs) keeps memory above that; a host left without the stack is at risk.

## A fresh host

1. Create the host ([infra/oci](../infra/oci/README.md)); note `public_ip`.
2. DuckDNS: a name (e.g. `vidstream`) pointing at `public_ip`. Its subdomains resolve to it too: `s3.<name>.duckdns.org` and each dataset's `<dataset>.<name>.duckdns.org`.
3. Box app: add the redirect URI `https://<name>.duckdns.org/login/oauth2/code/box`.
4. On the host, as root, `/etc/vidstream/config.env`:

   ```sh
   VIDSTREAM_DOMAIN=<name>.duckdns.org
   S3_HOST=s3.<name>.duckdns.org
   ```

   and `/etc/vidstream/.env` (mode 600), with Box's client and new secrets:

   ```sh
   hex() { openssl rand -hex "$1"; }
   worker_token=$(hex 32) # For the GCP workers (#162): keep it there, not here.
   cat > /etc/vidstream/.env <<END
   BOX_CLIENT_ID=<id>
   BOX_CLIENT_SECRET=<secret>
   VIDSTREAM_TOKEN_KEY=$(openssl rand -base64 32)
   VIDSTREAM_LABELSTUDIO_KEY=$(hex 32)
   POSTGRES_PASSWORD=$(hex 16)
   VIDSTREAM_DB_PASSWORD=$(hex 16)
   GARAGE_RPC_SECRET=$(hex 32)
   GARAGE_ADMIN_TOKEN=$(hex 32)
   GARAGE_KEY_ID=GK$(hex 12)
   GARAGE_SECRET_KEY=$(hex 32)
   WORKER_TOKEN_GCP_SHA256=$(printf %s "$worker_token" | sha256sum | cut -d' ' -f1)
   BACKUP_URL=<upload URL>
   END
   chmod 600 /etc/vidstream/.env
   ```

   `<upload URL>`: [Backups](#backups). Keep a copy of `.env` in a password manager: a restore needs the same secrets (backups hold the databases, not them).

5. Deploy a release (#140).

## Releases

A tag `vX.Y.Z` on main runs `.github/workflows/release.yml`: check, both images built and pushed by digest, scanned (Trivy), tagged, a GitHub Release, then the deploy. Running the workflow by hand from a tag deploys it again, e.g. the rollback: `gh workflow run release.yml --ref vX.Y.Z -f tag=vX.Y.Z` (from main, the environment refuses it).

Once, on GitHub:

- Environment `production`, deployable from tags `v*` only (optionally with required reviewers), holding:
  - variable `DEPLOY_HOST`: `<name>.duckdns.org`;
  - variable `DEPLOY_KNOWN_HOSTS`: the host's key, from `ssh-keyscan -t ed25519 <host>` checked against the host's own `/etc/ssh/ssh_host_ed25519_key.pub`;
  - secret `DEPLOY_SSH_KEY`: the private key matching `deploy_ssh_public_key` (infra/oci).
- After the first release, make both packages (`vidstream`, `vidstream-label-studio`) public: k3s pulls without credentials.

## Backups

Each night at 03:30 (New York) the `backup` CronJob uploads one gzipped `pg_dumpall` (VidStream's database and every Label Studio's) to the bucket `vidstream-backups`, which deletes each after 14 days. Clips are not backed up: Box has the videos.

The CronJob uploads to a write-only pre-authenticated request: it cannot list, read or delete backups. Make one for a year; the URL shows only then: put it in `.env` as `BACKUP_URL`, then deploy again. Make a new one before it expires.

```sh
oci os preauth-request create --bucket-name vidstream-backups --name upload \
  --access-type AnyObjectWrite --time-expires "$(date -u -d '+1 year' +%Y-%m-%dT00:00:00Z)" \
  --query 'data."full-path"' --raw-output
```

```sh
kubectl -n vidstream create job --from=cronjob/backup backup-now   # one now
oci os object list --bucket-name vidstream-backups --query 'data[].name'
oci os bucket get --bucket-name vidstream-backups --fields approximateSize --query 'data."approximate-size"'
```

### Restore

Onto a host deployed with the same `.env` (a fresh one, or this one after a loss):

```sh
oci os object get --bucket-name vidstream-backups --name <dump>.sql.gz --file dump.sql.gz
kubectl -n vidstream scale deploy/web deploy/operator --replicas=0
kubectl -n vidstream exec postgres-0 -- psql -U postgres -c "DROP DATABASE vidstream"
gunzip -c dump.sql.gz | kubectl -n vidstream exec -i postgres-0 -- psql -q -U postgres -d postgres
kubectl -n vidstream scale deploy/web deploy/operator --replicas=1
```

"Already exists" errors for roles are expected. The web then recreates each dataset's `Dataset`, and the operator its Label Studio, with its database as dumped. Clips are not restored: tasks of videos not fully labeled stay, but their video no longer plays.

## Rotating secrets

Edit `/etc/vidstream/.env`, then deploy again.

- **GCP workers' token:** a new token's SHA-256 here, the token on the workers.
- **Box client secret:** from the Box app.
- **`VIDSTREAM_TOKEN_KEY`:** stored Box tokens no longer decrypt. Clear them in the same step, so every member signs in again:

  ```sh
  kubectl -n vidstream exec postgres-0 -- psql -U postgres -d vidstream -c \
    "UPDATE users SET refresh_token_enc = NULL, access_token_enc = NULL, access_expires_at = NULL"
  ```

- **Postgres passwords:** read only when the database is first created; changing one also needs `ALTER ROLE` in Postgres.

## Handing over the Box app

The Box app belongs to one person's Box account. Before that account ends, someone else:

1. Creates a Box app (OAuth 2.0, user authentication) with the redirect URI `https://<name>.duckdns.org/login/oauth2/code/box`. Downloads need its **write** scope; VidStream only reads.
2. Puts its client ID and secret in `/etc/vidstream/.env`, with the stored Box tokens cleared as for `VIDSTREAM_TOKEN_KEY` above: they belong to the old app.
3. Deploys again. Every member signs in once more; datasets and labels stay.
