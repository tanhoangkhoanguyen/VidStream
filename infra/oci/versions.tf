terraform {
  required_version = ">= 1.17"
  required_providers {
    oci = {
      source  = "oracle/oci"
      version = "~> 9.15"
    }
  }
  # State in Object Storage, locked while in use. The bucket is made once by hand (README.md);
  # namespace and region come from backend.hcl.
  backend "oci" {
    bucket = "vidstream-tfstate"
    key    = "oci/terraform.tfstate"
  }
}

# Credentials from ~/.oci/config: none in the code or the state's inputs.
provider "oci" {
  config_file_profile = var.oci_profile
  region              = var.region
}
