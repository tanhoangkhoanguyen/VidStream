package io.github.tanhoangkhoanguyen.vidstream.operator;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.fabric8.kubernetes.api.model.HasMetadata;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

/**
 * An instance's resource as YAML (resources/operator/), its {@code ${…}} placeholders filled: the
 * configuration's once, then the dataset's ({@code name}, {@code dataset}).
 */
final class Manifest {

  private final String template;

  Manifest(String file, Map<String, String> config) {
    try (var in = Manifest.class.getResourceAsStream("/operator/" + file)) {
      if (in == null) throw new IllegalArgumentException("No manifest " + file);
      this.template = fill(new String(in.readAllBytes(), UTF_8), config);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  <R extends HasMetadata> R desired(Class<R> type, Dataset dataset, Context<Dataset> context) {
    var name = dataset.getMetadata().getName();
    var yaml = fill(template, Map.of("name", Dataset.instanceName(name), "dataset", name));
    var resource = context.getClient().getKubernetesSerialization().unmarshal(yaml, type);
    resource.getMetadata().setNamespace(dataset.getMetadata().getNamespace());
    return resource;
  }

  private static String fill(String text, Map<String, String> values) {
    for (var e : values.entrySet()) text = text.replace("${" + e.getKey() + "}", e.getValue());
    return text;
  }
}
