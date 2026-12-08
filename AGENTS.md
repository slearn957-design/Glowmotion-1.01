# Project Guidelines & Rules

## 1. Video Editor UI Layout Constraints

To maintain a premium, stable, and highly responsive user interface on any screen size in portrait or horizontal viewport modes, adhere to the following layout constraints:

*   **Compact UI Elements**: Avoid bulky cards or colored background surfaces behind simple icon control rows (like Playback Ticker controllers or Active Metric Ratios). Keep them transparent with tight padding to save vertical space.
*   **Video Preview Height Bounds**: In vertical columns, always cap vertical formats (such as 9:16) with `matchHeightConstraintsFirst = true` on the `aspectRatio` modifier. This prevents height overflowing of the video player, ensuring the player automatically shrinks to fit the remaining handset space perfectly.
*   **Layer Scrollability**: The timeline tracks container (`Column` holding Multi-tracks) must remain vertically scrollable using `.verticalScroll(rememberScrollState())` inside the timeline sequencer block. This ensures that even on compact viewport devices, all tracks/layers are fully visible and manageable without leaking or getting hidden.
