# Glowmotion Astra 1.4

## Build 43

With nothing selected, tap **Camera** or **Null** on the bottom bar. Each tap adds one timed strip. Tap its row to select it. **Trim** accepts start and end times in seconds and includes **Split** at the playhead. Drag either edge for a quick trim. **Duplicate** starts at the end of the selected strip. Camera shots cannot overlap. A cut belongs to the incoming camera.

**Move** shows the playhead and frame arrows. Use **+ Key** or move an axis to set a key. Tap an axis label to enter an exact value. The camera starts at Z = −5 and looks toward the plane at Z = 0. Place photos at Z = 1 and Z = 10, move the camera to Z = 5, and turn Horizontal from 0° to 180° to see the rear plane. Photos face the viewer on both sides. Vertical rotates up and down. Use **Apply** to save or **Cancel** to restore the previous keys.

Select a Null and open **Layers** to link video, image or text clips. Several Nulls can play together. A clip already assigned during that interval is disabled. A split keeps the assignment on both sides of its cut. 3D layers use per-project storage separate from ordinary media history. The system appearance controls the black and white surfaces.

Build 43 has a separate application ID. Keep B42 installed for its projects. Build with `bash astra/build.sh`. The workflow checks the signed APK and tests the actual MP4 compositor with two timed objects before publishing. At 120 FPS the compositor samples the project every 1/120 second. Source video with a lower frame rate can repeat frames.

## Build 40

Open **Null Camera**. Use **+ Camera** or **+ Null** to add only that kind of layer. **XYZ & jump** opens the dock with the original pair on a new project. The dock uses the measured space below the preview. Each saved layer has a separate row in the editor. Tap a row to edit it.

- In **Layers**, tap a name to select a row. Use the slider or arrows to seek. Drag either end of the selected bar to trim or use **Trim** to enter seconds. **In here** and **Out here** use the current playhead. An open end follows the length of the project. Trimming preserves keys outside the interval.
- **Move** edits X, Y, Z, Roll and Yaw. **Crop** reframes a Camera within the project aspect ratio. Zoom is per shot, and X and Y move the framing at the playhead. The guide cycles through Side, Top and Front. The newest active Camera wins a cut. Active Nulls combine as parents. No fixed layer count is imposed.
- Tap **Apply** to save the dock or **Cancel** to roll back its changes. The independent 3D layers use per-project app storage. The original pan, zoom and roll controls edit Camera 1. The app stores 3D layer edits separately from the main undo history.
- CC presets no longer add automatic glow or RGB separation. Matrix-only colour edits bypass the spatial shader. HDR and clarity use local, bounded changes to avoid halos. The Blur and Glow controls remain available. The photo preview uses a larger decode target and avoids unnecessarily halving the resolution. The source still limits visible detail.
- This development APK has its own app ID and signing key. Keep build 39 installed for its projects. Build from the repository root with `bash astra/build.sh`.

## Build 39

Select the Null Camera timeline row and tap the diamond to add a manual key. Scrub to a new time and adjust pan, zoom or roll to write the next key. Tap a yellow marker to jump to it. Tap the diamond again at a key to remove it. These keys use the regular project history and apply to Main, PIP and export.

The separate **XYZ & jump** panel retains the Camera and Null lanes, playhead slider, previous and next arrows, Jump keys, guide and per-clip depth. The two lanes in that panel edit the 3D rig. The timeline row edits the independent manual camera pose.

Install this ARM64 build alongside build 38. It has a separate app identity and separate storage. Keep the earlier installation for its projects. The build entry point is `bash astra/build.sh`.

## Camera, Move and playback

- Camera and Null tracks initialize before the layer tabs are created.
- Select a Main or PIP layer and open Move to set Z Position. It uses the same per-layer depth keys as Camera and contributes to preview and export with or without a Camera layer.
- Main and PIP use their live video surfaces during playback, including fullscreen. Pausing requests a still at the playhead with a target of 1080p or higher, limited by the source. Reattaching an already-synced playing surface avoids a redundant seek. Extra layers without a live player retain their fallback renderer.

## Filters and cropping

Crop controls and the selection border use the same pre-transform pixel dimensions as the media. A missing aspect-cache entry no longer forces a different crop box on tall videos. Four CC looks and five LUTs use a new original portrait. The rest keep the landscape photograph. The eight CC defaults use gentler highlight bloom, a smaller glow radius and less edge enhancement. CC 2 and CC 3 have reduced RGB separation. Custom controls and existing saved values are unchanged.

## Camera from 1.2

Camera preview build. Open XYZ & jump to scrub with the playhead or tap the two key lanes. Scroll the clip strip to select each PIP. Yaw turns the view around the vertical axis. The view uses flat billboard layers and their centers for visibility. Layer order is still the editor stacking order. The main timeline keeps the original combined camera entry. Android tests run independently of prerelease packaging.

