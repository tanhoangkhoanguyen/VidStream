package io.github.tanhoangkhoanguyen.vidstream.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class GateRefusalsTest {

  @ParameterizedTest
  @CsvSource({
    "DELETE, /api/projects/1/",
    "DELETE, /api/projects/1",
    "delete, /api/projects/1/",
    "DELETE, /api/%70rojects/1/",
    "DELETE, /api/projects/1/tasks/",
    "DELETE, /api/tasks/7/",
    "POST, /api/dm/actions/?id=delete_tasks&project=1",
    "POST, /api/dm/actions/?project=1&id=delete_tasks_annotations",
    "POST, /api/dm/actions/?id=delete%5Ftasks&project=1",
    "POST, /api/storages/s3/",
    "PATCH, /api/storages/s3/1",
    "DELETE, /api/webhooks/1/",
    "POST, /api/projects/1/%",
  })
  void refused(String method, String uri) {
    assertThat(GateRefusals.refused(method, uri)).isTrue();
  }

  @ParameterizedTest
  @CsvSource({
    "GET, /api/storages/s3/",
    "GET, /api/webhooks/",
    "GET, /api/dm/actions/?project=1",
    "POST, /api/dm/actions/?id=next_task&project=1",
    "DELETE, /api/annotations/3/",
    "PATCH, /api/projects/1/",
    "POST, /api/tasks/7/annotations/",
    "DELETE, /api/dm/views/2/",
  })
  void allowed(String method, String uri) {
    assertThat(GateRefusals.refused(method, uri)).isFalse();
  }
}
