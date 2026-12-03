package io.github.tanhoangkhoanguyen.vidstream.auth;

/** Datasets' Label Studio, as the gate needs them. */
public interface GateInstances {

  /**
   * Marks it used now: it starts if stopped, and stays up for the idle time. Written in the
   * background, at most once a minute per dataset.
   */
  void markUsed(String dataset);

  /** It answers and its host has a certificate, as the operator last saw. From memory: cheap. */
  boolean ready(String dataset);
}
