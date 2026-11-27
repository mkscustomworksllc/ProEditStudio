# ProEditStudio

Native, offline-first Android video editor. The product target is a polished, local-first editor with an iMovie-style workflow and a broad CapCut-class editing toolset, implemented with original code and assets.

## Product decisions

- **Local-first:** source media and projects remain on the device. No mandatory account, cloud project sync, cloud templates, or cloud asset library.
- **Optional local music:** users may import audio files already on their device or record voiceovers. There is no integrated streaming catalog or cloud music source.
- **Social export:** support common creator formats and presets for vertical, square, and landscape video, with configurable resolution, frame rate, codec, and quality where the device supports them.
- **Preview/export parity:** edits shown in the preview must be represented by the export pipeline. A visible control is not considered implemented until its edit is applied and exported correctly.
- **Original implementation:** use iMovie and CapCut as feature/workflow references without copying proprietary code, assets, or branding.

## Editing scope

### Project and timeline
- Multi-track video, audio, text, and image/overlay layers
- Clip import, append, insert, reorder, duplicate, delete, split, trim, ripple edits, and snapping
- Timeline zoom, thumbnails, playhead scrubbing, frame-accurate positioning
- Project save/reopen, autosave, undo, redo, and recovery

### Video and motion
- Crop, rotate, flip, resize, fit/fill, aspect ratio, picture-in-picture
- Speed, slow motion, freeze frame, reverse, speed ramps
- Keyframes for position, scale, rotation, opacity, and supported effect properties
- Transitions with adjustable duration

### Look and graphics
- Color correction, filters, blur, sharpen, vignette, and supported effects
- Multiple editable text/title/caption layers, styling, animation, stickers, and image overlays
- Chroma key and background/object tools where device-side implementation is feasible

### Audio (optional local assets only)
- Import local audio files, extract source-video audio, and record voiceovers
- Multiple audio tracks, trim/split/move, volume, fades, mute, and keyframed levels
- No integrated cloud music source or streaming catalog

### Export
- MP4 export with H.264 and device-supported H.265
- 720p, 1080p, 4K where supported; 24/30/60 fps where supported
- Bitrate/quality controls, progress, cancellation, error diagnostics, gallery save, and share intent

## Engineering status

The current APK is an early prototype, not feature complete. The editing data model and immutable timeline operation/history layer are being established before the rendering and interface layers are expanded. Each feature must be validated in both preview and rendered output before it is marked complete.

## Current implementation increment — multi-track editing core

The `TimelineEngine` now provides immutable operations for inserting/appending/moving/trimming/splitting/duplicating/deleting video clips; adding/moving/trimming/mixing/deleting audio clips; managing text and image-overlay layers; and applying video transform, speed, transition, color, aspect-ratio, export-setting, and playhead edits. Operations return project snapshots intended to be committed through `ProjectHistory`.

Unit tests cover split continuity, ripple deletion, insert behavior, audio mix clamping, and undo/redo. CI runs the unit test task before packaging.

**Important:** these are editing-model operations, not a claim that the corresponding UI, preview renderer, and export renderer are already integrated. The existing screen/export path is still an early prototype. Do not distribute this increment as the finished editor.
