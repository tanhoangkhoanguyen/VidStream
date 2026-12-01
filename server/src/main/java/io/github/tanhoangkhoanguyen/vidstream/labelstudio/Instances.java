package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

/** Brings up datasets' Label Studio: the dataset operator runs each one. */
public interface Instances {

  /** Idempotent; the instance answers later (a first start takes minutes). */
  void request(String dataset);

  /**
   * Marks it used now: it starts if stopped, and stays up for the idle time. Written in the
   * background, at most once a minute per dataset.
   */
  void markUsed(String dataset);
}
