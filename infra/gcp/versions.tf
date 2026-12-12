terraform {
  required_version = ">= 1.17"
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 8.12"
    }
  }
  # The same state bucket as infra/oci, its own key: backend.hcl as there.
  backend "oci" {
    bucket = "vidstream-tfstate"
    key    = "gcp/terraform.tfstate"
  }
}

# Credentials: gcloud's application default (README.md); none in the code.
provider "google" {
  project = var.project
  region  = var.region
}
