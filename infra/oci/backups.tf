# Nightly database dumps (#141), uploaded to a write-only pre-authenticated request made by hand
# (docs/ops.md): no secret in the state. Within the 20 GB Always Free.
data "oci_objectstorage_namespace" "vidstream" {
  compartment_id = var.tenancy_ocid
}

resource "oci_objectstorage_bucket" "backups" {
  compartment_id = var.tenancy_ocid
  namespace      = data.oci_objectstorage_namespace.vidstream.namespace
  name           = "vidstream-backups"
  access_type    = "NoPublicAccess"
}

# Lifecycle rules run as Object Storage itself, which needs leave to delete: this bucket's only.
resource "oci_identity_policy" "backups_lifecycle" {
  compartment_id = var.tenancy_ocid
  name           = "vidstream-backups-lifecycle"
  description    = "Object Storage deletes old VidStream backups"
  statements = [
    "Allow service objectstorage-${var.region} to manage object-family in tenancy where target.bucket.name = '${oci_objectstorage_bucket.backups.name}'",
  ]
}

resource "oci_objectstorage_object_lifecycle_policy" "backups" {
  namespace = data.oci_objectstorage_namespace.vidstream.namespace
  bucket    = oci_objectstorage_bucket.backups.name
  rules {
    name        = "keep-14-days"
    action      = "DELETE"
    target      = "objects"
    is_enabled  = true
    time_amount = 14
    time_unit   = "DAYS"
  }
  depends_on = [oci_identity_policy.backups_lifecycle]
}
