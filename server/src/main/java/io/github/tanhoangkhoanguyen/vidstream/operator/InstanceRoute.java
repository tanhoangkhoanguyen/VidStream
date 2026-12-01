package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.javaoperatorsdk.operator.processing.GroupVersionKind;

/** Label Studio's route through Traefik, behind the gate. */
class InstanceRoute extends InstanceCustomResource {

  InstanceRoute(Manifest manifest) {
    super(new GroupVersionKind("traefik.io", "v1alpha1", "IngressRoute"), manifest);
  }
}
