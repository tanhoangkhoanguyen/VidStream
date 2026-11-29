package io.github.tanhoangkhoanguyen.vidstream.auth;

import io.github.tanhoangkhoanguyen.vidstream.config.VidStreamProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The proxy's forward auth for {@code <dataset>.<domain>}: 200 lets the request into that dataset's
 * Label Studio, 401 blocks it. Session only, no Box call: it runs on every request. A 200 names the
 * user, whom Label Studio signs in (docs/spikes/label-studio/sso.md), with the instance's secret:
 * the proxy holds none (docs/spikes/k3s.md).
 */
@RestController
@Profile("web")
class GateController {

  static final String PATH = "/internal/gate";

  /** The member's Box login, an email: their Label Studio account. */
  static final String USER_HEADER = "X-Vidstream-User";

  static final String SECRET_HEADER = "X-Vidstream-Gate";

  private final String suffix;
  private final GateSecrets secrets;

  GateController(VidStreamProperties props, GateSecrets secrets) {
    this.secrets = secrets;
    this.suffix =
        "."
            + Objects.requireNonNull(props.domain(), "vidstream.domain is not set")
                .toLowerCase(Locale.ROOT);
  }

  // The host is the proxy's X-Forwarded-Host (Tomcat trusts it from private addresses only).
  @GetMapping(PATH)
  ResponseEntity<Void> gate(HttpServletRequest request, Authentication auth) {
    var host = request.getServerName().toLowerCase(Locale.ROOT);
    if (auth == null || !host.endsWith(suffix)) return status(false);
    var dataset = host.substring(0, host.length() - suffix.length());
    if (!DatasetAuthorities.names(auth).contains(dataset)) return status(false);
    var login = auth.getPrincipal() instanceof OAuth2User user ? user.getAttribute("login") : null;
    if (!(login instanceof String email) || email.isBlank()) return status(false);
    return ResponseEntity.ok()
        .header(USER_HEADER, email)
        .header(SECRET_HEADER, secrets.gateSecret(dataset))
        .build();
  }

  private static ResponseEntity<Void> status(boolean allowed) {
    return ResponseEntity.status(allowed ? HttpStatus.OK : HttpStatus.UNAUTHORIZED).build();
  }
}
