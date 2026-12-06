package io.github.tanhoangkhoanguyen.vidstream.version;

import io.github.tanhoangkhoanguyen.vidstream.review.Merges.Kind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Training samples from labeled units and merges (#130): pure, so the same labels give the same
 * samples in the same order. Times are absolute video ms; only times, no file is cut (#74).
 */
public final class Samples {

  private Samples() {}

  /** A labeled unit and its final annotation. {@code keep}: null for the whole unit. */
  public record Unit(
      long id,
      long videoId,
      String boxFileId,
      String sha1,
      long startMs,
      long endMs,
      Window keep,
      String clipClass,
      List<Label> segments,
      List<Long> annotators) {}

  public record Window(long startMs, long endMs) {}

  public record Label(String label, long startMs, long endMs) {}

  public record Merge(long id, Kind kind, List<Long> unitIds) {}

  public record Range(String boxFileId, String sha1, long startMs, long endMs) {}

  public record Segment(String boxFileId, String label, long startMs, long endMs) {}

  /** {@code clipClass}: null for a SEGMENTS merge. {@code annotators}: VidStream user IDs. */
  public record Sample(
      List<Range> ranges, List<Segment> segments, String clipClass, List<Long> annotators) {}

  /** {@code skippedMerges}: merges no longer valid (a unit unlabeled, or classes now differ). */
  public record Result(List<Sample> samples, int skippedMerges) {}

  /** A sample and its place: by its first range, then its merge (a unit's is 0). */
  private record Placed(Sample sample, long mergeId) {}

  private static final Comparator<Placed> ORDER =
      Comparator.<Placed, String>comparing(p -> p.sample().ranges().getFirst().boxFileId())
          .thenComparingLong(p -> p.sample().ranges().getFirst().startMs())
          .thenComparingLong(Placed::mergeId);

  public static Result of(List<Unit> labeled, List<Merge> merges) {
    var placed = new ArrayList<Placed>();
    for (var unit : labeled) placed.add(new Placed(sample(List.of(unit), unit.clipClass()), 0));
    var byId = labeled.stream().collect(Collectors.toMap(Unit::id, Function.identity()));
    int skipped = 0;
    for (var merge : merges) {
      var units = merge.unitIds().stream().map(byId::get).toList();
      if (units.contains(null)
          || merge.kind() == Kind.CLASS
              && units.stream().map(Unit::clipClass).distinct().count() > 1) {
        skipped++;
        continue;
      }
      var clipClass = merge.kind() == Kind.CLASS ? units.getFirst().clipClass() : null;
      placed.add(new Placed(sample(units, clipClass), merge.id()));
    }
    placed.sort(ORDER);
    return new Result(placed.stream().map(Placed::sample).toList(), skipped);
  }

  /** The units' kept ranges, by video, then start; their segments cut to them. */
  private static Sample sample(List<Unit> units, String clipClass) {
    var ranges = new ArrayList<Range>();
    var segments = new ArrayList<Segment>();
    var ordered =
        units.stream()
            .sorted(Comparator.comparingLong(Unit::videoId).thenComparingLong(Unit::startMs))
            .toList();
    for (var unit : ordered) {
      var kept = unit.keep() != null ? unit.keep() : new Window(unit.startMs(), unit.endMs());
      ranges.add(new Range(unit.boxFileId(), unit.sha1(), kept.startMs(), kept.endMs()));
      for (var label : unit.segments()) {
        long start = Math.max(label.startMs(), kept.startMs());
        long end = Math.min(label.endMs(), kept.endMs());
        if (start < end) segments.add(new Segment(unit.boxFileId(), label.label(), start, end));
      }
    }
    var annotators =
        units.stream().flatMap(u -> u.annotators().stream()).distinct().sorted().toList();
    return new Sample(ranges, segments, clipClass, annotators);
  }
}
