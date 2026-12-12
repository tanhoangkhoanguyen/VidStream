variable "project" {
  description = "The GCP project the workers run in."
  type        = string
}

variable "region" {
  description = "Near the Oracle host (Ashburn, Virginia): clips upload there."
  type        = string
  default     = "us-east4"
}

variable "machine_type" {
  description = "Clipping is CPU-bound: 8 vCPUs per worker. T2D quota in us-east4: 24 vCPUs."
  type        = string
  default     = "t2d-standard-8"
}

variable "workers" {
  description = "Spot VMs in the group; 0 stops them all."
  type        = number
  default     = 1
  validation {
    condition     = var.workers >= 0 && var.workers <= 3
    error_message = "0 to 3 workers: 24 vCPUs of T2D quota."
  }
}

variable "server" {
  description = "The web node workers claim jobs from, e.g. https://<name>.duckdns.org."
  type        = string
  validation {
    condition     = startswith(var.server, "https://")
    error_message = "Workers reach the server over HTTPS only."
  }
}

variable "image" {
  description = "The release's server image by digest: ghcr.io/tanhoangkhoanguyen/vidstream@sha256:..."
  type        = string
  validation {
    condition     = can(regex("@sha256:[0-9a-f]{64}$", var.image))
    error_message = "An image by digest: exactly what was released."
  }
}

variable "slots" {
  description = "Jobs at once per worker: on 8 vCPUs, more than 2 clip no faster (docs/benchmarks.md)."
  type        = number
  default     = 2
  validation {
    condition     = var.slots >= 1
    error_message = "At least 1 slot."
  }
}
