package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

/** Brings up datasets' Label Studio: the dataset operator runs each one. */
public interface Instances {

  /** Idempotent; the instance answers later (a first start takes minutes). */
  void request(String dataset);
}
