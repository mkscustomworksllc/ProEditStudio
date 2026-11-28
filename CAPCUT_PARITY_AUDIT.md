# ProEditStudio — CapCut Feature Parity Audit

Audit baseline: branch `capcut-class-rebuild`, commit `baaef8d7d9f6a14c0ace536afba633104df43ebc`.
Method: static source review of the Android UI, editor model, timeline engine, render planner, and unit tests. This is not a claim of device-level QA. The current Android CI workflow completed successfully and uploaded an APK, but a successful compile does not prove editor behavior.

## Parity standard

A feature is complete only when the same user action works in the UI, updates the canonical project model, immediately appears in preview, survives save/reopen and undo/redo, and produces the same result in export. Controls that only update legacy screen state, labels, or a partial preview are not end-to-end implementations.

The goal is functional parity with the editing workflow and capabilities of CapCut's mobile editor, using original ProEditStudio UI/assets and local/offline media. CapCut trademarks, proprietary assets, cloud services, AI services, and licensed music integrations are out of scope.

## Findings by feature area

| Feature / workflow | Current implementation observed | Parity assessment | Required correction |
|---|---|---|---|
| Import multiple video/image clips | Android document picker; media appended to a legacy clip list and reconciled into primary project track | Partial | Make import write directly to canonical project; support insert-at-playhead, multi-select ordering, missing-media recovery and reliable persisted URI permissions |
| Main preview | Media3 PlayerView plays a compatibility playlist; secondary video tracks use separate players; overlay/text preview is separately composed in Compose | Partial / architecture risk | One timeline clock and one compositor for all video, image, text, and overlay layers; preview must render exactly the same timeline state as export |
| Timeline clip selection | Tap/long-press selects a lane clip and seeks | Partial | Selection must be typed and stable across every track; inspector must bind to the selected layer, not global legacy selection |
| Drag/reorder primary video | Long-press drag; movement applied on release; primary track insertion engine pushes clips into sequence | Partial | Show live dragged clip, insertion target/ghost, auto-scroll at edges, snap feedback, reliable cancel/drop, preserve selection and playhead |
| Move video to another track | Vertical drag delta is converted to a track index | Partial | Use explicit target-track hit testing and preview; support intentional overlapping PIP placement and track creation |
| Drag audio/text/overlay | Lane callbacks exist for move and trim | Partial | Same live drag/drop interaction and track-aware inspector as video; ensure no stale index when sorting/reordering |
| Timeline thumbnails | Up to three extracted frames per video clip, asynchronously loaded | Partial | Filmstrip density should scale with zoom/clip width; cache frames; handle image assets and URI failures; avoid repeated expensive decoding during scroll |
| Timeline ruler / playhead | Shared horizontal scroll state and playhead marker; a separate slider seeks | Partial | Direct scrubbing on ruler/track area, frame stepping, snapping guides, accurate playhead-to-source mapping, no scroll/playhead gesture conflict |
| Split | Timeline engine can split video/audio/text/overlay; visible Split action calls a legacy-player-based video split | Partial / incorrect for non-primary selection | Split the selected layer at the canonical playhead; handle every supported layer type; preserve source offsets, speed curves, transitions, keyframes, audio fades and selection of right segment |
| Trim video | Edge handles and source-in/out sliders; model supports speed-aware edge trim | Partial | Add touch-sized trim handles, live trim preview, frame-accurate boundaries, correct slip/roll/ripple modes and selected-track behavior |
| Trim audio | Model edge trim exists and lane callbacks call it | Partial | Add selected-audio inspector, waveform, source preview, fade handles, gain controls and undo/redo verification |
| Ripple edit | Toggle is present; current move callback applies ripple only for secondary video-track moves; primary track reorder always inserts | Incomplete | Implement explicit ripple/overwrite/insert modes consistently across video, audio, text, overlays and markers |
| Delete / duplicate | Primary video actions and engine operations exist; audio/text/overlay operations exist in engine | Partial | Contextual actions must target selected layer and offer ripple vs leave-gap behavior; duplicates must preserve correct layer timing and source state |
| Audio import / music / voiceover | Local audio picker, voice recording, basic volume and fade state, audio model and render planner | Partial | Make audio tracks canonical; implement waveform, trim/split/move, independent fades, gain/keyframe automation, track mute/solo, extracted audio lifecycle and sync |
| Audio playback mix | Separate audio player paths and legacy audio URI/volume arrays coexist with canonical audio tracks | Architecture risk | Replace parallel audio state with project-backed audio playback; preview/export mix must match |
| Text layers | Text layer model, timeline timing, transforms, opacity keyframes; screen controls edit one global text value | Partial | Multi-text-layer creation and selection, fonts, alignment, fill, outline, shadow, background, spacing, animation presets, z-order and direct on-canvas manipulation |
| Image overlays / stickers | Image picker and overlay model; UI state currently centers on one global image URI/bitmap/scale/alpha | Partial | Multiple independently timed image/sticker layers, per-layer transform and styling, direct canvas handles, z-order and complete persistence |
| PIP / multi-video | Secondary video tracks and basic size/opacity sliders; separate ExoPlayer per layer | Partial | Unified compositor, independent source trim/audio, crop/fit, blend/position controls, layer ordering, masks and stable sync under seek/scrub/export |
| Transform / crop / rotate | Pinch/rotate/pan gestures and sliders; basic crop inset and scale/rotation effects | Partial | Selected-layer hit testing and visible transform bounds/handles; independent X/Y scale, anchor/pivot, precise crop frame/aspect and preview/export parity |
| Speed | Preset speeds and a two-point midpoint speed ramp; speed curve model and source-time mapping | Partial | Editable multi-point speed curve with curve handles, pitch preservation, optical-flow option if feasible, reverse rendering and speed-aware audio behavior |
| Transitions | Fade/dissolve/slide/zoom and wipe enum; dissolve overlaps clips; wipe is explicitly a scale-reveal approximation | Partial | Transition picker, duration handles and true compositor implementations for wipe/directional masks/blur/zoom; preview/export consistency |
| Color / filters / effects | Brightness, contrast, basic grayscale/invert, crop and scale/rotate | Basic only | Expand to proper filter/effect stack, saturation, temperature, highlights/shadows, HSL, LUT support, blur, sharpen, vignette, masks and effect keyframes |
| Keyframes | Video transform/opacity keyframes; text/image opacity keyframes | Partial | Per-property keyframe UI on timeline, keyframe navigation/easing, selected text/overlay transforms, audio volume automation, keyframe copy/paste and interpolation controls |
| Canvas / aspect ratio | Aspect-ratio state and export crop; UI explicitly says preview framing/background controls pending | Incomplete | Live preview canvas with fit/fill/blur/solid/custom background; aspect-ratio changes must update preview and export identically |
| Export | Media3 composition/export path; basic 720p/1080p and 24/30/60 UI; H.264 local export | Partial | Configurable H.264/H.265, bitrate, resolution/frame-rate presets, audio codec/sample rate, progress/cancel/retry, device-safe encoder fallback and export validation |
| Project save / reopen | Project JSON persistence and project manager; compatibility state is rebuilt from canonical project | Partial / architecture risk | Persist one canonical graph only; restore every setting/media permission; autosave/restore and missing-source relink; round-trip integration tests |
| Undo / redo | Legacy snapshots plus project history both exist | Architecture risk | One transaction/history system for every edit, including selected IDs, all tracks, export/canvas settings and audio state |
| Timeline navigation / editing ergonomics | Horizontal scroll, zoom, ruler, multiple rows, contextual tool tabs | Basic / partial | CapCut-style compact bottom tool dock, selected clip contextual tray, direct scrubbing, frame step, magnetic snapping, auto-scroll, track labels, waveform/filmstrip and responsive sizing |

