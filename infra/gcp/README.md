# VidStream on GCP

Terraform for project `vidstream-workers`: the workers, a regional group of Spot VMs running the server image as workers; and, while Oracle has no A1 capacity (#181), the web host (`web.tf`), with the same first boot as Oracle's (`../host`). Credentials: gcloud's application default (`gcloud auth application-default login`). Everything lives in that project: deleting it leaves nothing billable.

## Once

`backend.hcl`: as `infra/oci`'s (the state shares its bucket).

`terraform.tfvars` (git-ignored):

```hcl
project               = "vidstream-workers"
admin_ssh_public_key  = "ssh-ed25519 ..."
deploy_ssh_public_key = "ssh-ed25519 ..." # CI's (#140)
# Once there is a release:
server  = "https://<name>.duckdns.org"
image   = "ghcr.io/tanhoangkhoanguyen/vidstream@sha256:..." # the release's, from its notes
workers = 1
```

The token: its SHA-256 is `WORKER_TOKEN_GCP_SHA256` on the host (docs/ops.md). After the first `apply`, which makes the secret:

```sh
printf %s "<token>" | gcloud secrets versions add vidstream-worker-token --data-file=-
```

## Apply

In this order: the web host (no workers yet), DuckDNS → `web_ip`, the host's `/etc/vidstream/*.env` and the first release (docs/ops.md), then the workers.

```sh
terraform init -backend-config=backend.hcl
terraform apply                  # the web host; workers = 0
terraform apply -var workers=3   # with server and image set; 0 stops them all
```

A new release: set `image` and apply; every VM is replaced. A new token: add a version, then replace the VMs (they read it at boot):

```sh
gcloud compute instance-groups managed rolling-action replace vidstream-workers --region us-east4 --max-surge 0 --max-unavailable 3
```

Logs: Logs Explorer, resource "VM Instance".

## To Oracle, later

Create the Oracle host (infra/oci), restore the latest backup onto it (docs/ops.md, Restore), point DuckDNS at it and update `DEPLOY_KNOWN_HOSTS` (its host key), then delete the GCP project.

## When done

```sh
gcloud projects delete vidstream-workers
```
