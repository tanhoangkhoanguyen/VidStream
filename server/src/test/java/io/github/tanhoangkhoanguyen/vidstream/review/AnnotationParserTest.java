package io.github.tanhoangkhoanguyen.vidstream.review;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tanhoangkhoanguyen.vidstream.Fixtures;
import io.github.tanhoangkhoanguyen.vidstream.review.AnnotationParser.Parsed;
import io.github.tanhoangkhoanguyen.vidstream.review.AnnotationParser.Range;
import io.github.tanhoangkhoanguyen.vidstream.review.AnnotationParser.Segment;
import io.github.tanhoangkhoanguyen.vidstream.review.AnnotationParser.Unit;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AnnotationParserTest {

  static final JsonMapper JSON = new JsonMapper();
  // The 3rd 12 s clip of a video, at 30 fps.
  static final Unit UNIT = new Unit(24_000, 36_000, 30);

  static Parsed parse(String result, Unit unit) {
    return AnnotationParser.parse(JSON.readTree(result), unit);
  }

  static String region(String label, int start, int end) {
    return """
    {"from_name": "segments", "type": "timelinelabels",
     "value": {"ranges": [{"start": %d, "end": %d}], "timelinelabels": ["%s"]}}\
    """
        .formatted(start, end, label);
  }

  static String annotation(String... regions) {
    var clipClass =
        """
        {"from_name": "clip_class", "type": "choices", "value": {"choices": ["Reacting"]}}\
        """;
    return "[" + String.join(",", regions) + (regions.length > 0 ? "," : "") + clipClass + "]";
  }

  @Test
  void framesBecomeVideoMilliseconds() {
    var result = JSON.readTree(Fixtures.read("label-studio/annotation-timeline-choices.json"));

    var parsed = AnnotationParser.parse(result.path("result"), UNIT);

    // Frames 31-60 are [1.0, 2.0) s into the clip (config.md); the old merge choice is ignored.
    assertThat(parsed)
        .isEqualTo(
            new Parsed(
                "Reacting",
                List.of(new Segment("Hand movement", 25_000, 26_000)),
                new Range(24_100, 24_600),
                null));
  }

  @Test
  void noKeepIsTheWholeUnitAndRegionsMayOverlap() {
    var parsed = parse(annotation(region("Walking", 91, 360), region("Walking", 1, 360)), UNIT);

    assertThat(parsed.keep()).isNull();
    assertThat(parsed.segments())
        .containsExactly(
            new Segment("Walking", 24_000, 36_000), new Segment("Walking", 27_000, 36_000));
    assertThat(parsed.invalidReason()).isNull();
  }

  @Test
  void theLastFrameMayEndPastTheVideo() {
    // A 40.02 s video's last clip: Label Studio counts its frames up to 40.033 s.
    var parsed = parse(annotation(region("Walking", 1, 481)), new Unit(24_000, 40_020, 30));

    assertThat(parsed.segments()).containsExactly(new Segment("Walking", 24_000, 40_020));
  }

  @Test
  void invalidAnnotationsSayWhy() {
    assertThat(parse(annotation(region("Keep", 1, 30), region("Keep", 60, 90)), UNIT))
        .extracting(Parsed::invalidReason)
        .isEqualTo("more than one Keep");
    assertThat(parse(annotation(region("Walking", 1, 400)), UNIT).invalidReason())
        .isEqualTo("a region outside the clip or ending before it starts");
    assertThat(parse(annotation(region("Walking", 30, 10)), UNIT).invalidReason())
        .isEqualTo("a region outside the clip or ending before it starts");
    assertThat(parse("[" + region("Walking", 1, 30) + "]", UNIT).invalidReason())
        .isEqualTo("no clip class");
  }
}
