# The Oracle host

Terraform for VidStream's web host on Oracle Always Free: one A1 (2 OCPU, 12 GB) with k3s, a data volume, a reserved IP. Workers run elsewhere (#162). Credentials come from `~/.oci/config`.

## Once

```sh
oci os bucket create --compartment-id <tenancy OCID> --name vidstream-tfstate --versioning Enabled
oci os ns get   # namespace for backend.hcl
```

`backend.hcl` (git-ignored):

```hcl
namespace = "<namespace>"
region    = "us-ashburn-1"
```

`terraform.tfvars` (git-ignored):

```hcl
region                = "us-ashburn-1"
tenancy_ocid          = "<tenancy OCID>"
admin_ssh_public_key  = "ssh-ed25519 ..."
deploy_ssh_public_key = "ssh-ed25519 ..." # CI's (#140); its private key goes only to GitHub
```

## Apply

```sh
terraform init -backend-config=backend.hcl
terraform apply
```

"Out of host capacity": A1 is short in that availability domain; set `availability_domain = 2` (or 3) and apply again.

## Replace the host

The data volume and the IP survive it; `terraform destroy` refuses to delete the volume.

```sh
terraform apply -replace=oci_core_instance.vidstream
```

cloud-init runs on the first boot only: a change to `../host/cloud-init.yaml` takes effect this way.
