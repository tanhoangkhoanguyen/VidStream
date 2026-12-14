data "google_compute_image" "cos" {
  family  = "cos-stable"
  project = "cos-cloud"
}

resource "google_compute_instance_template" "worker" {
  name_prefix  = "vidstream-worker-"
  machine_type = var.machine_type
  # Spot: a fraction of the price; preempted with 30 s notice, then stopped (a group's Spot VMs
  # cannot be deleted instead) and started again by the group. A preempted worker's job is
  # released, or redone once its lease expires.
  scheduling {
    provisioning_model          = "SPOT"
    preemptible                 = true
    automatic_restart           = false
    instance_termination_action = "STOP"
  }
  disk {
    source_image = data.google_compute_image.cos.self_link
    disk_type    = "pd-balanced"
    disk_size_gb = 50
    boot         = true
    auto_delete  = true
  }
  # An ephemeral public IP, only to call out (network.tf lets nothing in).
  network_interface {
    subnetwork = google_compute_subnetwork.workers.id
    access_config {
      network_tier = "STANDARD"
    }
  }
  service_account {
    email  = google_service_account.worker.email
    scopes = ["cloud-platform"] # Its roles (identity.tf) are the limit.
  }
  metadata = {
    startup-script = templatefile("${path.module}/worker-startup.sh", {
      secret = google_secret_manager_secret.token.id
      server = var.server
      slots  = var.slots
      image  = var.image
    })
    shutdown-script        = "docker stop worker"
    google-logging-enabled = "true"
  }
  lifecycle {
    create_before_destroy = true
  }
}

# Spread over the region's zones: Spot capacity differs per zone.
resource "google_compute_region_instance_group_manager" "workers" {
  name               = "vidstream-workers"
  base_instance_name = "vidstream-worker"
  region             = var.region
  target_size        = var.workers
  version {
    instance_template = google_compute_instance_template.worker.id
  }
  # A new template replaces them all at once: no surge, so never above the vCPU quota.
  update_policy {
    type                  = "PROACTIVE"
    minimal_action        = "REPLACE"
    max_surge_fixed       = 0
    max_unavailable_fixed = 3
  }
}
