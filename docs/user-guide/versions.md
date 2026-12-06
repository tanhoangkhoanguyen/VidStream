# Versions

A version is the dataset's labels as they are when you make it, frozen: download it to train on. Anyone in the dataset can make one, and later label changes never alter it.

## Make and download

1. On the dataset's VidStream page, under **Versions**, click **Make a version**.
2. Download its **data.jsonl** (the samples) and **manifest.json** (what it holds).

The page shows each version's SHA-256 of `data.jsonl`. Two versions made from the same labels have the same SHA-256, so a new version with the old one's SHA-256 holds nothing new.

## data.jsonl

One sample per line, as JSON. Every labeled clip is a sample (its latest valid labels), and each [merge](labeling.md#merge-clips) is one more. A clip that is not labeled yet, or has only invalid labels, is left out.

| Field | Meaning |
|---|---|
| `ranges` | The parts of the videos that make the sample: `box_file_id` (the video in Box), `sha1` (its content, to check you have the same file), `start_ms` and `end_ms` in the video. A clip's Keep part, or the whole clip without one. A merge has one range per clip, by video, then start time. |
| `segments` | The segments' `label`, `box_file_id`, `start_ms` and `end_ms` in the video. Cut to the ranges: a segment outside them is left out, one across an edge is shortened. |
| `clip_class` | The clip's class; for a merge of **Same clip class**, the shared class; `null` for **Segments only**. |
| `annotators` | Who labeled the clips, as VidStream user IDs: no emails in the file. |

Times only: no video is cut. Cut the ranges from your own copy of the videos.

## manifest.json

The format version, the dataset's `fps` and `clip_seconds`, the number of `samples`, `data_sha256` and `data_size` of `data.jsonl`, who made it (`created_by`, a user ID) and when (`created_at`, UTC). `skipped_merges` counts merges left out because they are no longer valid: a clip in it lost its labels, or, for **Same clip class**, the classes now differ.
