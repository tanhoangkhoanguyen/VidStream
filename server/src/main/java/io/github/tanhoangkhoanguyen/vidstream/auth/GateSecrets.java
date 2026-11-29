package io.github.tanhoangkhoanguyen.vidstream.auth;

/** What a dataset's Label Studio expects from the gate before it trusts the gate's user. */
public interface GateSecrets {

  String gateSecret(String dataset);
}
