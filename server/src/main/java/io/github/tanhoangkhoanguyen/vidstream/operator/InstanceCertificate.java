package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.javaoperatorsdk.operator.processing.GroupVersionKind;

/** The certificate of Label Studio's host. */
class InstanceCertificate extends InstanceCustomResource {

  InstanceCertificate(Manifest manifest) {
    super(new GroupVersionKind("cert-manager.io", "v1", "Certificate"), manifest);
  }
}
