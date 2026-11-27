# ProEditStudio feature audit

Audit basis: `capcut-class-rebuild`, source changes through 2026-11-27. This is a code-scope audit, not a real-device acceptance report. Features added in the latest commits remain unverified until the latest Android build passes and the APK is exercised on a device.

## Current status

**Not complete.** ProEditStudio is being expanded into a local-first mobile video editor. It is not yet a CapCut-equivalent editor. The app must not be called complete based on a successful Gradle build alone.

## Implemented in the active editor source

| Area | Current implementation | Remaining limitations |
|---|---|---|
| Project management | Local project snapshots; create, open, rename, delete inactive projects; active project restore | No duplicate, import/export project package, schema migration or dedicated home screen |
| Media import | Multiple videos and still images; image clips default to 5 seconds | No asset bin, media search, proxy generation or configurable default still duration |
| Preview | ExoPlayer sequential clip playback; local audio players synchronized to the playhead | Not a full multi-track compositor; drift and long-project performance need device testing |
| Timeline | Clip cards, selection, long-press drag reorder, split, duplicate, delete, trim sliders and set-boundary actions; timeline zoom control, ruler ticks and visual audio/text/image lanes have been added to the editor UI | These lanes are currently visual representations; direct trim/move handles, accurate independent track offsets, snapping integration and stacked video/PIP compositing are not yet wired into the active editor |
| Speed | Constant 0.25x–4x per clip in the active preview/export; project engine now supports speed control points and source/timeline mapping | Speed-ramp model operations are not yet connected to the active editor, preview renderer or export; no optical-flow interpolation or pitch correction |
| Clip transforms | Rotation, zoom/scale, brightness, contrast, crop and basic B&W/invert filters in the active editor; project engine includes opacity keyframe operations | No full transform keyframe UI, mirror/flip, masks, blending or motion tracking; opacity keyframes are not yet rendered by the active editor |
| Canvas | Original, 16:9, 9:16, 1:1, 4:5 and 4:3 export framing | Preview framing and background/fit/fill controls need parity |
| Text | One project-wide text overlay with size and color; preview and export rendering; project engine now supports multiple text-layer timing and opacity keyframe edits | Multiple text-layer model operations are not yet connected to active preview/export; no font browser, outlines, animation or subtitle tools |
| Image overlay | One local image sticker overlay with size and opacity in preview/export; timeline UI shows an image-overlay lane; project engine supports overlay timing edits | Active editor still supports only one project-wide image overlay; multiple independently timed overlays are not yet rendered |
| Audio | Multiple local audio tracks, preview playback, per-track volume, fade-in/fade-out, local voiceover recording | No audio waveform, track start offsets, direct audio trim/split, keyframes, ducking or dedicated mixer |
| Clip audio extraction | Selected source clip can be added as a separate audio-only composition sequence while muting source clip audio | Uses the original media URI as the audio source; does not create a separately saved extracted audio file |
| Export | Local H.264 MP4, 720p/1080p and 24/30/60 fps presets; progress polling and cancellation | No bitrate/quality selector, export queue, robust recovery, or complete output/device compatibility matrix |

## Still missing or materially incomplete

- A real multi-track timeline with video/PIP lanes, audio lanes, text lanes and overlay lanes.
- Direct draggable trim handles, snapping, frame stepping, timeline zoom, markers and ripple/insert modes across all tracks.
- Multiple video overlays and timed image/text layers with z-order and independent duration.
- Speed curves/keyframes, reverse, freeze frame and optical-flow slow motion.
- Transition system. Media3 Composition currently does not support crossfading video or audio sequences; a different rendering strategy is required for CapCut-style transitions.
- More color controls and filters: saturation, temperature, tint, highlights, shadows, LUTs and presets.
- Chroma key, stabilization, masks, blending and motion tracking.
- Full audio editing: independent clip placement, trim/split, waveform, fade automation per audio clip, pitch and voiceover retakes.
- Project archive/import/export, duplicate, schema migrations and robust recovery of missing media.
- Full parity between the selected canvas and preview, and between every visible edit control and final export.
- Instrumented Android tests and real-device acceptance tests for long videos, mixed codecs, multiple audio layers, project switching, permission denial, rotation, memory pressure and interrupted exports.

## Technical constraints and release approach

Media3 Transformer supports composition sequences for sequential video and parallel audio/layered content, but its documented composition limitations include unsupported crossfading. Do not present crossfade transitions as implemented until a custom rendering path is available and verified.

The active editor still has legacy clip state alongside the separate `EditorProject` / `TimelineEngine` model. Recent engine additions include snapping calculations, speed-ramp control points, reverse state, opacity keyframes and independent text/image overlay timing, with unit coverage for these model operations. They are not yet the active renderer or persistence source of truth. The next architecture priority remains to make one project representation authoritative for UI, timeline, preview, persistence, undo/redo and export. Do not present model-only operations as user-facing completed features.

## Release gate

A feature is complete only when all of the following are true:

1. It has a persistent project representation and migration-safe serialization.
2. It has usable controls and correct timeline semantics.
3. The preview renders the edit correctly.
4. The exported video renders the same edit correctly.
5. Undo/redo restores the edit correctly.
6. Unit tests cover its editing and timing behavior.
7. The APK builds, installs and passes a reproducible real-device test.

The goal is broad functional parity in an original ProEditStudio interface, without CapCut branding, proprietary assets, cloud services or AI integrations.
