# CapCut-Class Editor Rebuild

## Product target

Rebuild ProEditStudio as a free, offline-first, native Android nonlinear video editor. Use CapCut as a workflow and feature-completeness reference, not as a source of code, artwork, branding, fonts, or other protected assets. The interface should feel familiar to mobile video editors: dark editing workspace, large preview, precise multi-track timeline, contextual bottom toolbars, and focused full-screen sub-editors.

No account, cloud project sync, cloud asset library, AI generation, online templates, or integrated streaming music catalog. All imported media, projects, thumbnails, and exports stay local unless the user explicitly shares an export through Android's share sheet.

## Rebuild rule

A tool is not complete because a button exists. Each feature must have:
1. A persistent project-model representation.
2. A visible and usable editor control.
3. Correct timeline/playhead behavior.
4. A preview implementation.
5. An export implementation matching the preview.
6. Undo/redo coverage.
7. A test or reproducible manual acceptance case.

Do not expose unfinished features as enabled controls.

## Target workspace

- Project home with create, reopen, rename, duplicate, and delete.
- Portrait-first editor workspace with top navigation, preview monitor, playback/step controls, time ruler, scrollable and zoomable multi-track timeline, fixed playhead, selected-clip handles, and contextual bottom tool tray.
- Timeline tracks for primary video, additional video/PIP, local audio/music, voiceover, text, and image/sticker overlays.
- Thumbnail strips and audio waveforms generated locally and cached.
- Multi-select, drag/reorder, insert, append, duplicate, split, delete, ripple delete, trim, snapping, and frame-accurate seeking.
- Context-sensitive clip tools; do not crowd the workspace with unrelated permanent controls.

## Editing feature acceptance scope

### Clip and timeline
- Import multiple videos and still images using Android's system document picker.
- Preserve persistent URI permissions and show helpful errors for unavailable files.
- Trim start/end with draggable handles and numeric/time feedback.
- Split exactly at the playhead; move clips by drag; reorder; duplicate; delete; ripple delete; undo/redo.
- Timeline horizontal scroll, pinch/plus-minus zoom, fit-to-project, track height, and playhead-follow behavior.
- Frame stepping and snapping to clip edges, playhead, and markers.

### Video
- Crop, rotate, flip, scale, position, fit/fill, opacity, volume, mute, and picture-in-picture.
- Playback speed presets and custom speed; slow motion; speed ramp; freeze frame; reverse where device-side processing is reliable.
- Multiple video layers with z-order and transform controls.
- Aspect ratio presets for 9:16, 16:9, 1:1, 4:5, 4:3, and original.

### Audio
- Import local audio; extract audio from video; record voiceover.
- Multiple audio tracks; trim, split, move, duplicate, volume, mute, fade in/out, and volume keyframes.
- Locally generated waveform and audio preview.
- No cloud music source. Users supply their own local audio.

### Text, overlays, and visual effects
- Multiple text layers with font, size, color, background, outline, shadow, alignment, position, duration, and animation.
- Local image/sticker overlays with transform, opacity, duration, and layer ordering.
- Transitions between adjacent clips with adjustable duration.
- Color adjustments and filters, with consistent preview/export rendering.
- Device-side chroma key and additional effects only where quality and performance can be validated.

### Export
- H.264 MP4 baseline; H.265 when supported.
- 720p, 1080p, and 4K only when supported by the device and source.
- 24/25/30/50/60 fps where supported.
- Quality/bitrate presets, audio mix, progress, cancellation, failure details, gallery save, and Android share sheet.
- Export must render all enabled tracks, transitions, timing, transforms, text, effects, and audio; never silently omit an edit.

## Architecture direction

- Jetpack Compose + Material 3 for a responsive editor interface and reusable tool panels.
- A single immutable EditorProject state exposed by a ViewModel; UI events dispatch explicit editing operations.
- Keep the existing EditorProject domain model as a starting point, but migrate the current parallel Uri/trim lists into the project model so there is one source of truth.
- Repository layer for project persistence, local media metadata, thumbnail cache, and waveform cache.
- Room for project/index metadata and versioned JSON serialization for complete edit state.
- Media3 ExoPlayer for playback; Media3 Transformer plus custom device-side GL/Canvas effects or a dedicated renderer for composition/export. Validate capabilities before promising support.
- Bounded undo/redo snapshots or command history, including every timeline and effect edit.
- Instrumented tests for media permissions, playback, timeline interactions, export, and recovery.

## Delivery phases

1. **Foundation:** Compose app shell, project repository, immutable state/ViewModel, media import, preview, and responsive editor layout.
2. **Timeline core:** true multi-track timeline, thumbnails, zoom/scroll, playhead, selection, trim, split, reorder, ripple delete, snapping, undo/redo.
3. **Core editing:** crop/transform, aspect ratio, speed, volume, mute, local audio tracks, voiceover.
4. **Creative tools:** text, image overlays, transitions, filters/color, keyframes, animation.
5. **Export parity:** compositing renderer, export settings, progress/cancel, audio mix, gallery/share.
6. **Polish and validation:** performance, accessibility, recovery, edge cases, device testing, regression suite.

## Release gate

A phase is not considered complete based on a successful Gradle build alone. It must pass its acceptance tests on a physical Android device, and preview/export parity must be demonstrated before shipping the feature. Version code must increase for every installable update.
