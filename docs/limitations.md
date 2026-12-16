# Known limitations

- **A stopped Label Studio takes a minute or two to start.** A dataset's Label Studio stops after 60 min unused. The next visit starts it and asks the member to refresh in a minute or two (#155).
- **Task locks are advisory.** The patched image makes the Data Manager queue skip locked tasks ([distribution.md](spikes/label-studio/distribution.md)), but Label Studio does not check locks on submit. Two people can still label one task; the server keeps every annotation (latest wins) and the report counts duplicates.
- **Every member may do anything in Label Studio** but what the gate refuses: deleting the project or its tasks, deleting labels in bulk, and changing storage or webhooks (`GateRefusals`). A member can still edit or delete anyone's single annotation, and change the label config for everyone.
- **Membership lag.** Box access is checked at sign-in. Someone removed from a dataset's Box folder keeps its Label Studio (every clip on disk and every label) until their session ends, at most 8 h. Accepted.
- **Clips are temporary.** Within an hour of a video's last clip being labeled, its clips are deleted (#134). Labels and Label Studio tasks stay, but the video no longer plays there, so its labels can no longer be checked against it. The videos are still in Box, but VidStream does not cut them again.
- **One Box app owner.** The Box OAuth app belongs to one USF account. If that account ends, sign-in and processing stop until the app is handed over ([ops.md](ops.md#handing-over-the-box-app)).
- **Box API calls are billed to USF's Box plan.** Volume is small: folder listings and ranged downloads.
- **Deletions in Box are not followed.** A rescan only adds videos. A video deleted from Box stays registered; its jobs fail after 3 attempts.
- **A duplicate stays a duplicate.** A file with the same content as an earlier one is never clipped, even if the earlier copy later fails or is deleted from Box.
