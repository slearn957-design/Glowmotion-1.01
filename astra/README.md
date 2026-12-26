# Glowmotion Astra 1.0

The first ARM64 release, `gm-1.0.29-arm64.apk`, is the baseline. Its Git tag points to a Kotlin project reporting 1.0.17. That project omits the shipped proxy and playback helpers, filter thumbnails and export checkpoints. Astra retains the 1.0.29 editor and its buttons. It adds Android code from `app/src/main/java/com/example/astra` to a checked build of that release. The build applies matched edits to five application DEX files and preserves the other libraries and original inference models. It fails if the input digest or a required integration site changes.

## On the phone

- Choose **Preview** on the home screen before opening a project. Detail allows up to 2560 × 1440, Balanced up to 1920 × 1080 and Smooth up to 1280 × 720. A low memory device can cap Detail. Actual detail depends on the media and decoder. Export resolution remains independent.
- **Video to GIF** opens a file picker after you select a duration. It loops the first 3, 5, 10 or 15 seconds of a saved video at 12 fps. Save the result through Android's document picker. To include timeline effects, export the edited video first.
- The preview frame cache accounts for bitmap memory. Paused scrubbing requests the exact playback position. Scrolling and ruler zoom share a size limit for long projects. Scroll updates from the player no longer push rounded timestamps back to the playhead when idle. Clip thumbnails reflect the source playback speed. Short clips use a two-dp minimum width with separate trim handles.
- Imports copy to a temporary file before being committed. A project that reuses a local clip from another project gets an independent copy. The original sample MP4 could not be decoded. A new five-second silent sample replaces it.

The bottom toolbar retains the existing action order and labels with larger icons and type. The default theme uses graphite surfaces and amber highlights. The glow setting is still available.

## Build and verify

Run `bash astra/build.sh` from the repository with JDK 21, Android platform 36 and build tools 36.0.0, Python 3, curl, OpenSSL and unzip. Downloads are pinned by digest. The script runs policy and storage checks, builds and signs the APK, verifies its signature, ZIP data, alignment, DEX integrity, original classes, control identifiers and media assets. The workflow also runs an Android 15 emulator smoke test. The historical Gradle module alone does not reproduce the Astra edition.

The standalone development build uses application ID `com.aistudio.glowmation.astra1`, version code 34, and separate project storage. Leave the previous editor installed to retain its projects. CI creates a temporary development signing key. For a series of updatable builds, supply the same private `ASTRA_KEYSTORE`, `ASTRA_ALIAS` and `ASTRA_PASSWORD` to the script each time. Keep these outside the repository.
