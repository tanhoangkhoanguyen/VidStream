# The workers' identity: it reads their token and writes logs, nothing else.
resource "google_service_account" "worker" {
  account_id   = "vidstream-worker"
  display_name = "VidStream worker"
}

# The token (#153) is added by hand (docs/ops.md): its value is never in the state.
resource "google_secret_manager_secret" "token" {
  secret_id = "vidstream-worker-token"
  replication {
    auto {}
  }
}

resource "google_secret_manager_secret_iam_member" "worker" {
  secret_id = google_secret_manager_secret.token.id
  role      = "roles/secretmanager.secretAccessor"
  member    = google_service_account.worker.member
}

resource "google_project_iam_member" "worker_logs" {
  project = var.project
  role    = "roles/logging.logWriter"
  member  = google_service_account.worker.member
}
