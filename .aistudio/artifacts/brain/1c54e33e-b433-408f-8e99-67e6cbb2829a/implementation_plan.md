# Song Metadata Customization & Mapped Artist/Title Overlays

Add editable **Title**, **Artist**, and **Album/Subtitle** metadata directly inside **Audio & Trim**, and introduce perspective-warped **Track Title**, **Artist**, and **Track Metadata** pins & floating overlays inside **Mapping** and the live OpenGL / MP4 export renderer.

---

## User Review & Critical Decisions

> [!IMPORTANT]
> All product behavior choices from clarification are locked in below. Review the flow and approve to begin implementation.

- **Confirmed Decision 1 — Editable Metadata Fields**: Users can customize **Title**, **Artist**, and **Album/Subtitle** in **Audio & Trim** (auto-populated from embedded audio tags on import when present, with instant editing and persistence).
- **Confirmed Decision 2 — Mapping Pin Types**: The Mapping pin tray adds three distinct quad pin types: **Track Title**, **Artist / Album**, and **Track Metadata** (combined Title + Artist + optional Album/Subtitle).
- **Confirmed Decision 3 — Mapped Overlay Visual Style**: Mapped metadata pins render as **transparent floating text directly over the boombox photo**, with a per-pin **optional backing plate** toggle & opacity/style controls so users can adapt legibility to bright brushed metal or dark cassette windows.
- **Confirmed Decision 4 — Main Screen Independence**: Mapped Title/Artist/Metadata pins remain **completely independent** from the Main Screen's built-in bottom glass pill, which continues to be controlled separately via **Visual Lab → Type & Quality**.

---

## 1. Overview & Core Concept

- **What It Does**:
  - Turns the static track card in **Audio & Trim** into an interactive metadata studio where creators can edit song **Title**, **Artist**, and **Album/Subtitle** with live persistence and undo/redo support.
  - Adds **Track Title**, **Artist**, and **Track Metadata** pins to **Mapping** so creators can place, perspective-warp, rotate-map, and preview song text anywhere on their hardware chassis (e.g., cassette label window, brushed faceplate, LCD strip, or floating corner overlay).
  - Synchronizes metadata edits across **Studio Live Preview**, **Visual Lab Full-Screen Preview**, **Mapping Live Mini-Preview**, and **MP4 Export**.
- **Target Audience / Persona**: Music producers, beatmakers, and visualizers who want clean track attribution either embedded onto physical hardware surfaces or floating cleanly over their visual stage.
- **Key Value**: Eliminates hardcoded/uneditable track labels and lets creators place crisp, perspective-matched typography anywhere on the hardware rather than being restricted to the Main Screen glass pill.

---

## 2. User Experience & Visual Design

### Key User Flows
1. **Editing Song Metadata in Audio & Trim**:
   - The existing top track card in **Audio & Trim** adds an inline **Edit Metadata** toggle (and clear editable fields directly on expand or inline) for **Title**, **Artist**, and **Album / Subtitle**, plus a quick **Reset to File Info** action when an imported track has embedded tags.
   - Edits update project state immediately (with autosave and Undo/Redo history) and reflect live in Studio, Visual Lab, and mapped overlays.
2. **Mapping Title, Artist & Metadata Pins & Overlays**:
   - Opening **Mapping → Pins & Tray** exposes three new items under the **Display / Overlay** filter: **Track Title**, **Artist**, and **Track Metadata**.
   - Tapping **+ Add** and tapping the photo (in normal or Full-Screen rotated Mapping) drops a crisp perspective **Quad** sized cleanly for text banners.
   - While mapping, the canvas draws both the quad outline/corner handles and a translucent **live text preview** inside the quad (`Title`, `Artist · Album`, or combined stack) so the user can align baselines to cassette labels or chassis trim by eye.
   - Selecting any metadata pin in **Inspector** reveals dedicated **Overlay Style** controls alongside Opacity/Lock/Visible:
     - **Backdrop**: `Transparent` (default) vs. `Soft Glass Plate` vs. `Dark LCD Plate`.
     - **Alignment**: `Left`, `Center`, `Right`.
     - **Include Album/Subtitle** toggle (on Artist and Track Metadata pins) and **Text Glow / Color** accent inheritance or override.
3. **Typography Independence**:
   - **Visual Lab → Type & Quality** continues governing the Main Screen's compact bottom glass pill independently, while shared font choice (`Space Grotesk`, `JetBrains Mono`, `System Sans`) and Color Lab accents cleanly style both Main Screen pills and mapped metadata pins unless overridden.

### Visual Identity & Theme
- **Aesthetic Direction**: Dark obsidian studio hardware UI (`ObsidianBg` `#0B0D12`, `SlateSurface` `#141923`, hairline borders, sharp M3 `ColorScheme` accents) paired with crisp anti-aliased typographic overlays rendered in bundled **Space Grotesk** and **JetBrains Mono**.
- **Mapped Text & Optional Plate Styling**:
  - *Transparent Floating Mode (default)*: High-contrast crisp typography with subtle soft drop-shadow/glow for clean readability directly on metallic or painted boombox surfaces without hiding hardware texture underneath.
  - *Optional Backing Plate*: When enabled per pin, draws a rounded dark translucent or frosted bezel plate tinted subtly by the active Color Lab accent (or pin override color) and pin opacity.
