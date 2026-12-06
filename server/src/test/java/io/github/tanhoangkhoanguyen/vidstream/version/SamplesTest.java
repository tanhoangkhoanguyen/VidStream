package io.github.tanhoangkhoanguyen.vidstream.version;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tanhoangkhoanguyen.vidstream.review.Merges.Kind;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Label;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Merge;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Range;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Sample;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Segment;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Unit;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Window;
import java.util.List;
import org.junit.jupiter.api.Test;

class SamplesTest {

  // Video 1 (Box file "f1"): P 0–10 s keeps 4–10 s; C 30–40 s keeps all. Video 2: Q 0–10 s.
  static final Unit P =
      new Unit(
          1,
          1,
          "f1",
          "s1",
          0,
          10_000,
          new Window(4_000, 10_000),
          "Reacting",
          // Before the Keep, across its start, inside.
          List.of(
              new Label("Wave", 1_000, 2_000),
              new Label("Wave", 3_000, 5_000),
              new Label("Nod", 6_000, 7_000)),
          List.of(7L));
  static final Unit C =
      new Unit(
          2,
          1,
          "f1",
          "s1",
          30_000,
          40_000,
          null,
          "Reacting",
          List.of(new Label("Nod", 31_000, 32_000)),
          List.of(3L, 7L));
  static final Unit Q =
      new Unit(3, 2, "f2", "s2", 0, 10_000, null, "Unclear", List.of(), List.of(9L));

  @Test
  void aUnitIsItsKeepWindowWithItsSegmentsCutToIt() {
    assertThat(Samples.of(List.of(P), List.of()).samples())
        .containsExactly(
            new Sample(
                List.of(new Range("f1", "s1", 4_000, 10_000)),
                List.of(
                    new Segment("f1", "Wave", 4_000, 5_000),
                    new Segment("f1", "Nod", 6_000, 7_000)),
                "Reacting",
                List.of(7L)));
  }

  @Test
  void withoutKeepAUnitIsWhole() {
    assertThat(Samples.of(List.of(C), List.of()).samples().getFirst().ranges())
        .containsExactly(new Range("f1", "s1", 30_000, 40_000));
  }

  @Test
  void aMergeJoinsItsUnitsByVideoThenStartAndTheirAnnotators() {
    var result =
        Samples.of(
            List.of(Q, C, P),
            List.of(
                new Merge(5, Kind.CLASS, List.of(2L, 1L)),
                new Merge(6, Kind.SEGMENTS, List.of(3L, 2L, 1L))));

    assertThat(result.skippedMerges()).isZero();
    // A merge comes right after the unit its first range is.
    assertThat(result.samples())
        .extracting(s -> s.ranges().size() + " " + s.clipClass() + " " + s.annotators())
        .containsExactly(
            "1 Reacting [7]",
            "2 Reacting [3, 7]",
            "3 null [3, 7, 9]",
            "1 Reacting [3, 7]",
            "1 Unclear [9]");
    assertThat(result.samples().get(2).ranges())
        .extracting(Range::startMs)
        .containsExactly(4_000L, 30_000L, 0L);
  }

  @Test
  void aMergeNoLongerValidIsSkipped() {
    var result =
        Samples.of(
            List.of(P, Q),
            List.of(
                // C is no longer labeled.
                new Merge(5, Kind.SEGMENTS, List.of(1L, 2L)),
                // Classes now differ.
                new Merge(6, Kind.CLASS, List.of(1L, 3L))));

    assertThat(result.skippedMerges()).isEqualTo(2);
    assertThat(result.samples()).hasSize(2);
  }
}
