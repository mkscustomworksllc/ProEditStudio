# ProEditStudio vs. CapCut — implementation audit

Audit basis: source at `capcut-class-rebuild`, current implementation as of 2026-11-27. This is a source-code audit, not a physical-device usability test. The latest incremental work adds constant per-clip speed (0.25x–4x) to preview/export, speed-aware timeline duration, trim sliders with apply/set-boundary actions, and export aspect-ratio presets. These are not full CapCut parity. A successful Gradle build is not evidence of feature parity.

## Executive result

**Status: NOT feature-complete; not yet a CapCut-class editor.** The current APK is a basic multi-clip trimming prototype. The current UI is a vertically scrolling form with a preview, a horizontal row of clip cards, sliders, and text buttons. It is not the familiar mobile NLE workspace with a fixed preview, ruler/playhead, stacked tracks, contextual tool tray, and dedicated editing panels.

The code also contains an ambitious `EditorProject` model and `ProjectHistory` helper, but the active `MainActivity` does not use them. The model fields must not be counted as working features until they are connected to UI, preview, persistence, export, undo/redo, and tests.

## Feature-by-feature comparison

Legend: **Working (basic)** = directly implemented in the active screen/code; **Partial** = visible or partly implemented but missing expected behavior; **Model only** = data structures exist but are not connected; **Missing** = no implementation found in active app.

| Capability | Current ProEditStudio | Required work |
|---|---|---|
| Project home, create/open/rename/duplicate/delete multiple projects | Missing; one project stored in SharedPreferences | Project browser and versioned project repository |
| Import multiple video clips | Working (basic) | Better media metadata, failure handling, image import |
| Import still images | Missing | Image media clips and still duration |
| Preview and playback | Working (basic) with ExoPlayer | Preview composition for all tracks/effects |
| Timeline ruler, fixed playhead, time ticks | Missing; one seek slider | Scrollable/zoomable timeline with ruler and fixed playhead |
| Stacked video/PIP tracks | Missing; one sequential video playlist | True multi-track timeline and compositing |
| Audio/music tracks | Partial; picker and export sequence only | Multiple tracks, preview playback, waveform, trim/split/move, volume, fade, mute, keyframes |
| Voiceover recording / extract audio | Missing | Local recording and extraction workflows |
| Thumbnail filmstrips | Partial; one frame per clip card | Cached frame strips at timeline zoom level |
| Audio waveforms | Missing | Local waveform generation/cache |
| Drag clip reposition/reorder | Missing; move-left/right buttons only | Gesture-based drag, snapping, collision/ripple behavior |
| Trim handles on timeline | Partial; trim start/end sliders and set-boundary-at-playhead actions | Direct draggable in/out handles, snapping and frame-accurate feedback |
| Split at playhead | Working (basic) | Frame accuracy, snapping, multi-track split behavior |
| Duplicate/delete/undo/redo | Working (basic) for video clip list only | All edit operations and tracks in one undo history |
| Ripple delete / insert / append | Missing or incomplete | Explicit ripple/insert semantics |
| Constant clip speed | Working (basic); 0.25x–4x presets affect selected-clip preview and export; persisted | Expand range and add pitch handling, per-clip speed ramp curve and frame-accurate retiming |\n| Speed ramps | Missing in active editor | Curve editor, preset curves, interpolation and preview/export parity |
| Crop, rotate, flip, scale, position | Model only | Transform panel and renderer parity |
| Aspect ratios | Partial; Original, 16:9, 9:16, 1:1, 4:5 and 4:3 export center-crop presets; persisted | Live preview framing, fit/fill modes, custom ratios and background controls |\n| Canvas background | Missing | Color/blur/image background with preview/export parity |
| Clip volume and mute | Model only | Per-clip audio controls and mixed preview/export |
| Text overlays | Partial; one global single-line text field | Multiple layers, duration, style, transform, animation and preview |
| Image/sticker overlays | Model only | Layer import, positioning, duration and z-order |
| Transitions | Model only | Transition picker, adjustable duration and export parity |
| Filters and color adjustment | Model only | Live effect controls and export renderer |
| Keyframes / animation | Model only | Keyframe editor and interpolation |
| Export resolution/FPS/codec/bitrate | Missing from UI; fixed/default pipeline | Export settings sheet and device capability validation |
| Export progress and cancellation | Partial; status field only, no reliable progress/cancel | Progress polling, cancel, cleanup and recovery |
| Export to gallery and share | Working (basic) | Validate output metadata, all-track render and failure recovery |
| Project persistence | Partial; only clip URI/trim and music URI saved | Persist every project property, multiple projects, schema migrations |
| Device safe areas | Implemented via safeDrawingPadding | Verify on gesture and 3-button navigation devices |
| Responsive editing layout | Missing; vertically scrolling page | Portrait-first editor layout with reachable fixed controls and tablet adaptation |

