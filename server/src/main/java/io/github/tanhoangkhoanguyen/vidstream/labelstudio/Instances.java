package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import java.time.Duration;

/** Brings up datasets' Label Studio: the dataset operator runs each one. */
public interface Instances {

  /** Idempotent; the instance answers later (a first start takes minutes). */
  void request(String dataset);

  /**
   * Marks it used now: it starts if stopped, and stays up for the idle time. Written in the
   * background, at most once a minute per dataset.
   */
  void markUsed(String dataset);

  /** It answers and its host has a certificate, as the operator last saw. From memory: cheap. */
  boolean ready(String dataset);

  /** Waits until {@link #ready}, at most the timeout; false if it is not. */
  boolean awaitReady(String dataset, Duration timeout);
}
