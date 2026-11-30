package io.github.tanhoangkhoanguyen.vidstream.storage;

import io.github.tanhoangkhoanguyen.vidstream.http.Http;
import java.util.List;
import java.util.Map;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Sets Garage up through its admin API (docs/spikes/k3s.md): at web startup the node's role and the
 * server's key, then each dataset's bucket and read key. Reruns change nothing.
 */
@Component
@Profile("web")
public class GarageAdmin implements ApplicationRunner {

  private record Layout(long version, List<Object> roles) {}

  private record Node(String id) {}

  private record Status(List<Node> nodes) {}

  private record Bucket(String id) {}

  private final RestClient http;
  private final S3Properties props;

  GarageAdmin(RestClient.Builder builder, S3Properties props) {
    this.http =
        builder
            .baseUrl(props.adminEndpoint())
            .defaultHeaders(h -> h.setBearerAuth(props.adminToken()))
            .requestFactory(Http.requestFactory())
            .build();
    this.props = props;
  }

  @Override
  public void run(ApplicationArguments args) {
    layOut();
    importKey(props.accessKey(), props.secretKey(), "vidstream");
  }

  /**
   * Creates the bucket unless it exists, under a global alias: any key finds it by name (S3's
   * CreateBucket names it for its own key only). The server's key reads and writes it.
   */
  public void ensureBucket(String bucket) {
    try {
      post("/v2/CreateBucket", Map.of("globalAlias", bucket));
    } catch (HttpClientErrorException.Conflict e) {
      // Created at an earlier try.
    }
    allow(bucket, props.accessKey(), true);
  }

  /** Gives the single node its role once: key and bucket calls fail until then. */
  void layOut() {
    var layout = http.get().uri("/v2/GetClusterLayout").retrieve().body(Layout.class);
    if (!layout.roles().isEmpty()) return;
    var node = http.get().uri("/v2/GetClusterStatus").retrieve().body(Status.class).nodes().get(0);
    var role =
        Map.of(
            "id",
            node.id(),
            "zone",
            "dc1",
            "capacity",
            props.capacity().toBytes(),
            "tags",
            List.of());
    post("/v2/UpdateClusterLayout", Map.of("roles", List.of(role)));
    post("/v2/ApplyClusterLayout", Map.of("version", layout.version() + 1));
  }

  /** Unless it exists: Garage never takes a key ID twice. */
  void importKey(String id, String secret, String name) {
    try {
      post("/v2/ImportKey", Map.of("accessKeyId", id, "secretAccessKey", secret, "name", name));
    } catch (HttpClientErrorException.Conflict e) {
      // Imported at an earlier start.
    }
  }

  /** Lets a key read one bucket, which must exist. The key is imported if new. */
  public void allowRead(String bucket, String keyId, String secret) {
    importKey(keyId, secret, bucket + "-read");
    allow(bucket, keyId, false);
  }

  private void allow(String bucket, String keyId, boolean write) {
    var id =
        http.get()
            .uri("/v2/GetBucketInfo?globalAlias={bucket}", bucket)
            .retrieve()
            .body(Bucket.class)
            .id();
    var permissions = Map.of("read", true, "write", write, "owner", false);
    post(
        "/v2/AllowBucketKey",
        Map.of("bucketId", id, "accessKeyId", keyId, "permissions", permissions));
  }

  private void post(String path, Object body) {
    http.post().uri(path).body(body).retrieve().toBodilessEntity();
  }
}
