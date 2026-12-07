# One public subnet. Free Tier allows 2 VCNs: this is one.
resource "oci_core_vcn" "vidstream" {
  compartment_id = var.tenancy_ocid
  display_name   = "vidstream"
  cidr_blocks    = ["10.0.0.0/16"] # Apart from k3s's 10.42/16 (pods) and 10.43/16 (Services).
  dns_label      = "vidstream"
}

resource "oci_core_internet_gateway" "vidstream" {
  compartment_id = var.tenancy_ocid
  vcn_id         = oci_core_vcn.vidstream.id
  display_name   = "vidstream"
}

resource "oci_core_route_table" "public" {
  compartment_id = var.tenancy_ocid
  vcn_id         = oci_core_vcn.vidstream.id
  display_name   = "public"
  route_rules {
    destination       = "0.0.0.0/0"
    network_entity_id = oci_core_internet_gateway.vidstream.id
  }
}

# 22 for the dev and CI's deploy (key only), 80 and 443 for Traefik (Let's Encrypt HTTP-01 on 80).
resource "oci_core_security_list" "public" {
  compartment_id = var.tenancy_ocid
  vcn_id         = oci_core_vcn.vidstream.id
  display_name   = "public"
  egress_security_rules {
    destination = "0.0.0.0/0"
    protocol    = "all"
  }
  dynamic "ingress_security_rules" {
    for_each = [22, 80, 443]
    content {
      source   = "0.0.0.0/0"
      protocol = "6" # TCP
      tcp_options {
        min = ingress_security_rules.value
        max = ingress_security_rules.value
      }
    }
  }
  # Path MTU discovery.
  ingress_security_rules {
    source   = "0.0.0.0/0"
    protocol = "1" # ICMP
    icmp_options {
      type = 3
      code = 4
    }
  }
}

resource "oci_core_subnet" "public" {
  compartment_id    = var.tenancy_ocid
  vcn_id            = oci_core_vcn.vidstream.id
  display_name      = "public"
  cidr_block        = "10.0.0.0/24"
  dns_label         = "public"
  route_table_id    = oci_core_route_table.public.id
  security_list_ids = [oci_core_security_list.public.id]
}
