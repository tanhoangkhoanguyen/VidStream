# The web stack's host on GCP, as infra/oci's on Oracle: the same first boot (../host), a data disk
# and an IP that outlive the VM. Not Spot: the web must not be preempted.
data "google_compute_image" "ubuntu" {
  family  = "ubuntu-2404-lts-amd64"
  project = "ubuntu-os-cloud"
}

resource "google_compute_address" "web" {
  name         = "vidstream-web"
  network_tier = "STANDARD"
}

# Postgres, Garage and Label Studio volumes: kept when the VM is replaced.
resource "google_compute_disk" "data" {
  name = "vidstream-data"
  zone = var.web_zone
  type = "pd-balanced"
  size = 100
  lifecycle {
    prevent_destroy = true
  }
}

resource "google_compute_instance" "web" {
  name                      = "vidstream-web"
  zone                      = var.web_zone
  machine_type              = var.web_machine_type
  tags                      = ["web"]
  allow_stopping_for_update = true
  boot_disk {
    initialize_params {
      image = data.google_compute_image.ubuntu.self_link
      type  = "pd-balanced"
      size  = 30
    }
  }
  attached_disk {
    source      = google_compute_disk.data.id
    device_name = "data" # /dev/disk/by-id/google-data
  }
  network_interface {
    subnetwork = google_compute_subnetwork.workers.id
    access_config {
      nat_ip       = google_compute_address.web.address
      network_tier = "STANDARD"
    }
  }
  metadata = {
    ssh-keys               = "ubuntu:${var.admin_ssh_public_key}"
    block-project-ssh-keys = "true"
    user-data = templatefile("${path.module}/../host/cloud-init.yaml", {
      data_device           = "/dev/disk/by-id/google-data"
      deploy_ssh_public_key = var.deploy_ssh_public_key
      deploy_script         = filebase64("${path.module}/../host/vidstream-deploy.sh")
      k3s_version           = "v1.37.3+k3s1"
    })
  }
  # A newer image does not replace the host.
  lifecycle {
    ignore_changes = [boot_disk[0].initialize_params[0].image]
  }
}

# 22 for the dev and CI's deploy (key only), 80 and 443 for Traefik: the web host only. Workers
# still accept nothing.
resource "google_compute_firewall" "web" {
  name          = "vidstream-web"
  network       = google_compute_network.workers.id
  source_ranges = ["0.0.0.0/0"]
  target_tags   = ["web"]
  allow {
    protocol = "tcp"
    ports    = ["22", "80", "443"]
  }
}

output "web_ip" {
  value = google_compute_address.web.address
}
