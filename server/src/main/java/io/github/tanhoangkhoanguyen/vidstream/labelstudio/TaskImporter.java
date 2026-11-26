package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static java.util.stream.Collectors.toMap;

import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient.NewTask;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient.Task;
import io.github.tanhoangkhoanguyen.vidstream.storage.ClipStore;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Makes a clipped video's units Label Studio tasks, one each (#118). Label Studio's import returns
 * no IDs, so its tasks are listed first: a run that crashed after importing imports nothing again.
 */
@Component
@Profile("web")
public class TaskImporter {

  private record Video(String dataset, int fps, Long project) {}

  private record Unit(long id, long startMs, long endMs, String objectKey) {}

  private final JdbcClient jdbc;
  private final TransactionTemplate tx;
  private final LabelStudios instances;

  TaskImporter(JdbcClient jdbc, TransactionTemplate tx, LabelStudios instances) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.instances = instances;
  }

  /**
   * Holds the video's row lock throughout, so one run at a time imports it.
   *
   * @return false if it is not CLIPPED, or another run has it
   */
  public boolean importVideo(long videoId) {
    return tx.execute(status -> importLocked(videoId));
  }

  private boolean importLocked(long videoId) {
    var video =
        jdbc.sql(
                "SELECT d.name AS dataset, d.fps, d.ls_project_id AS project FROM videos v"
                    + " JOIN datasets d ON d.id = v.dataset_id"
                    + " WHERE v.id = ? AND v.status = 'CLIPPED' FOR UPDATE OF v SKIP LOCKED")
            .param(videoId)
            .query(Video.class)
            .optional();
    if (video.isEmpty()) return false;
    var dataset = video.get().dataset();
    var project = video.get().project();
    if (project == null) {
      throw new IllegalStateException("Dataset " + dataset + ": no Label Studio project yet");
    }
    var units =
        jdbc.sql(
                "SELECT id, start_ms, end_ms, object_key FROM units"
                    + " WHERE video_id = ? AND superseded_at IS NULL")
            .param(videoId)
            .query(Unit.class)
            .list();

    var ls = instances.client(dataset);
    var tasks = taskIds(ls.tasksOfVideo(project, videoId));
    var bucket = ClipStore.bucket(dataset);
    var missing =
        units.stream()
            .filter(u -> !tasks.containsKey(u.id()))
            .map(u ->
                new NewTask(
                    "s3://" + bucket + "/" + u.objectKey(),
                    u.id(),
                    videoId,
                    u.startMs(),
                    u.endMs(),
                    video.get().fps()))
            .toList();
    if (!missing.isEmpty()) {
      ls.importTasks(project, missing);
      tasks.putAll(taskIds(ls.tasksOfVideo(project, videoId)));
    }

    var ids = units.stream().map(Unit::id).toArray(Long[]::new);
    var taskOf = new Long[ids.length];
    for (int i = 0; i < ids.length; i++) {
      taskOf[i] = tasks.get(ids[i]);
      if (taskOf[i] == null) throw new IllegalStateException("Unit " + ids[i] + ": no task");
    }
    // One statement for all the video's units.
    jdbc.sql(
            "UPDATE units SET ls_task_id = t.task FROM unnest(?::bigint[], ?::bigint[])"
                + " AS t(unit, task) WHERE units.id = t.unit")
        .params(ids, taskOf)
        .update();
    jdbc.sql("UPDATE videos SET status = 'IMPORTED' WHERE id = ?").param(videoId).update();
    return true;
  }

  /** Unit ID to task ID; two tasks of one unit fail the import. */
  private static Map<Long, Long> taskIds(List<Task> tasks) {
    return tasks.stream().collect(toMap(t -> t.data().unitId(), Task::id));
  }
}
