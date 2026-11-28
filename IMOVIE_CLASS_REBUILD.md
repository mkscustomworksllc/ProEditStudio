# iMovie-Class Android Editor — Rebuild Plan

## Product and legal boundary
Build an original Android video editor with feature coverage and editing workflows comparable to iMovie. iMovie is a product reference only. Do not copy Apple's source code, icons, artwork, sounds, templates, exact screen compositions, typography treatments, branding, or other proprietary assets. Use original ProEditStudio visual language, icons, labels, animations, and interaction details. Reproduce general-purpose editing capabilities, not Apple's proprietary services or integrations.

The app remains local-first and free: no account requirement, cloud project sync, cloud asset catalog, AI features, or streaming music catalog. Users can import local media, import audio, and record voiceovers.

## Parity definition
A feature counts as implemented only when all four layers work: (1) interaction is usable and predictable; (2) the canonical project model stores correct timing and stable IDs; (3) preview playback/scrubbing shows the edit; and (4) export matches the preview. A passing Gradle build is necessary, not feature verification. Release gates include automated tests, media-render integration tests, save/reopen tests, export validation, and physical-device QA.

## Feature parity matrix

| Area | Required capabilities | Verification gate |
|---|---|---|
| Projects & media | New/open/rename/duplicate/delete; autosave/recovery; media browser; multi-select import; video/photo/audio import; missing-media handling | Create, save, force-stop, reopen, relink and recover |
| Preview & canvas | Responsive preview; play/pause; frame scrubbing; portrait/landscape/square/custom canvas; fit/fill; safe-area guides; fullscreen preview | Compare preview frame and dimensions against export |
| Primary timeline | Video/photo sequence; thumbnails; audio waveforms; multi-track lanes; pinch zoom; scroll; playhead; snapping; drag/drop reorder; insertion preview; auto-scroll | Gesture tests for reorder, insertion, trim and snapping |
| Clip editing | Select; split; trim both edges; ripple/non-ripple delete; duplicate; copy/paste; detach audio; freeze frame; reverse; speed; volume; mute; rotate; flip; crop; transform | Model/UI tests and rendered fixture comparisons |
| Transitions | Add/remove; duration adjustment; preview; cross-clip overlap; dissolve/fade/wipe/slide/zoom and feasible effects | Frame-by-frame render tests |
| Titles & overlays | Multiple text layers; typography; color, outline, shadow, alignment, placement, duration; image/sticker overlays; keyframes; ordering | Preview/export golden-frame tests |
| Audio | Multiple imported tracks; extracted source audio; voice recording; split/trim/move; gain; fades; mute; audio ducking/mix; keyframes; waveform | Audio duration, sync, gain and clipping tests |
| Visual effects | Exposure, brightness, contrast, saturation, temperature, tint, highlights, shadows, fade, vignette, sharpen, blur, chroma key where feasible | Deterministic rendered fixture tests |
| Animation | Position, scale, rotation, opacity keyframes; interpolation; speed ramps; transition curves | Timeline-to-frame sampling tests |
| Export | MP4; H.264; device-supported H.265; 720p/1080p/4K if supported; 24/30/60 fps if supported; quality/bitrate; progress; cancel; diagnostics; save/share | Physical-device export matrix; decode and verify dimensions, duration, audio and frame rate |
| Reliability | Undo/redo; project migration; large files; background/foreground; configuration changes; storage exhaustion; encoder fallback | Automated regression and long-project soak tests |

## Architecture reset

### Canonical project graph
EditorProject is the sole source of truth for media, timing, tracks, transforms, effects, text, overlays, audio, keyframes, transitions, canvas and export settings. Selection is a stable (TrackKind, layerId) reference, never a list index. UI state such as open panels is separate from authored project data.

### Editing session
All edits are transactions against immutable project snapshots. EditorSession owns selection and bounded undo/redo history. UI controls dispatch commands; they do not mutate parallel clip/audio/overlay lists. Persistence serializes the graph with explicit schema versions and migrations.

### Rendering
Use a shared render plan generated from the canonical project at a requested timeline time. Preview and export consume the same render semantics. Device playback surfaces may be optimized, but must not invent independent edit state. Unsupported effects must be visibly marked unsupported rather than silently approximated.

### Timeline UI
Separate composables for preview, ruler/playhead, each track lane, clip cells, trim handles, tool panels, media picker and export flow. Gesture logic belongs in testable controllers and maps pointer positions to timeline time using one viewport model.

### Export
Build export from the same render plan and capability-check resolution, frame rate and codec against the device. Use bounded bitrate defaults, explicit error classification, cancellable work, output validation and useful diagnostics. Never report success until the output is finalized and decodable.

## Delivery sequence and gates
- Gate 0 — Baseline: preserve current branch and signed build; create isolated rebuild branch.
- Gate 1 — State foundation: canonical session, stable selection, command transactions, history, schema migration and unit tests. Remove duplicate edit state from the activity.
- Gate 2 — Timeline interaction: multi-track rendering, thumbnails/waveforms, drag/drop, insertion preview, trim handles, snapping, zoom and auto-scroll.
- Gate 3 — Preview compositor: canvas framing, all visible tracks, synchronized playback/scrubbing, transforms and overlays.
- Gate 4 — Editing parity: clip operations, transitions, titles, overlays, audio, effects, keyframes and speed controls end-to-end.
- Gate 5 — Export parity: shared render semantics, supported format matrix, progress/cancel, output verification and device tests.
- Gate 6 — Product polish: project browser, media management, accessibility, performance, recovery, QA and final parity scorecard.

## Honest status
The inherited application is a prototype. Its timeline model contains useful operations, but the existing activity maintains parallel legacy state and separate preview/export paths. No feature is complete merely because its data model exists. The parity scorecard must identify complete, partial, unsupported and unverified capabilities separately.
