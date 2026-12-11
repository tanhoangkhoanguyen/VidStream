# Workers only call out (GHCR, the Oracle host): a network of their own, with no ingress rule, so
# nothing reaches them; egress is open by default.
resource "google_compute_network" "workers" {
  name                    = "vidstream-workers"
  auto_create_subnetworks = false
}

resource "google_compute_subnetwork" "workers" {
  name          = "vidstream-workers"
  network       = google_compute_network.workers.id
  ip_cidr_range = "10.10.0.0/24"
}