## Highest-priority correctness blockers

1. **Two editing state systems coexist.** `clipState`, `audioTrackUris`, and global overlay fields are reconciled into `EditorProject` by `buildProjectModel()`. Other actions mutate `EditorProject` directly. This can make preview, inspector, undo, persistence, and export disagree.
2. **Preview is not a single compositor.** The primary PlayerView, secondary ExoPlayers, and Compose text/image overlays are separate rendering paths. Export uses the project composition planner. This is a direct source of preview/export mismatch.
3. **Layer selection is not consistently honored.** The timeline can select audio/text/overlay layers, but several inspectors and actions still resolve the primary `selectedClip` or one global `overlayText` / `overlayImageUri`. A selected non-primary layer can therefore show or modify the wrong object.
4. **Split is tied to the primary ExoPlayer playlist.** The model supports split operations on all layer types, but the UI split action reads the primary player's current media item and local position. It is not a selected-layer split at the canonical playhead.
5. **Timeline dragging is a release-time delta operation.** There is no insertion/drop target preview, no edge auto-scroll, and cross-track selection is inferred from vertical drag distance rather than actual row hit testing.
6. **Audio has parallel state.** Legacy audio arrays and canonical audio tracks coexist; timeline lane operations and older audio controls do not consistently share a single source of truth.
7. **Text and image tools are effectively single-layer editors.** The data model allows multiple layers, but UI state and preview binding center on one global text/image selection.
8. **Canvas framing is incomplete.** The UI itself acknowledges that aspect ratio is applied only on export, not in the preview.
9. **Some named effects are approximations.** Wipe is a directional scale proxy, not a true wipe mask; speed ramp is only a two-point midpoint ramp; filters are limited to grayscale and invert.
10. **Existing automated tests are model-level tests.** There are 37 TimelineEngine tests, but they do not verify Compose gestures, player synchronization, project save/reopen, real media rendering, or export parity on Android devices.

## Delivery gates

- **Gate 1 — Single source of truth:** migrate all UI actions and playback state to `EditorProject`; remove legacy reconciliation paths.
- **Gate 2 — Editing interaction:** rebuild selection, drag/drop, trim, split, scrub, snapping, ripple and track operations around stable layer IDs and one timeline coordinate system.
- **Gate 3 — Unified compositor:** preview and export consume the same render plan, including transforms, effects, transitions, overlays, text and audio.
- **Gate 4 — Complete contextual tools:** multi-layer text/image/audio inspectors, keyframes, transitions, speed curves, effects and canvas.
- **Gate 5 — Verification:** unit tests plus instrumented UI tests with sample media; save/reopen round trips; preview/export frame and audio comparison; test multiple aspect ratios, codecs and long timelines.

A feature must not be marked complete based on source code presence alone. It must pass its UI interaction, model, preview, persistence, undo/redo and export checks.
