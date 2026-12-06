# Setting up a dataset

A dataset is one Box folder. VidStream cuts its videos into short clips and puts them in the dataset's own Label Studio for labeling. Anyone who can read the folder in Box can set one up; there is no owner, and every member can scan and label.

## Before you start

- Put the videos in one Box folder. Subfolders are included. VidStream takes `mp4`, `mpg`, `mov`, `mkv`, `avi` and `m4v` files and skips everything else.
- Give everyone who will label read access to that folder in Box. Box decides who is a member: see [Members](#members).

## Create the dataset

1. Sign in to VidStream with your Box account.
2. Under **New dataset**, fill in:
   - **Name**: lowercase letters, digits and `-`, at most 60 characters. It cannot be changed later, and it becomes the address of the dataset's Label Studio, `https://<name>.` followed by VidStream's address.
   - **Box folder ID**: the number after `/folder/` in the folder's Box link. For `https://usf.app.box.com/folder/123456789` it is `123456789`.
3. Click **Create dataset**. The dataset's page opens.

If VidStream refuses, the home page says why:

- *You cannot read this Box folder*: check the folder ID, and that your Box account can open the folder.
- *A dataset already has this name or folder*: pick another name. A folder can belong to only one dataset.

Clips are 12 seconds long. A last piece shorter than 5 seconds is added to the clip before it. These settings are the same for every dataset.

## Scan the folder

Click **Scan Box folder** on the dataset's page. VidStream finds the videos that are new since the last scan and starts working on them. It also scans every dataset each night at 3:00 (New York time), so videos added later show up by the next morning.

A scan only adds videos. A video deleted from Box stays in the dataset (see [limitations](../limitations.md)).

## Watch the progress

The page shows the % of clips labeled, and the **Videos** section counts the dataset's videos by status. Refresh the page to update them.

| Status | Meaning |
|---|---|
| DISCOVERED | Found in Box; waiting to be read. |
| PROBED | Read; waiting to be cut. |
| CLIPPING | Being cut into clips. |
| CLIPPED | Cut; the clips are on their way to Label Studio. |
| IMPORTED | Its clips are tasks in Label Studio, ready to label. |
| DUPLICATE | The same file as another video in the folder: skipped. |
| FAILED | Failed 3 times. The page does not show why; ask the VidStream maintainer. |

If the page says **Paused**, no member has a working Box sign-in, and VidStream cannot read the folder. Work resumes as soon as a member signs in again.

## Members

There are no invitations: Box decides. When someone signs in, VidStream checks which datasets' folders they can read in Box and lists those datasets on their home page. So:

- To add a member, share the folder with them in Box. They see the dataset after their next sign-in.
- To remove one, remove them from the folder in Box. They lose the dataset at their next sign-in, at most 8 hours later.

## Label

**Label in Label Studio** on the dataset's page opens its Label Studio. [Labeling](labeling.md) explains the rest. If nobody used it for an hour, it starts first: refresh the page after a minute or two.

## Download the labels

Make a version on the dataset's page and download it: see [Versions](versions.md).
