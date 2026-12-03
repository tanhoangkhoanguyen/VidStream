package io.github.tanhoangkhoanguyen.vidstream.dataset;

import io.github.tanhoangkhoanguyen.vidstream.box.BoxClient;
import io.github.tanhoangkhoanguyen.vidstream.storage.ClipStore;
import io.github.tanhoangkhoanguyen.vidstream.storage.GarageAdmin;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates a dataset for a Box folder (#168). Whoever can read the folder may: they label it. The
 * creator is its first member, so workers have a Box token for it before anyone else signs in.
 */
@Service
@Profile("web")
public class DatasetCreation {

  interface Folders {
    boolean canRead(String accessToken, String folderId);
  }

  private final JdbcClient jdbc;
  private final TransactionTemplate tx;
  private final Folders folders;
  private final Consumer<String> buckets;
  private final ApplicationEventPublisher events;

  @Autowired
  DatasetCreation(
      JdbcClient jdbc,
      TransactionTemplate tx,
      BoxClient box,
      GarageAdmin garage,
      ApplicationEventPublisher events) {
    this(jdbc, tx, box::canAccess, garage::ensureBucket, events);
  }

  DatasetCreation(
      JdbcClient jdbc,
      TransactionTemplate tx,
      Folders folders,
      Consumer<String> buckets,
      ApplicationEventPublisher events) {
    this.jdbc = jdbc;
    this.tx = tx;
    this.folders = folders;
    this.buckets = buckets;
    this.events = events;
  }

  /**
   * @param boxUserId the creator, signed in (so stored)
   * @throws DatasetRefusedException the folder is not theirs to read, or the name or folder is
   *     taken
   */
  public void create(DatasetSpec spec, String boxUserId, String accessToken) {
    if (!folders.canRead(accessToken, spec.boxFolderId()))
      throw new DatasetRefusedException("You cannot read this Box folder.");
    tx.executeWithoutResult(status -> {
      long id =
          jdbc.sql(
                  """
                  INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds,
                    fps, chunk_clips)
                  VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING RETURNING id\
                  """)
              .params(
                  spec.name(),
                  spec.boxFolderId(),
                  spec.clipSeconds(),
                  spec.minLastClipSeconds(),
                  spec.fps(),
                  spec.chunkClips())
              .query(Long.class)
              .optional()
              .orElseThrow(
                  () -> new DatasetRefusedException("A dataset already has this name or folder."));
      int members =
          jdbc.sql(
                  "INSERT INTO dataset_members (user_id, dataset_id)"
                      + " SELECT id, ? FROM users WHERE box_user_id = ?")
              .params(id, boxUserId)
              .update();
      if (members != 1) throw new IllegalStateException("creator not stored: not signed in");
      // Before the row commits: no dataset is clipped without its bucket.
      buckets.accept(ClipStore.bucket(spec.name()));
      events.publishEvent(new DatasetCreated(spec.name()));
    });
  }
}
