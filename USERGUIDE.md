# Nextcloud Player – User Guide

Nextcloud Player plays music, audiobooks and videos from your Nextcloud server and from the phone's own storage.
It is designed to make long file names easy to read and to pick up every track where you left off.

- [Getting started](#getting-started)
- [The main screen](#the-main-screen)
- [Playing tracks](#playing-tracks)
- [Playing videos](#playing-videos)
- [Searching](#searching)
- [Resume and History](#resume-and-history)
- [Favourites](#favourites)
- [Log](#log)
- [Bookmarks](#bookmarks)
- [Saving folders to the phone (offline)](#saving-folders-to-the-phone-offline)
- [Phone storage and SD card](#phone-storage-and-sd-card)
- [Sleep timer and speed](#sleep-timer-and-speed)
- [Home-screen widget](#home-screen-widget)
- [Statistics](#statistics)
- [Updates](#updates)
- [Troubleshooting](#troubleshooting)

---

## Getting started

1. **Install**: download `m21-nextcloud-player.apk` from the
   [latest release](https://github.com/harrowmd/Android-Nextcloud-Player/releases/latest) and open it on the phone.
   Android asks once to allow installs from your browser or file manager.
2. **Create an app password** in Nextcloud (web browser): **Settings → Security → Create new app password**.
   Use this, not your main Nextcloud password. You can revoke it at any time from the same page.
3. **Log in**: when the app first opens, enter
   - the server address, e.g. `https://cloud.example.com`
   - your Nextcloud user name
   - the app password

   The password is stored only on the phone. To change it later: **⋮ → Nextcloud account…**

## The main screen

| Part | What it does |
|---|---|
| **Up** | Go to the parent folder (the phone's Back button does the same). |
| Path and folder name | The small line is the path; the big text is the folder you are in. |
| **⋮** | The menu (see below). |
| Info line | "Folder has 64 audio tracks, all start with: …" – the shared start of the file names is shown once here, and each row shows only what differs. |
| **Search** | Filter this folder; also searches sub-folders (see [Searching](#searching)). |
| List | Folders first, then tracks and videos (🎬). |
| Player bar | Appears once something is loaded: title, position, controls, speed and sleep timer. |

Each track row shows its name in full, then a details line, for example:

`♥  ⏱ 38:04 · ▶ 12:30 of 38:04 · on phone · mp3 · 17.9 MB`

- **♥** – a favourite
- **⏱** – length of the track (known once played or saved on the phone)
- **▶ 12:30 of 38:04** – where you stopped; **✓ played** – finished
- **on phone** – a copy is saved on the phone and plays without the internet

### The ⋮ menu

- **Go to History / Go to Favourites / Go to Bookmarks / Go to Log / Go to Nextcloud / Go to local storage /
  Go to recently added on phone**
- **Statistics**, **Refresh**
- **Sort** – Name (A–Z), Newest first, Oldest first, Largest first or Smallest first. Folders always come
  first and are sorted the same way (Nextcloud folders show their size; folders on the phone don't, so
  they stay A–Z when sorting by size). With Name, names starting with `_` come first.
- **Show** – Audio and video (the default), Audio only, Video only or All files. Folders always show.
  The setting also applies to search results and Recently added.
- **Offline storage…**, **Nextcloud account…**
- **Help…** (this guide – stored in the app, works offline), **About…** (version, check for updates)

## Playing tracks

- **Tap a folder** to open it.
- **Tap a track** to *select* it (highlighted). A single tap never starts playback, so a stray touch can't
  interrupt what you are listening to.
- **Long-press a track → ▶ Play** to play it. The other tracks in the folder become the queue, so the next
  chapter follows automatically.
- When the next track starts, the list scrolls so the playing track is in the middle, and the pink
  tap highlight is cleared.
- Long-press also offers **📂 Open its folder** (for files listed away from their folder: History, search hits,
  Recently added), **♥ Add to favourites**, **⬇ Save to phone** (folders) and **ℹ Details** (the exact
  original file name, size and date).

### Player bar

| Control | Action |
|---|---|
| ⏮ / ⏭ | Previous / next track in the queue |
| −15 / +15 | Jump back / forward 15 seconds |
| ▶ / ⏸ | Play / pause. Long-press to add a bookmark (see below) |
| Slider | Touch and hold (until it buzzes), then drag to any position. A short tap is ignored. |
| Title | Tap to go to the playing track's folder |
| **Speed** | Playback speed (see below) |
| **Sleep timer** | Stop after a while (see below) |

## Playing videos

Video files (mp4, mkv, webm, mov, 3gp, avi, ts, mpg) show with 🎬 in the list, on Nextcloud and on the phone.
**Long-press a video → ▶ Play** opens it full screen. Turn the phone sideways for a bigger picture.

- Tap the picture to show or hide the controls: play/pause, back/forward, the time slider, the title, and
  four buttons along the top:
  - **Close** – stop the video and go back to the list (its place is saved).
  - **🔖 Bookmark** – bookmark the video at this point, with a note (see [Bookmarks](#bookmarks)).
  - **Speed** – speed for this video only. Videos always start at 1.0×, and your audio speed is not changed.
  - **Sleep timer** – as for audio: 5–90 minutes (fades out, then pauses), **End of this video**, or **Off**.
- Opening a video from a bookmark or the **Log** starts it at that point, even if the video is already open.
- Swipe in from the edge of the screen to get the status and navigation bars back.
- **Close** (the highlighted button, first in the row under the title) or **Back** stops the video and returns to
  the list. Its place is saved.
- **Screen off** (side button, phone in your pocket): the sound carries on. Use the lock screen, the
  notification or headset buttons to pause and play. Turn the screen on again and the picture comes back.
- **Home, or switching to another app**: the video shrinks to a **small floating window** and keeps playing.
  Drag it anywhere, pinch to resize, tap it for play/pause and a button to go back to full screen. Swipe it
  off the screen, or tap ✕, to stop the video. (If small windows are turned off for Nextcloud Player in
  Android Settings → Apps → Picture-in-picture, the sound still carries on in the background.)
- Videos play one at a time: the next video does not start on its own, and videos are not part of the audio queue.
  While a video is open, the player bar in the list and the notification control the video. Tapping **▶** in
  the player bar (or the title in the bar) brings the video's screen back to the front.
- Starting a video pauses any audio that is playing; its place is kept. Playing an audio track closes the video.
- A video carries on from where you stopped it, and appears in **History**, the **Log** and **Statistics** like a track.
- **Save to phone** saves only the audio files of a folder, not videos, which are usually much bigger.
- Some videos can't be played if the phone has no decoder for their format (for example some older AVI files or
  very high-resolution video on an older phone). The title line then says "Can't play this video".

Playback continues with the screen off. Use the lock screen or notification controls, or Bluetooth / headset
buttons. Playback pauses automatically when headphones are unplugged.

## Playing files from other apps

Nextcloud Player can be the phone's player for audio and video files, so other apps (Pod Downloader, a file
manager, a browser download, a messaging app) can hand files to it.

The first time an app opens an audio file, Android asks which app to use: choose **Nextcloud Player** and tap
**Always** to make it the default (or **Just once**). Do the same for a video file if you want it for videos too.

- An audio file plays on its own, replacing whatever was playing, and carries on where it was left last time.
  Notification, lock-screen and car controls work as usual. If the file is on the phone, its folder opens
  with the file highlighted.
- A video opens full screen, as when you play one yourself.

To change the default player later: Android Settings → Apps → Nextcloud Player → **Open by default** → clear the
defaults; Android asks again next time.

## Searching

Type in **Search**:

- Matches in the **current folder** appear instantly. Every word must appear, in any order – `alto peace`
  finds "Peace White Dove Full Alto".
- After **3 or more letters** the app also searches **all sub-folders** below the current one
  ("Searching sub-folders…"). Results from deeper folders are added below, with their folder name.
  Search from a top folder to search your whole library.
- Tap ✕ to clear the search.

## Resume and History

- Every track's position is saved while it plays and whenever you pause, skip or close the app.
- Playing a track you have started resumes **3 seconds before** where you stopped. Tracks played to the end
  (or within 15 s of it) start again from the beginning.
- When a track ends and the next one starts on its own, the next one always plays from **0:00**, even if you
  had started it before. Choose it yourself (tap or long-press → Play) to resume it instead.
- After a restart, the app reopens the last folder with the last track highlighted.
- **Play from the car, a headset or the widget** when nothing is loaded carries on with the last track
  where you left it, **and then the rest of that folder** (the queue you last played).

**⋮ → Go to History** shows everything you have played, newest first. The switch at the top changes between:

- **Tracks** – one row per track. Long-press → Play opens its folder and resumes it. If that track was
  played to the end, the **next track** in the folder plays instead.
- **Folders** – one row per folder, e.g. "5 played (3 finished) · 2 h 10 m". Tap to open the folder at the
  track you last played there, highlighted (pink) as if you had tapped it once.

History keeps the latest 1,000 tracks.

## Log

**⋮ → Go to Log** lists the last 50 times you listened, newest first – one row each time a track was
played, e.g.

> Dombey and Son 59 – Chapter 58 After a Lapse
> Sun 16 Nov 15:36–16:06 · 18:57 → 44:08 of 44:08 (100 %)
> Dombey and Son · finished, next track started

- When it started and stopped, from where to where in the track, and how far that is (%).
- How it ended: *paused*, *finished, next track started*, *finished, nothing queued after it*,
  *skipped to another track* or *player closed*.
- Short pauses (carrying on within 30 s of the same place) stay in one row.
- **Tap a row** to play that track from where that listen stopped. For a finished one, the next track in
  the folder plays.

## Favourites

- Long-press any track or folder → **♥ Add to favourites** (or **💔 Remove from favourites**).
- **⋮ → Go to Favourites** lists them. Tap a folder to open it; long-press a track → Play to resume it.

## Bookmarks

History remembers automatically where you last were in each track. A bookmark is a place **you** choose to
remember – a moment in a track, with your own note. It stays exactly where you put it, and one track can
have several.

- **Long-press ▶ / ⏸** in the player bar to bookmark the current moment. A box opens with a suggested text –
  the track name and today's date and time – which you can add to. **Save** keeps it, **Cancel** doesn't.
- **⋮ → Go to Bookmarks** lists them, newest first: the track, the bookmarked time (🔖 12:34) and your text.
- Long-press a bookmark → **Play** opens its folder and plays from the bookmarked time.
  **Edit bookmark text** and **Delete bookmark** are in the same menu.

## Saving folders to the phone (offline)

When you play a track from Nextcloud, the app saves **the whole folder** to the phone in the background
(a spinner shows "Saving to phone: … 12 of 64"). Saved tracks show **on phone** and play from the phone,
also without internet. If Nextcloud can't be reached, folders show what is saved.

To save a folder without playing it: long-press it → **⬇ Save to phone**.

**⋮ → Offline storage…** shows where files are saved and how much space is used, and lets you:

- turn automatic saving on or off
- allow downloads on Wi-Fi only (on by default, so no mobile data is used)
- **Change location…** – phone storage or SD card (SD card is the default when present)
- **Saved folders…** – list with size and last played date; tap one to delete its saved copy, or
  **Delete not played for 30 days**. Deleting only removes the copy on the phone; Nextcloud keeps the original.

Note: saved files live in the app's own folder (`Android/data/com.manytwo.ncplayer`) and are **removed if the
app is uninstalled**. Updating the app keeps them.

## Phone storage and SD card

**⋮ → Go to local storage** lists the phone's storage (internal and SD card). Android asks once for
permission to read music and audio files, and for videos. Browse and play exactly as with Nextcloud – resume, history,
favourites, search and statistics all work for local files too.

On a phone, music and videos end up in many different folders (Download, Music, Movies, WhatsApp, recorder
apps, …). Two lists at the top of local storage find them for you:

- **Recently added** – the 200 newest audio and video files on the phone, wherever they are, newest first,
  with their folder and the date they arrived. Also in **⋮ → Go to recently added on phone**.
- **Folders with media** – every folder that holds audio or video, the one with the newest arrival first.
  Each row shows how many audio files and videos it has, their total size, the newest date and where the
  folder is. Tap one to open it.

Long-press a file in Recently added → **▶ Play** plays it with the rest of its folder as the queue, or
**📂 Open its folder** to go to the folder without playing. **Back** from a folder opened from one of these lists
returns to the list. Both lists come from Android's media index, so they are quick. Files in hidden folders,
and in folders with a `.nomedia` file, are not included.

## Sleep timer and speed

- **Sleep timer** (player bar): 5–90 minutes, **End of this track**, or **Off**. The button shows the time left.
  A minutes timer fades out over the last 20 seconds, then pauses; your place is saved.
- **Speed** (player bar): 0.75× to 2.0×, voice pitch unchanged. The choice is remembered.

## Home-screen widget

Long-press an empty spot on the home screen → **Widgets** → **Nextcloud Player**, and drag it into place.
It shows the current track with ⏮ ▶/⏸ ⏭ buttons; tap the title to open the app. Pressing ▶ when nothing is
loaded (e.g. after a reboot) continues the last track from where you left off.

## Statistics

**⋮ → Statistics** shows total time listened (today, last 7 and 30 days, best day), number of plays
(a play counts after 30 seconds), tracks finished, and top 10 folders and tracks.
**Clear stats** resets the statistics (history, resume points and favourites are kept).

## Updates

**⋮ → About…** shows the version and build date. **Check for new version** looks for a newer release on GitHub;
if there is one, **Install update** downloads it and opens Android's installer. The first time, Android asks
you to allow Nextcloud Player to install apps ("Allow from this source") – turn it on, come back and tap
**Install update** again. Your settings, history, favourites and saved folders are kept.

## Troubleshooting

| Problem | Try |
|---|---|
| "Login failed" | Check the user name and create a new app password (⋮ → Nextcloud account…). |
| No sound over Bluetooth | Pause and play again; if it persists, turn Bluetooth off and on. |
| Download "waiting for Wi-Fi" | Connect to Wi-Fi, or allow mobile data in ⋮ → Offline storage…. |
| Download stopped: storage full | Delete saved folders in ⋮ → Offline storage… → Saved folders…. |
| A track has no length (⏱) | Lengths appear once the track has been played or saved on the phone. |
| Local storage is empty | Allow "Music and audio" access for Nextcloud Player in Android Settings → Apps. |
| Videos on the phone don't show | Allow "Photos and videos" access for Nextcloud Player in Android Settings → Apps → Permissions. |
| "Can't play this video" | The phone can't decode that video format. Try a different copy (mp4 with H.264 plays on any phone). |
