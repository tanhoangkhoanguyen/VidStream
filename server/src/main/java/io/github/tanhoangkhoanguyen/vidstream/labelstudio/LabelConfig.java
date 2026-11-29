package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

/**
 * The label config a dataset's project starts with (docs/spikes/label-studio/config.md): the clip,
 * one timeline of segment labels with Keep, a required clip class and an optional merge with a
 * neighbour. Annotators add their labels and classes in Label Studio (Settings, Labeling); it is
 * never written again. Frames turn into time with the task's fps, not the file's: tasks carry the
 * dataset's.
 */
final class LabelConfig {

  /** Label Studio needs a choice in each {@code Choices}: Unclear, until annotators add theirs. */
  static final String INITIAL =
      """
      <View>
        <Header value="Keep: mark the part to keep (optional, whole clip by default). Merge: the movement continues into the neighbouring clip."/>
        <Video name="video" value="$video" frameRate="$fps"/>
        <TimelineLabels name="segments" toName="video">
          <Label value="Keep"/>
        </TimelineLabels>
        <Choices name="clip_class" toName="video" choice="single" required="true">
          <Choice value="Unclear"/>
        </Choices>
        <Choices name="merge" toName="video" choice="single">
          <Choice value="Merge with previous clip" alias="PREV"/>
          <Choice value="Merge with next clip" alias="NEXT"/>
        </Choices>
      </View>
      """;

  private LabelConfig() {}
}
