package io.github.tanhoangkhoanguyen.vidstream.auth;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What no member may do in Label Studio, where every user may do anything: delete others' work, or
 * cut VidStream off from clips (storage) and labels (webhooks). Matched as Label Studio reads the
 * request: path and query decoded, any method's case. The web node's own calls skip the gate.
 */
final class GateRefusals {

  // A project, all its tasks, one task.
  private static final Pattern DELETED =
      Pattern.compile("/api/(projects/\\d+(/tasks)?|tasks/\\d+)/?");
  private static final Pattern WIRING = Pattern.compile("/api/(storages|webhooks)(/.*)?");
  private static final Pattern ACTIONS = Pattern.compile("/api/dm/actions/?");
  private static final Set<String> DELETING_ACTIONS =
      Set.of("delete_tasks", "delete_tasks_annotations");
  private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS");

  private GateRefusals() {}

  /** The proxy's {@code X-Forwarded-Method} and {@code X-Forwarded-Uri}; unreadable is refused. */
  static boolean refused(String method, String uri) {
    if (method == null) return false;
    var verb = method.toUpperCase(Locale.ROOT);
    if (READS.contains(verb)) return false;
    if (uri == null) return true;
    URI parsed;
    try {
      parsed = new URI(uri);
    } catch (URISyntaxException e) {
      return true;
    }
    var path = parsed.getPath();
    if (path == null || WIRING.matcher(path).matches()) return true;
    return switch (verb) {
      case "DELETE" -> DELETED.matcher(path).matches();
      case "POST" -> ACTIONS.matcher(path).matches() && deletes(parsed.getRawQuery());
      default -> false;
    };
  }

  // Label Studio takes the action from ?id=.
  private static boolean deletes(String query) {
    return query != null
        && Arrays.stream(query.split("&"))
            .map(pair -> URLDecoder.decode(pair, UTF_8))
            .anyMatch(
                pair -> pair.startsWith("id=") && DELETING_ACTIONS.contains(pair.substring(3)));
  }
}
