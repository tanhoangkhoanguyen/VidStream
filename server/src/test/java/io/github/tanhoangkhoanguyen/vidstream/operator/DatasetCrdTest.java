package io.github.tanhoangkhoanguyen.vidstream.operator;

import static org.assertj.core.api.Assertions.assertThat;

import io.fabric8.crdv2.generator.CRDGenerator;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class DatasetCrdTest {

  static final Path COMMITTED = Path.of("../deploy/base/operator/datasets.yaml");
  static final Path GENERATED = Path.of("build/crd");

  /** If this fails, copy the generated file (in build/crd) over the committed one. */
  @Test
  void theCommittedCrdIsTheClasssOwn() throws Exception {
    Files.createDirectories(GENERATED);
    new CRDGenerator()
        .inOutputDir(GENERATED.toFile())
        .forCRDVersions("v1")
        .customResourceClasses(Dataset.class)
        .generate();
    var generated = GENERATED.resolve("datasets.vidstream.tanhoangkhoanguyen.github.io-v1.yml");

    assertThat(Files.readString(COMMITTED))
        .as("generated: %s", generated)
        .isEqualTo(Files.readString(generated));
  }
}
