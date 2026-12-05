package io.github.tanhoangkhoanguyen.vidstream.review;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * A Label Studio annotation's result in absolute video ms (#123), from the controls of {@code
 * LabelConfig}: the {@code segments} timeline with its one Keep, and the {@code clip_class}. Other
 * controls (an old config's merge choices) are ignored. Frames are 1-based, end inclusive
 * (docs/spikes/label-studio/config.md).
 */
public final class AnnotationParser {

  static final String KEEP = "Keep";

  private AnnotationParser() {}

  /** The unit a task is: where it is in the video, and the fps its frames count at. */
  public record Unit(long startMs, long endMs, int fps) {}

  public record Range(long startMs, long endMs) {}

  public record Segment(String label, long startMs, long endMs) {}

  /**
   * @param keep the Keep window; null: the whole unit
   * @param invalidReason set: stored, never the unit's final label
   */
  public record Parsed(
      String clipClass, List<Segment> segments, Range keep, String invalidReason) {}

  public static Parsed parse(JsonNode result, Unit unit) {
    String clipClass = null;
    var segments = new ArrayList<Segment>();
    var keeps = new ArrayList<Range>();
    var invalid = new ArrayList<String>();
    for (var item : result) {
      switch (item.path("from_name").asString()) {
        case "clip_class" -> clipClass = item.at("/value/choices/0").asString(null);
        case "segments" -> {
          for (var range : item.at("/value/ranges")) {
            var ms = range(range.path("start").asLong(), range.path("end").asLong(), unit);
            if (ms == null) {
              invalid.add("a region outside the clip or ending before it starts");
              continue;
            }
            for (var label : item.at("/value/timelinelabels")) {
              if (KEEP.equals(label.asString())) keeps.add(ms);
              else segments.add(new Segment(label.asString(), ms.startMs(), ms.endMs()));
            }
          }
        }
        default -> {}
      }
    }
    if (clipClass == null || clipClass.isBlank()) invalid.add("no clip class");
    if (keeps.size() > 1) invalid.add("more than one Keep");
    segments.sort(Comparator.comparingLong(Segment::startMs).thenComparingLong(Segment::endMs));
    return new Parsed(
        clipClass,
        List.copyOf(segments),
        keeps.size() == 1 ? keeps.getFirst() : null,
        invalid.isEmpty() ? null : String.join("; ", invalid));
  }

  /**
   * Frames {@code start..end} as [start, end) ms in the video; null if invalid. The last clip's
   * last frame may end up to a frame past the video: cut to the unit.
   */
  static Range range(long start, long end, Unit unit) {
    if (start < 1 || end < start) return null;
    var startMs = unit.startMs() + Math.round((start - 1) * 1000.0 / unit.fps());
    var endMs = unit.startMs() + Math.round(end * 1000.0 / unit.fps());
    var frameMs = (long) Math.ceil(1000.0 / unit.fps());
    if (endMs > unit.endMs() + frameMs || startMs >= unit.endMs()) return null;
    return new Range(startMs, Math.min(endMs, unit.endMs()));
  }
}
