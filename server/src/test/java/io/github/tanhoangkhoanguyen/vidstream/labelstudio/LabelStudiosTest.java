package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class LabelStudiosTest {

  static final String KEY = "test-label-studio-key-0123456789abcdef";

  final Instances instances = mock(Instances.class);
  final LabelStudios labelStudios =
      new LabelStudios(
          RestClient.builder(),
          new LabelStudioProperties(
              KEY, "http://ls-{dataset}:8000", URI.create("http://s3"), null, null),
          new InstanceSecrets(KEY),
          instances);

  @Test
  void aRunningInstanceIsNotMarkedUsedNorAStoppedOneStarted() {
    given(instances.ready("up")).willReturn(true);

    assertThat(labelStudios.running("up")).isPresent();
    assertThat(labelStudios.running("down")).isEmpty();
    verify(instances).ready("up");
    verify(instances).ready("down");
    verifyNoMoreInteractions(instances);
  }
}
