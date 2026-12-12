# The GCP workers

Terraform for VidStream's workers on GCP: a regional group of Spot VMs in project `vidstream-workers`, each running the server image as a worker against the Oracle host. Credentials: gcloud's application default (`gcloud auth application-default login`). Everything lives in that project: deleting it leaves nothing billable.

## Once

`backend.hcl`: as `infra/oci`'s (the state shares its bucket).

`terraform.tfvars` (git-ignored):

```hcl
project = "vidstream-workers"
server  = "https://<name>.duckdns.org"
image   = "ghcr.io/tanhoangkhoanguyen/vidstream@sha256:..." # the release's, from its notes
```

The token: its SHA-256 is `WORKER_TOKEN_GCP_SHA256` on the host (docs/ops.md). After the first `apply`, which makes the secret:

```sh
printf %s "<token>" | gcloud secrets versions add vidstream-worker-token --data-file=-
```

## Apply

```sh
terraform init -backend-config=backend.hcl
terraform apply                  # workers = 1 by default
terraform apply -var workers=3   # more; 0 stops them all
```

A new release: set `image` and apply; every VM is replaced. A new token: add a version, then replace the VMs (they read it at boot):

```sh
gcloud compute instance-groups managed rolling-action replace vidstream-workers --region us-east4 --max-surge 0 --max-unavailable 3
```

Logs: Logs Explorer, resource "VM Instance".

## When done

```sh
gcloud projects delete vidstream-workers
```
