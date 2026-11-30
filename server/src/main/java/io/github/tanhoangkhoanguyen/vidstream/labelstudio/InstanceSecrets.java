package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.github.tanhoangkhoanguyen.vidstream.auth.GateSecrets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The secrets of each dataset's Label Studio, derived from one key: nothing to configure per
 * dataset. The web node uses them; the operator gives them to the instance. By hand:
 *
 * <pre>
 * printf %s "token:$dataset" | openssl dgst -sha256 -hmac "$VIDSTREAM_LABELSTUDIO_KEY"
 * </pre>
 *
 * A new key means new secrets everywhere: Label Studio, Garage and Postgres.
 */
@Component
@Profile({"web", "operator"})
public final class InstanceSecrets implements GateSecrets {

  private final SecretKeySpec key;

  @Autowired
  InstanceSecrets(LabelStudioProperties props) {
    this(props.key());
  }

  /**
   * @param key e.g. {@code openssl rand -hex 32}
   */
  public InstanceSecrets(String key) {
    if (key == null || key.length() < 32)
      throw new IllegalArgumentException("vidstream.label-studio.key must have 32+ characters");
    this.key = new SecretKeySpec(key.getBytes(UTF_8), "HmacSHA256");
  }

  /** The admin's API token; Label Studio stores at most 40 characters. */
  public String apiToken(String dataset) {
    return hmac("token", dataset).substring(0, 40);
  }

  /** Garage's key ID format: GK and 24 hex digits. */
  public String s3KeyId(String dataset) {
    return "GK" + hmac("s3-id", dataset).substring(0, 24);
  }

  public String s3Secret(String dataset) {
    return hmac("s3-secret", dataset);
  }

  /** Sent by Label Studio with each webhook: it tells which instance it came from. */
  public String webhookSecret(String dataset) {
    return hmac("webhook", dataset);
  }

  /** The instance's Postgres role. */
  public String dbPassword(String dataset) {
    return hmac("db", dataset);
  }

  /** Django's {@code SECRET_KEY}: it signs the instance's sessions. */
  public String djangoSecretKey(String dataset) {
    return hmac("django", dataset);
  }

  /** Sent by the gate with its user (vidstream_auth.py): only the gate's user is trusted. */
  @Override
  public String gateSecret(String dataset) {
    return hmac("gate", dataset);
  }

  /** Hex HMAC-SHA256 of {@code <purpose>:<dataset>}. */
  private String hmac(String purpose, String dataset) {
    try {
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(key);
      return HexFormat.of().formatHex(mac.doFinal((purpose + ":" + dataset).getBytes(UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e); // Every JDK has HmacSHA256.
    }
  }
}
