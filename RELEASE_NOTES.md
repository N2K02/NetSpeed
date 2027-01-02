# Release notes

## Experimental
<!-- Compared with: experimental-pr-63-run-301 -->

- Improved: Rust graph snapshots traverse contiguous ring slices instead of calculating a circular index for every point.
- Added: Regression tests for graph ordering, scaling, wrapped samples and rejection of invalid data.

## Stable
<!-- Compared with: v7.6 -->

- Added: On-demand daily Wi-Fi and mobile usage by Android UID.
- Improved: Native passive traffic rates, adaptive meter refresh and graph calculations.
- Improved: Unchanged rounded speed readings avoid unnecessary text updates.
- Fixed: Invalid traffic counters and incomparable screen-off intervals stay unavailable.
- Changed: Home and grouped Settings use a neutral charcoal dark palette; overlay colors remain customizable.
- Improved: Shared APK updater metadata handling.
- Improved: The speed meter stays visible and touch-through in ordinary fullscreen apps.
- Improved: Adaptive Android control colors and verified manual updates.
