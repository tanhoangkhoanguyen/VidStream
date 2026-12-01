package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import io.github.tanhoangkhoanguyen.vidstream.auth.GateInstances;
import java.time.Duration;

/** Brings up datasets' Label Studio: the dataset operator runs each one. */
public interface Instances extends GateInstances {

  /** Idempotent; the instance answers later (a first start takes minutes). */
  void request(String dataset);

  /** Waits until {@link #ready}, at most the timeout; false if it is not. */
  boolean awaitReady(String dataset, Duration timeout);
}
