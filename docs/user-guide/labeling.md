# Labeling

Each dataset has its own Label Studio. In it, every task is one clip of a video, about 12 seconds long. You label a clip once; nobody else gets it after you submit.

## Open Label Studio

1. Sign in to VidStream with your Box account. There is no Label Studio account or invitation: VidStream signs you in.
2. Open the dataset on your home page and click **Label in Label Studio**.

If the page says the Label Studio is starting, refresh it after a minute or two: it stops when nobody has used it for an hour. An empty page or *401* means you are not signed in to VidStream, or you cannot read the dataset's Box folder (see [Members](dataset-setup.md#members)).

## Take clips with "Label All Tasks"

Always click **Label All Tasks** and label the clip it gives you. It skips clips someone else has open, so two people never get the same clip.

Do not open a clip by clicking its row in the task list: that skips the check, and two people may end up labeling the same clip. If both submit, the later labels win.

A clip you open and leave without submitting is held for you for 1 hour, then goes back to the queue.

## Label a clip

| Field | What to do |
|---|---|
| Segments | Mark when something happens, on the timeline under the video. Segments may overlap, also with the same label (two people in one clip). |
| Keep | Optional, at most one. Mark the part of the clip to keep. Without it, the whole clip is kept. |
| Clip class | Required: one class for the whole clip. |

Then click **Submit**. To change a submitted clip, open it again from the task list, edit, and click **Update**.

To draw a segment:

1. Press **Esc** so no segment is selected.
2. Pick a label (click it, or press its hotkey).
3. Drag on that label's row of the timeline.

With a segment selected, clicking a label *changes that segment's label* instead of starting a new one: press Esc first.

Once every clip of a video is labeled, its clips are deleted within an hour to free space. Their labels stay, and so do their tasks, but the video no longer plays: change them before the last clip is labeled.

## Add labels and classes

A new dataset starts with only **Keep** and the class **Unclear**. Anyone in the dataset can add more, in Label Studio: **Settings → Labeling**, then **Add label names** for segments, or **Add choices** for clip classes. Agree on the names with your team first: they are shared by everyone in the dataset, and renaming or removing one does not change clips already labeled.

## Merge clips

A merge makes one more sample from labeled clips, in any videos: their Keep parts joined, by video, then start time. Each clip stays its own sample too, and a clip may be in several merges.

1. Find the clips' task IDs in Label Studio: the **ID** column of the task list, or `task=` in the address bar while a clip is open.
2. On the dataset's VidStream page, under **Merges**, enter at least two IDs (e.g. `12, 15, 40`) and pick a kind:
   - **Same clip class**: every clip has the same class; the sample has it, and all their segments.
   - **Segments only**: classes ignored; the sample has all the segments and no class.
3. Click **Merge**.

A merge is refused, with the reason on the page, when a task is not in this dataset, is not labeled yet (or its labels are invalid, e.g. no clip class), or, for **Same clip class**, the classes differ. A merge is checked only when made: if a clip's labels change later, delete the merge and make it again. Anyone in the dataset can delete a merge.