## Current incremental implementation (2026-11-27)\n\n- Per-clip constant speed is now stored with the active clip record, restored from local preferences, reflected in preview playback, and applied to export using Media3 `EditedMediaItem.Builder.setSpeed`. Timeline duration and seeking account for the selected clip speed. This is not a speed curve and the current speed range is deliberately limited to 0.25x–4x.\n- Trim controls now include start/end sliders, Apply Trim, Set Start Here and Set End Here. These are functional controls but are not direct timeline drag handles.\n- Canvas presets are saved locally and applied as a center crop in export. The preview does not yet mirror the selected canvas framing, so canvas work is not considered complete.\n\n## Immediate correctness issues found

1. **The active editor is not backed by the project model.** `MainActivity` maintains a separate `EditClip` list. The richer `EditorProject` / `ProjectHistory` structures are unused. This creates two competing representations and means most declared model capabilities are inert.
2. **The music picker is not a preview audio track.** The selected local URI is included in the export composition, but there is no separate audio player/mixer in the preview, no waveform, no trim/volume/fade controls, and no multi-track audio editing.
3. **The title field is not a proper text layer.** It is a single global string applied to each exported video item; it has no timeline duration, positioning, style panel, or matching live preview.
4. **The timeline is not an editing timeline.** It is a slider plus horizontally scrolling cards. There is no ruler, zoom, fixed playhead over clips, draggable clips, or layered tracks.
5. **Export is not yet preview-parity export.** The export path composes the sequential video clips and optional music/title. It does not render the model's transforms, color, speed, transitions, image overlays, multiple tracks, or timed text layers.
6. **The screen is a scrolling control list, not a mobile editor workspace.** It lacks contextual bottom tool panels and dedicated focused sub-editors.

## Required implementation sequence

### Phase 1 — Editor shell and single source of truth
- Introduce a project ViewModel and make `EditorProject` the only project state.
- Build a project home and a portrait-first editor workspace: top bar, preview monitor, playback/time controls, ruler, timeline viewport, fixed playhead, track lanes, contextual bottom tool tray.
- Make timeline horizontal scrolling and zoom independent from the vertical screen; keep primary editing controls reachable above Android system navigation areas.
- Add instrumented smoke tests for project creation, media import, state restoration and navigation.

### Phase 2 — Real timeline core
- Video, audio, text and overlay lanes with clip blocks and thumbnails/waveforms.
- Gesture selection, drag/reorder/move, trim handles, split at playhead, duplicate, delete, ripple delete, snapping, zoom, fit, and frame stepping.
- One unified undo/redo history for every edit and persisted project state.

### Phase 3 — Core editing and local audio
- Image clips, crop/transform, aspect ratio, speed, clip volume/mute.
- Multiple local audio clips, preview mixer, trim/split/move, volume, fade in/out, waveform and voiceover.
- Keep all source assets local; no account, cloud asset library, AI or streaming music service.

### Phase 4 — Creative layers
- Multiple timed text and image/sticker layers, transforms, style controls, transitions, filters/color and keyframes.
- Do not expose an enabled tool until it works in both preview and export.

### Phase 5 — Export parity and validation
- Device-validated resolution/FPS/codec/quality settings, accurate progress, cancel, cleanup, gallery save and share.
- Automated unit/instrumented tests plus real-device acceptance tests for portrait/landscape, large files, unsupported codecs, interrupted exports, audio duration mismatch and project recovery.
- Compare preview and exported output for every supported edit type.

## Release gate

A feature is **done** only when it has a project-model representation, usable controls, correct timeline behavior, preview rendering, matching export rendering, undo/redo coverage, persistence, and a reproducible test. Do not mark this app as CapCut-equivalent until the full supported feature set passes real-device acceptance tests.

The goal is functional parity in an original ProEditStudio interface—not a pixel-for-pixel copy of CapCut's protected branding, artwork, or proprietary assets.
