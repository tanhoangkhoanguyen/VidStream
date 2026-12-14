locals {
  ad = data.oci_identity_availability_domains.all.availability_domains[var.availability_domain - 1].name
}

data "oci_identity_availability_domains" "all" {
  compartment_id = var.tenancy_ocid
}

# The newest Ubuntu 24.04 for A1 at creation; a later one does not replace the host (ignore_changes).
data "oci_core_images" "ubuntu" {
  compartment_id           = var.tenancy_ocid
  operating_system         = "Canonical Ubuntu"
  operating_system_version = "24.04"
  shape                    = "VM.Standard.A1.Flex"
  sort_by                  = "TIMECREATED"
  sort_order               = "DESC"
}

resource "oci_core_instance" "vidstream" {
  compartment_id      = var.tenancy_ocid
  availability_domain = local.ad
  display_name        = "vidstream"
  shape               = "VM.Standard.A1.Flex"
  shape_config {
    ocpus         = var.ocpus
    memory_in_gbs = var.memory_gbs
  }
  source_details {
    source_type             = "image"
    source_id               = data.oci_core_images.ubuntu.images[0].id
    boot_volume_size_in_gbs = var.boot_volume_gbs
  }
  create_vnic_details {
    subnet_id        = oci_core_subnet.public.id
    assign_public_ip = false # The reserved one below.
  }
  metadata = {
    ssh_authorized_keys = var.admin_ssh_public_key
    user_data = base64encode(templatefile("${path.module}/../host/cloud-init.yaml", {
      data_device           = "/dev/oracleoci/oraclevdb"
      deploy_ssh_public_key = var.deploy_ssh_public_key
      deploy_script         = filebase64("${path.module}/../host/vidstream-deploy.sh")
      k3s_version           = "v1.37.3+k3s1"
    }))
  }
  lifecycle {
    ignore_changes = [source_details[0].source_id]
  }
}

# Survives the host: replace it with `terraform apply -replace=oci_core_instance.vidstream`.
# In the host's domain, once the host exists: a retry in another domain finds no volume to move.
resource "oci_core_volume" "data" {
  compartment_id      = var.tenancy_ocid
  availability_domain = oci_core_instance.vidstream.availability_domain
  display_name        = "vidstream-data"
  size_in_gbs         = var.data_volume_gbs
  lifecycle {
    prevent_destroy = true
  }
}

# Paravirtualized: the host sees it at a fixed path, with no iSCSI login.
resource "oci_core_volume_attachment" "data" {
  attachment_type = "paravirtualized"
  instance_id     = oci_core_instance.vidstream.id
  volume_id       = oci_core_volume.data.id
  device          = "/dev/oracleoci/oraclevdb"
}

# Kept across hosts, so DNS (#138) never changes.
data "oci_core_private_ips" "vidstream" {
  ip_address = oci_core_instance.vidstream.private_ip
  subnet_id  = oci_core_subnet.public.id
}

resource "oci_core_public_ip" "vidstream" {
  compartment_id = var.tenancy_ocid
  display_name   = "vidstream"
  lifetime       = "RESERVED"
  private_ip_id  = data.oci_core_private_ips.vidstream.private_ips[0].id
}

output "public_ip" {
  value = oci_core_public_ip.vidstream.ip_address
}