- **Accessibility & Touch Ergonomics**:
  - All inline buttons, edit toggles, alignment chips, backdrop selectors, and full-screen mapping corner handles preserve `48.dp` minimum touch targets, `WindowInsets.safeDrawing` safe areas, and meaningful `contentDescription` / `testTag` identifiers.

---

## 3. Key Product Decisions & Trade-Offs

- **Decision 1 — Perspective Quads vs. Simple Point Anchors**:
  - *Chosen Approach*: Represent **Track Title**, **Artist**, and **Track Metadata** as 4-corner **Quad** pins rather than point-only badges.
  - *Why*: Boombox photos are often shot at slight angles; 4-corner homography lets text sit convincingly flat on angled cassette doors, top trims, or VFD windows while still supporting quick Move/Nudge and Full-Screen rotation mapping.
  - *Alternatives Considered*: Extending point-only `HardwareDecal` markers, which cannot perspective-warp or integrate into Mapping's pin tray, Snap/Lock/Isolate, and Precision Nudge workflows.
- **Decision 2 — Transparent Default with Per-Pin Optional Backing Plate**:
  - *Chosen Approach*: Default new metadata pins to **Transparent Floating** text (no background box) with a per-pin option in the Mapping Inspector to turn on a **Soft Glass** or **Dark LCD** plate.
  - *Why*: Matches the user's preference for transparent floating text while preventing unreadable text over busy speaker grilles or chrome trim when a plate is needed.
- **Decision 3 — Unified Project Schema Backward Compatibility**:
  - *Chosen Approach*: Add optional `album` to audio metadata and optional per-pin overlay styling properties with safe defaults during JSON deserialization.
  - *Why*: Existing saved projects and presets deserialize cleanly without breaking or losing calibration geometry.

---

## 4. Technical Architecture & Data Strategy *(Technical Reference)*

```
┌─────────────────────────────────────────────────────────────────────────┐
│                         Project & State Layer                           │
│  AudioMetadata (title, artist, album)                                   │
│  PinType: TRACK_TITLE | ARTIST | METADATA_CARD (Quad pins)              │
│  PinOverlayStyle (transparent / soft-glass / dark-lcd, align, album)    │
└───────────────┬─────────────────────────────────────────┬───────────────┘
                │                                         │
                ▼                                         ▼
┌───────────────────────────────┐       ┌─────────────────────────────────┐
│     Audio & Trim Screen       │       │     Mapping Workspace & Stage   │
│ - Inline Metadata Editor Card │       │ - Tray: + Title / Artist / Card │
│ - Title / Artist / Album      │       │ - Canvas: Quad handles + live   │
│ - Reset to detected track tag │       │   perspective text preview      │
│ - Instant autosave + Undo/Redo│       │ - Inspector: Plate, Align, Color│
└───────────────────────────────┘       └─────────────────┬───────────────┘
                                                          │
                                                          ▼
┌─────────────────────────────────────────────────────────────────────────┐
│                    OpenGL ES 3.0 & MP4 Export Pipeline                  │
│  MetadataBitmapBuilder (cached typography + optional plate rasterizer)  │
│  ├─► Slot/Pass: Main Screen Pill (unchanged, controlled by Visual Lab)  │
│  └─► Pin Quad Pass: uPinMetaTex + homography warp + uRotate90 support   │
└─────────────────────────────────────────────────────────────────────────┘
```

- **Data Model & State**:
  - `AudioMetadata` gains an `album: String = ""` field (populated from `METADATA_KEY_ALBUM` during audio import when available, serialized with backward-compatible fallback).
  - `PinType` adds `TRACK_TITLE`, `ARTIST`, and `METADATA_CARD` (`PinGeometryKind.QUAD`, `PinCategory.DISPLAY`, `allowPrimaryDelete = true`, max 4 each).
  - Each `CalibrationPin` carries optional overlay styling metadata (`PinOverlayStyle` with backdrop mode, text alignment, show-album flag, and optional custom text/glow tint), serialized cleanly with safe defaults for existing pins.
- **Interactive Component & State Mapping**:
  - **Audio & Trim**: Updating Title, Artist, or Album triggers `StudioViewModel` project mutation with debounced/committed Undo snapshot + autosave and immediately refreshes displayed headers and GL textures.
  - **Mapping Workspace & Canvas**: Mapping's tray search/category filter includes the 3 new metadata pin types; tapping places a horizontally proportioned Quad; the Mapping canvas renders live fitted text labels inside those quads (respecting 90°/180°/270° temporary workspace rotation); the Inspector tab exposes backdrop/alignment/album controls and per-pin color/opacity sliders.
- **OpenGL & Export Rendering**:
  - A dedicated cached high-DPI bitmap rasterizer draws crisp `Space Grotesk` / `JetBrains Mono` typography (with optional soft-glass or dark-LCD backing plate) keyed by project metadata, typography settings, and per-pin style signature.
  - During the Quad shader pass, `TRACK_TITLE`, `ARTIST`, and `METADATA_CARD` quads sample this cached texture through the existing `uInvHomography` + `uRotate90` pipeline, guaranteeing identical appearance across live Studio preview, Visual Lab full-screen (vertical & horizontal), Mapping mini-preview, and deterministic MP4 video exports.
