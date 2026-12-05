package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

/**
 * The label config a dataset's project starts with (docs/spikes/label-studio/config.md): the clip,
 * one timeline of segment labels with one Keep at most, and a required clip class. Merges are made
 * on VidStream's dataset page (#125). Annotators add their labels and classes in Label Studio
 * (Settings, Labeling); it is never written again. Frames turn into time with the task's fps, not
 * the file's: tasks carry the dataset's.
 */
final class LabelConfig {

  /** Label Studio needs a choice in each {@code Choices}: Unclear, until annotators add theirs. */
  static final String INITIAL =
      """
      <View>
        <Header value="Keep: mark the part to keep (optional, whole clip by default; one per clip)."/>
        <Video name="video" value="$video" frameRate="$fps"/>
        <TimelineLabels name="segments" toName="video">
          <Label value="Keep" maxUsages="1"/>
        </TimelineLabels>
        <Choices name="clip_class" toName="video" choice="single" required="true">
          <Choice value="Unclear"/>
        </Choices>
      </View>
      """;

  private LabelConfig() {}
}
