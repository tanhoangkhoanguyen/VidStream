package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.Instances;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The web node's side: a {@link Dataset} per dataset, applied server-side. Unchanged, it is not
 * written again; the operator's status stays. Its use is applied by another field manager: an apply
 * without {@code activeAt} by the same one would remove it.
 */
@Component
@Profile("web")
public class InstanceRequests implements Instances {

  private static final Logger log = LoggerFactory.getLogger(InstanceRequests.class);

  static final Duration MARK_EVERY = Duration.ofMinutes(1);

  private final KubernetesClient client;
  private final Map<String, Instant> marked = new ConcurrentHashMap<>();

  public InstanceRequests(KubernetesClient client) {
    this.client = client;
  }

  @Override
  public void request(String dataset) {
    apply(dataset, null, "vidstream-web");
  }

  @Override
  public void markUsed(String dataset) {
    var now = Instant.now();
    // The caller whose time is stored writes; the others within the minute return.
    var stored =
        marked.compute(
            dataset, (d, last) -> last != null && now.isBefore(last.plus(MARK_EVERY)) ? last : now);
    if (stored != now) return;
    Thread.ofVirtual()
        .name("dataset-activity")
        .start(() -> {
          try {
            apply(dataset, new Dataset.Spec(now), "vidstream-web-activity");
          } catch (RuntimeException e) {
            marked.remove(dataset, now); // The next use tries again.
            log.warn("Dataset {}: marking it used failed", dataset, e);
          }
        });
  }

  private void apply(String dataset, Dataset.Spec spec, String manager) {
    var resource = new Dataset();
    resource.setMetadata(new ObjectMetaBuilder().withName(dataset).build());
    resource.setSpec(spec);
    // Forced: the web node owns these fields, even after a hand edit (kubectl edit).
    client.resource(resource).fieldManager(manager).forceConflicts().serverSideApply();
  }
}