The first ARM64 release, `gm-1.0.29-arm64.apk`, is the baseline. Its Git tag points to a Kotlin project reporting 1.0.17. That project omits the shipped proxy and playback helpers, filter thumbnails and export checkpoints. Astra retains the 1.0.29 editor and its buttons. It adds Android code from `app/src/main/java/com/example/astra` to a checked build of that release. The build applies matched edits to five application DEX files and preserves the other libraries and original inference models. It fails if the input digest or a required integration site changes.

## Changes in 1.1

- Detail uses the source video first and the decoded source frame while paused. The original decoder error fallback remains. Resolution cannot recover detail missing from the recording.
- Cancel restores the active cutout job’s previous clip-specific mask state. For an older edit saved with an unwanted effect, select the clip and use Remove Cutout in the original installation.
- Drag the motion aim anywhere in the viewport. Its on-screen position follows the transformed target and current tracking samples. The tracking engine and media keyframe generation are unchanged.
- Export uses four dropdowns. Choose MP4, current-frame PNG, GIF or WebM Alpha. GIF first renders an MP4 then opens the Android GIF save picker at 12 fps with the longer side limited to 540 pixels.
- Open Null Camera, then XYZ & jump. Set a key at the playhead and Apply. Move the playhead and add a second pose. Jump holds the previous pose until that key. Null parents Camera. Main and PIP support separate planes. Front, Side and Top are editable schematic guides. This is a perspective plane editor with one camera and a shared PIP plane. Camera keys live in per-project preferences on this installation, outside timeline undo and project transfer.

## On the phone

- Choose **Preview** on the home screen before opening a project. Detail allows up to 2560 × 1440, Balanced up to 1920 × 1080 and Smooth up to 1280 × 720. A low memory device can cap Detail. Actual detail depends on the media and decoder. Export resolution remains independent.
- **Video to GIF** opens a file picker after you select a duration. It loops the first 3, 5, 10 or 15 seconds of a saved video at 12 fps. Save the result through Android's document picker. To include timeline effects, export the edited video first.
- The preview frame cache accounts for bitmap memory. Paused scrubbing requests the exact playback position. Scrolling and ruler zoom share a size limit for long projects. Scroll updates from the player no longer push rounded timestamps back to the playhead when idle. Clip thumbnails reflect the source playback speed. Short clips use a two-dp minimum width with separate trim handles.
- Imports copy to a temporary file before being committed. A project that reuses a local clip from another project gets an independent copy. The original sample MP4 could not be decoded. A new five-second silent sample replaces it.

The bottom toolbar retains the existing action order and labels with larger icons and type. The default theme uses graphite surfaces and amber highlights. The glow setting is still available.

## Build and verify

Run `bash astra/build.sh` from the repository with JDK 21, Android platform 36 and build tools 36.0.0, Python 3, curl, OpenSSL and unzip. Downloads are pinned by digest. The script runs policy and storage checks, builds and signs the APK, verifies its signature, ZIP data, alignment, DEX integrity, original classes, control identifiers and media assets. The workflow also runs an Android 15 emulator smoke test. The historical Gradle module alone does not reproduce the Astra edition.

The standalone development build uses application ID `com.aistudio.glowmation.astra7`, version code 40, and separate project storage. Leave the previous editor installed to retain its projects. CI creates a temporary development signing key. For a series of updatable builds, supply the same private `ASTRA_KEYSTORE`, `ASTRA_ALIAS` and `ASTRA_PASSWORD` to the script each time. Keep these outside the repository.

### Rebuilding when the gm-1.0 download is unavailable

The build prefers the original .29 input, including a cached `first.apk`. With no such file and a failed download, it accepts the SHA-256 pinned Astra 1.3 release (or the same file cached as `astra-1.3.apk`). A digest mismatch stops the build. The fallback requires GNU patch. It restores the five decoded editor trees in a temporary directory, verifies their collective fingerprint against the original .29 sources, then runs the same integration and replaces the Astra code and samples. Neither APK is modified.

`restore-1.3.patch.xz` is a compressed unified diff. To inspect it use `xz -dc astra/restore-1.3.patch.xz`. To regenerate, decode the five mapped DEX files with Apktool 2.12.1 as in stage.py into a (1.3) and b (.29), then diff the smali directories with `diff -ru` and compress with `xz -9`. The fingerprints use paths relative to the decode directory and SHA-256 digests of each file in sorted path order.

Android 15 UI checks use disposable projects. The 144 × 256 playback clip is a six-second moving crop of the bundled portrait. The 360 × 800 test grid checks editing, crop, filter and export controls. These tests do not measure playback performance on a specific physical phone.
