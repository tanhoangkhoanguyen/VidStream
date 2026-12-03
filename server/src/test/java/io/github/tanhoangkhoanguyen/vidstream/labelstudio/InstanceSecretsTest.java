package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class InstanceSecretsTest {

  final InstanceSecrets secrets =
      new InstanceSecrets("test-master-key-0123456789abcdef0123456789abcdef");

  /** The same as the deploy's openssl gives (printf %s "token:music-2026" | openssl dgst ...). */
  @Test
  void matchesOpenssl() {
    assertThat(secrets.apiToken("music-2026"))
        .isEqualTo("b355dc0bca7d8d187f5408333daec5fb2bf96dc6");
    assertThat(secrets.s3KeyId("music-2026")).isEqualTo("GK54d060c949e2a6dc633baba8");
    assertThat(secrets.s3Secret("music-2026"))
        .isEqualTo("06dd8ab37cbb740bf0ad3ffeda8dc9b5811cb110fbf7d849fff5bc152f97ce35");
    assertThat(secrets.webhookSecret("music-2026"))
        .isEqualTo("bb8a525015a9310580f01ace79f489fa6bff0df36c2b6382b5bb0446acbbd1c8");
    assertThat(secrets.gateSecret("music-2026"))
        .isEqualTo("a51e704c01a68e381344c8215a377b499cf013874b06711163213739d559e8a4");
    assertThat(secrets.dbPassword("music-2026"))
        .isEqualTo("0c6ac2bfd427f1959013212e7e684b6031c20f525019235aacf9504258bdf486");
    assertThat(secrets.djangoSecretKey("music-2026"))
        .isEqualTo("5dfe2d1ea490e3342d85f0efa9e721ceef91a2eefe7fcf259e9ffafee70dc77f");
  }

  @Test
  void eachDatasetHasItsOwn() {
    assertThat(secrets.apiToken("a")).isNotEqualTo(secrets.apiToken("b"));
  }

  @Test
  void rejectsAShortKey() {
    assertThatIllegalArgumentException().isThrownBy(() -> new InstanceSecrets("short"));
  }
}
