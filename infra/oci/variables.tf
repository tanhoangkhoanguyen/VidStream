variable "oci_profile" {
  description = "Profile in ~/.oci/config."
  type        = string
  default     = "DEFAULT"
}

variable "region" {
  description = "The tenancy's home region: Always Free resources exist only there."
  type        = string
}

variable "tenancy_ocid" {
  description = "Everything goes in the root compartment."
  type        = string
}

variable "admin_ssh_public_key" {
  description = "The dev's key, for the ubuntu user."
  type        = string
}

variable "deploy_ssh_public_key" {
  description = "CI's key, for the deploy user: it runs only the deploy command (#140)."
  type        = string
}

# Always Free (docs/ops.md): A1 up to 2 OCPU and 12 GB; boot and block volumes up to 200 GB in all.
variable "ocpus" {
  type    = number
  default = 2
  validation {
    condition     = var.ocpus >= 1 && var.ocpus <= 2
    error_message = "Always Free A1: 1 to 2 OCPUs."
  }
}

variable "memory_gbs" {
  type    = number
  default = 12
  validation {
    condition     = var.memory_gbs >= 1 && var.memory_gbs <= 12
    error_message = "Always Free A1: at most 12 GB."
  }
}

variable "boot_volume_gbs" {
  type    = number
  default = 50
  validation {
    condition     = var.boot_volume_gbs >= 50
    error_message = "A boot volume is at least 50 GB."
  }
}

variable "data_volume_gbs" {
  description = "Postgres, Garage and Label Studio volumes: kept when the host is replaced."
  type        = number
  default     = 150
  validation {
    condition     = var.data_volume_gbs >= 50 && var.boot_volume_gbs + var.data_volume_gbs <= 200
    error_message = "Always Free: boot and data volumes up to 200 GB in all."
  }
}

variable "availability_domain" {
  description = "1 to 3: A1 capacity runs out per domain; try another on \"Out of host capacity\"."
  type        = number
  default     = 1
  validation {
    condition     = contains([1, 2, 3], var.availability_domain)
    error_message = "An availability domain is 1, 2 or 3."
  }
}
