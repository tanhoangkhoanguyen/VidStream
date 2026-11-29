package io.github.tanhoangkhoanguyen.vidstream.dataset;

/** A dataset not created, for a reason the user can act on: the message says it. */
public class DatasetRefusedException extends RuntimeException {

  DatasetRefusedException(String message) {
    super(message);
  }
}
