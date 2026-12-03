package io.github.tanhoangkhoanguyen.vidstream.dataset;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * A dataset's folder and clip settings, fixed once it exists. Same rules as the database, checked
 * first for clear errors.
 */
public record DatasetSpec(
    String name,
    String boxFolderId,
    int clipSeconds,
    int minLastClipSeconds,
    int fps,
    int chunkClips) {

  // A DNS label: Label Studio runs at <name>.<domain>. At most 60 characters.
  private static final Pattern NAME = Pattern.compile("[a-z0-9]([a-z0-9-]{0,58}[a-z0-9])?");
  // Hosts under the domain that are not a dataset's: clip uploads (Garage).
  private static final Set<String> RESERVED = Set.of("s3");
  // Box IDs are numeric; folder 0 is the user's root, never a dataset.
  private static final Pattern BOX_ID = Pattern.compile("[1-9][0-9]*");
  private static final Set<Integer> FPS = Set.of(24, 25, 30);

  /** Default clip settings: 12 s clips, a last clip of at least 5 s, 30 fps, 50 clips a job. */
  public static DatasetSpec withDefaults(String name, String boxFolderId) {
    return new DatasetSpec(name, boxFolderId, 12, 5, 30, 50);
  }

  public DatasetSpec {
    check(
        name != null && NAME.matcher(name).matches(),
        name,
        "name must be a DNS label (a-z, 0-9, -) of at most 60 characters");
    check(!RESERVED.contains(name), name, "name is taken by VidStream itself");
    check(
        boxFolderId != null && BOX_ID.matcher(boxFolderId).matches(),
        name,
        "box_folder_id must be a Box folder ID, got " + boxFolderId);
    check(
        clipSeconds >= 5 && clipSeconds <= 60,
        name,
        "clip_seconds must be 5-60, got " + clipSeconds);
    check(
        minLastClipSeconds >= 1 && minLastClipSeconds <= clipSeconds,
        name,
        "min_last_clip_seconds must be 1-clip_seconds, got " + minLastClipSeconds);
    check(FPS.contains(fps), name, "fps must be 24, 25 or 30, got " + fps);
    check(chunkClips > 0, name, "chunk_clips must be positive, got " + chunkClips);
  }

  private static void check(boolean ok, String name, String problem) {
    if (!ok) throw new IllegalArgumentException("dataset '" + name + "': " + problem);
  }
}
