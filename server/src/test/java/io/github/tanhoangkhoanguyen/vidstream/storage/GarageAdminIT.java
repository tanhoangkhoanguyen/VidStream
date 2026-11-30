package io.github.tanhoangkhoanguyen.vidstream.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.S3Exception;

class GarageAdminIT {

  static final GarageContainer GARAGE = new GarageContainer();

  @BeforeAll
  static void start() {
    GARAGE.start();
  }

  @AfterAll
  static void stop() {
    GARAGE.stop();
  }

  @Test
  void aNewGarageTakesTheServerKeyThenBucketsEveryKeyFindsByName() throws Exception {
    var props =
        new S3Properties(
            GARAGE.endpoint(),
            null,
            "garage",
            "GK" + "1".repeat(24),
            "2".repeat(64),
            DataSize.ofGigabytes(1),
            GARAGE.adminEndpoint(),
            GarageContainer.ADMIN_TOKEN);
    var admin = new GarageAdmin(RestClient.builder(), props);

    admin.run(null);
    admin.run(null); // A restart.
    admin.ensureBucket("clips-a");
    admin.ensureBucket("clips-a"); // A retried creation.

    // A global alias, not one for the server's key only.
    assertThat(GARAGE.execInContainer("/garage", "bucket", "info", "clips-a").getExitCode())
        .isZero();
    try (var s3 = ClipStore.client(props)) {
      s3.putObject(b -> b.bucket("clips-a").key("1/a.mp4"), RequestBody.fromBytes(new byte[] {1}));
      assertThat(s3.getObjectAsBytes(b -> b.bucket("clips-a").key("1/a.mp4")).asByteArray())
          .containsExactly(1);
    }

    var reader = "GK" + "3".repeat(24);
    admin.allowRead("clips-a", reader, "4".repeat(64));
    admin.allowRead("clips-a", reader, "4".repeat(64)); // A rerun.
    var readerProps =
        new S3Properties(
            GARAGE.endpoint(), null, "garage", reader, "4".repeat(64), null, null, null);
    try (var s3 = ClipStore.client(readerProps)) {
      assertThat(s3.getObjectAsBytes(b -> b.bucket("clips-a").key("1/a.mp4")).asByteArray())
          .containsExactly(1);
      assertThatThrownBy(() -> s3.putObject(b -> b.bucket("clips-a").key("x"), RequestBody.empty()))
          .isInstanceOf(S3Exception.class)
          .hasMessageContaining("403");
    }
  }
}
