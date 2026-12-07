# BoxVision — Mobile Visual Music-Video Studio

BoxVision transforms any photograph or illustration of a boombox, cassette deck, Hi-Fi stereo, or portable speaker into a hardware-reactive, audio-synchronized MP4 music video. Built from the ground up for compact one-handed phone screens, it pairs a precision touch-first calibration studio and deep Visual Lab with a complete native Kotlin OpenGL ES 3.0, FFT audio, AI/CV Auto-Map, and hardware MP4 export engine.

### User Review & Critical Decisions

> [!IMPORTANT]
> The following core product and architectural decisions were confirmed during clarification and govern the entire implementation:

- **Full Native Kotlin Engine + Redesigned UI**: Because the workspace starts from an empty template without legacy source files, we will implement the complete native Kotlin/Android engine (OpenGL ES 3.0 + 18 GLSL shaders, `MediaExtractor`/`MediaCodec`/`AudioTrack` 2048-pt Radix-2 FFT telemetry, Offline CV + `PixelGeometryRefiner`, and `EGL14`/`MediaCodec`/`MediaMuxer` MP4 export) alongside the redesigned Jetpack Compose Material 3 studio UI.
- **Auto-Map via Firebase AI Logic + Offline CV**: Cloud hardware detection will use **Firebase AI Logic** (`gemini-4-hydrogen` primary with `gemini-3.5-flash-lite` failover) guarded by App Check and explicit per-upload user consent, paired with a first-class deterministic on-device **Offline CV** analyzer (`Sobel` edge + radial circle voting + bezel scoring). During implementation, we will prompt for Firebase AI Logic provisioning before enabling live Gemini calls.
- **Bundled Offline Demo Project**: BoxVision will ship with a custom generated demo boombox illustration and a bundled playable synthesized audio loop so first-time users can explore live 60 FPS shader visuals, mapping handles, audio trimming, and MP4 export offline immediately.
- **Dark Studio Aesthetic + Selectable Accent Palettes**: The interface uses a deep graphite/obsidian dark studio canvas (`#0B0D11` / `#151922`) with Electric Cyan (`#00E5FF`) as the default identity accent, plus user-selectable Amber, Violet, Lime, and Warm Analog palettes.
- **Target Identity & Compliance**: App name **BoxVision**, `namespace` and `applicationId` set to `com.tushick.boxvision`, zero-permission Photo Picker + SAF for media import, `MediaStore` export to `Movies/BoxVision/`, and Google Play Creator Program compliance throughout.

---

### 1. Overview & Core Concept

- **What It Does**: Lets creators load a photo of any audio hardware, map its physical screens, speakers, meters, reels, LEDs, and overlay zones, customize audio-reactive GLSL visualizers across 18 themes and deep layer/color/DSP controls, trim and preview an audio track with real-time FFT telemetry, and export a deterministic H.264/HEVC MP4 video.
- **Target Audience / Persona**: Music producers, beatmakers, cassette/Hi-Fi enthusiasts, and social-media creators working primarily on compact smartphones (`320–393 dp` width) who want fast, tactile visual music videos without desktop software.
- **Key Value**: Replaces cramped desktop-style side panels with a canvas-first mobile studio featuring unambiguous mapping modes, a 2.5x–4x magnifier loupe, a directional fine-nudge pad, and granular per-layer visualizer customization.

---

### 2. User Experience & Visual Design

#### Key User Flows

1. **Library & Project Creation**
   - Launches directly into **Library** with the BoxVision wordmark, dominant **Create Project** CTA, search/sort bar, and large visual project cards displaying thumbnail, project title, last edited timestamp, track presence, and mapping status.
   - Includes the **Bundled Demo Project** ready to open offline, plus overflow actions (Open, Rename, Duplicate, Export Project JSON, Delete with confirmation) and recoverable missing-media relinking.
   - **Create Project** uses a compact staged sheet/flow: pick device photo (Photo Picker with automatic EXIF rotation & scaling up to `2048px`), optionally pick audio via SAF (`MP3`, `WAV`, `M4A`, `FLAC`, `OGG`, `AAC`—or skip), name project, and enter **Studio**.
2. **Studio Overview**
   - Large central OpenGL ES 3.0 live preview canvas framed to the hardware image aspect ratio.
   - Compact top bar: Back to Library, Project Title, Autosave status badge, Undo/Redo, and Overflow (Hardware Decals, Project Settings, Diagnostics/Logs).
   - Compact bottom playback strip (Play/Pause, elapsed/total time, track title) docked above a 4-destination bottom editor dock: **Map**, **Visuals**, **Audio**, **Export**.
3. **Map Workspace (Full-Screen Small-Screen Calibration)**
   - Maximizes canvas area between system bars and compact controls.
   - Explicit interaction modes via a clear segmented pill: **Select**, **Move**, **Add**, and **Precision** (camera locked, nudge pad + numeric coordinates active).
   - Gesture contract: two-finger pinch/drag zooms (`1.0x–5.0x`) and pans around focal point without altering geometry; one-finger drag moves a selected handle *only* in Move mode.
   - Supports all **11 baseline pin types** (primary + up to 4 extra pins per type) in a normalized `[0..1000] × [0..1000]` coordinate space:
     - *Quads (4 corners + convexity validation)*: Screen, Wave Display, EQ Meter, L/R RMS, L/R Peak, Progress.
     - *Circles (center + radius)*: Speaker, Notes.
     - *Anchors (center + visual radius)*: Reel, VU Meter, Power LED.
   - **Precision Aids**: 3x source-sampling magnifier loupe automatically positioned away from the active finger/edge, 4-direction D-pad with Coarse/Fine/Ultra-fine step toggle, exact X/Y/Radius numeric editor, grid/thirds/centerline guides, edge/circle snap toggles (`PixelGeometryRefiner`), isolate/hide/lock toggles, mono-speaker toggle (cleanly disables right speaker without phantom generation), and always-reachable Undo/Redo.
   - **Auto-Map Flow**: Offers **AI Auto-Map (Gemini)** (after explicit `AiUploadConsentDialog`) and **Offline CV** side-by-side, streams progress stages, previews detections with confidence markers for review/adjustment, and applies changes as a single undoable step.
   - Collapsible bottom inspector (`Collapsed`, `Half`, `Expanded`) and categorized/searchable pin tool tray (`Display`, `Hardware`, `FX`).
4. **Visuals — "Visual Lab" Workspace**
   - Top **Quick / Advanced** toggle with scrollable section tabs (**Themes**, **Layers**, **Color**, **React**, **Motion & FX**, **Type**, **Presets**) and a live preview strip pinned above controls.
   - **Themes**: Gallery of all **18 GLSL shader themes** across `EQ / RTA`, `Retro / Analog`, and `Scope / FX` with search, category chips, favorites, recently used, and per-region/global assignment.
   - **Layers**: Stack of hardware/overlay layers (Main Screen, Speaker Cones, Speaker Light Rings, Cassette Reels, VU Needle, Hardware Meters, Power LEDs, Progress Bar, Vector Music Notes, Metadata, Hardware Decals, Global Post-Processing) with visibility, lock, opacity, and clear fixed-render-order explanation.
   - **Color Lab**: Artwork swatch extraction (up to 6 dominant colors from the device photo), harmony generator (complementary, split-complementary, triadic, analogous), live photo eyedropper, Hex/RGB/HSL input, global accent lock (`accent_recolor` shader pass), and per-layer color overrides with contrast preview.
   - **React & Motion/FX**: Connects real telemetry (`Sub-bass`, `Bass`, `Mid`, `Treble`, `L/R RMS`, `L/R Peak`, `Spectral Flux / Transient`, `Playback Progress`) to real shader/physics uniforms (cone displacement, ring burst size/lifetime, bar density/attack/decay/smoothing/peak-hold, bloom, CRT scanlines, curvature, grain, vignette, chromatic aberration, reduced motion), with plain-language DSP tooltips.
   - **Type & Decals**: Title/artist visibility, font family/scale/weight/alignment, background plate, time/progress bar formatting, and glowing chassis **Hardware Decal Badges** (`REC ●`, `BASS BOOST`, `STEREO`, `DOLBY NR`, `POWER`, custom text).
   - **Quality & Presets**: `Eco`, `Balanced`, `Studio`, `Ultra` quality presets (plus continuous `35%–150%` FBO resolution scaling) and local JSON preset save/duplicate/rename/favorite/import/export + scoped resets.
5. **Audio Workspace**
   - Track card with SAF import, format/sample-rate/duration info, large Play/Pause transport, 160-bin peak waveform timeline, draggable trim-in/out handles, seamless loop toggle, selected duration readout, and a tabbed DSP telemetry inspector showing live 64-band FFT spectrum, stereo RMS/peak meters, and band energy readouts.
6. **Export Workspace**
   - Creator-intent quick presets (**Social Vertical 9:16**, **Wide Video 16:9**, **Square 1:1**, **High Quality**) followed by advanced controls: resolution (`720p`, `1080p`, `1440p`, `4K`), aspect ratio (`9:16`, `16:9`, `1:1`, `4:5`), framing (`Fit`, `Fill`, `Custom` pan/zoom), FPS (`24`, `30`, `60`, `120`), codec (`H.264/AVC`, `H.265/HEVC`), bitrate (`15/30/50 Mbps` or custom `1–120 Mbps`), and `AAC-LC` audio quality.
   - Runs real `MediaCodecList` hardware preflight before enabling an export configuration, explains unsupported ceilings with compatible alternatives, calculates estimated MP4 size from actual configured bitrates and trimmed duration, and executes deterministic off-screen `EGL14` + `MediaCodec` rendering inside a `dataSync` foreground service with live frame progress, cancellation, and Play/Share output actions to `Movies/BoxVision/`.

#### Visual Identity & Theme

- **Aesthetic Direction**: Anodized hardware rack meets precision creator studio—clean dark surfaces, crisp 1dp hairline borders, luminous accent indicators, and zero decorative clutter.
- **Color Palette & Mood**:
  - Background: `#0B0D11` (Deep Obsidian)
  - Workspace Surface: `#151922` (Anodized Slate)
  - Tool / Elevated Surface: `#1E2433` (Rack Graphite)
  - Primary Default Accent: `#00E5FF` (Electric Cyan), with user-selectable studio accent presets: Tungsten Amber (`#FFB000`), Synth Violet (`#B84DFF`), Telemetry Lime (`#10E88A`), and Warm Analog (`#FF6E40`).
  - Semantic Feedback: Success `#10E88A`, Warning `#FFB000`, Error `#FF3B5C` (always paired with icons/text, never color-only).
- **Typography & Hierarchy**:
  - Display / UI Labels: **Space Grotesk** (bundled locally via `font-util` in `res/font/`).
  - Telemetry / Coordinates / Timecodes / FPS: **JetBrains Mono** with tabular numerals (`tnum`) so live coordinate and time updates never jitter.
- **Component Styling & Layout**:
  - Material 3 dark color scheme with `12.dp`–`16.dp` card radii, `48.dp` minimum touch targets on all interactive controls and mapping handles, full `enableEdgeToEdge()` and `WindowInsets.safeDrawing` / `navigationBars` respect, and responsive adaptation across `320dp`, `360dp`, `393dp`, and tablet widths (using a supporting pane only on `Expanded` screens).
- **Interactive Feedback & Motion**:
  - Crisp `120–220 ms` spring transitions for sheets and mode switches, tactile mode indicators on the mapping canvas, and a **Reduced Motion** preference that dampens non-essential UI animations and strobe/particle intensity.

---

### 3. Key Product Decisions & Trade-Offs

- **Decision 1: Pure Kotlin OpenGL ES 3.0 + MediaCodec Engine vs. Placeholder Adapters**
  - *Chosen Approach*: Implement the complete OpenGL ES 3.0 shader pipeline, Radix-2 FFT audio engine, Offline CV analyzer, and `EGL14`/`MediaCodec` export engine directly in Kotlin.
  - *Why*: All required APIs (`GLES30`, `MediaExtractor`, `MediaCodec`, `MediaMuxer`, `AudioTrack`, `EGL14`, `Bitmap`) are native Android SDK APIs requiring zero C/C++ NDK code, fulfilling the user's choice for a genuinely functional end-to-end app rather than mock previews.
  - *Alternatives Considered*: Stubbing renderer/export interfaces for a later Android Studio merge; rejected because it leaves the user without live preview, audio reactivity, or MP4 export.

- **Decision 2: Firebase AI Logic (`Firebase.ai`) + Offline CV for Auto-Map**
  - *Chosen Approach*: Route cloud Auto-Map through `Firebase.ai` (`gemini-4-hydrogen` with `ThinkingLevel.LOW` + `gemini-3.5-flash-lite` failover) using structured JSON `Schema.obj(...)` and App Check, gated behind `AiUploadConsentDialog`, with a pure on-device `LocalBoomboxCvAnalyzer` + `PixelGeometryRefiner` always available offline.
  - *Why*: Eliminates client-side API key exposure while delivering two-pass hardware detection and deterministic edge/circle snapping even without internet connectivity.
  - *Alternatives Considered*: Requiring manual BYOK API keys in preferences; passed over in favor of Firebase AI Logic + App Check security.

- **Decision 3: Mode-Explicit Small-Screen Mapping UX**
  - *Chosen Approach*: Separate `Select`, `Move`, `Add`, and `Precision` modes, require two-finger pinch/drag for viewport zoom/pan (except in Precision mode where the camera locks), and keep a collapsible 3-snap-point inspector sheet.
  - *Why*: Eliminates accidental pin dragging when panning on `320–360 dp` phone screens and keeps handles reachable without obscuring the canvas.
  - *Alternatives Considered*: Single-mode canvas where tap/drag handles both pan and edit; rejected because fat-finger mis-taps corrupt mapped quad corners on compact screens.

- **Decision 4: Local-First Versioned JSON Persistence + Safe Migration**
  - *Chosen Approach*: Store projects, calibration geometry (`[0..1000]`), custom visualizer presets, and app preferences locally via versioned JSON + DataStore with atomic writes, bounded undo/redo history, and legacy schema migration (supporting old `com.boom.studio` / v1 project exports).
  - *Why*: Creators expect instant offline access without sign-in walls, plus reliable recovery from process death or missing media URIs.

---

### 4. Technical Architecture & Data Strategy *(Technical Reference)*

#### System Architecture & Pipeline

```text
┌────────────────────────────────────────────────────────────────────────────┐
│                Jetpack Compose M3 UI (Single Activity)                     │
│  Library  ·  Studio Overview  ·  Map Studio  ·  Visual Lab  ·  Audio/Export│
└─────────────────────────────────────┬──────────────────────────────────────┘
                                      │ Immutable StateFlow & Intents
┌─────────────────────────────────────▼──────────────────────────────────────┐
│                       ViewModels & Domain Repositories                     │
│  ProjectRepo (JSON v2 + Migration) · PresetRepo · SettingsDataStore        │
│  CalibrationController (Bounded Undo/Redo) · CrashLogger (Redacted)        │
└───┬──────────────────────┬───────────────────────┬─────────────────────┬───┘
    │                      │                       │                     │
    ▼                      ▼                       ▼                     ▼
┌──────────────┐  ┌──────────────────┐  ┌──────────────────┐  ┌──────────────┐
│ Auto-Map     │  │ Audio DSP Engine │  │ OpenGL ES 3.0    │  │ MP4 Export   │
│              │  │                  │  │ Live Renderer    │  │ Engine       │
├──────────────┤  ├──────────────────┤  ├──────────────────┤  ├──────────────┤
│ Firebase AI  │  │ MediaExtractor + │  │ BoomboxGLView    │  │ MediaCodec   │
│ Logic + App  │  │ MediaCodec PCM   │  │ 18 GLSL Shaders  │  │ Preflight    │
│ Check (2-Pass│  │ 2048-pt FFT      │  │ Homography Quads │  │ EGL14 Offscr │
│ w/ Consent)  │  │ 64-Band Spectrum │  │ Speaker Warp +   │  │ H.264 / HEVC │
│      +       │  │ Stereo RMS/Peak  │  │ Light Rings      │  │ + AAC-LC     │
│ Offline CV + │  │ 160-bin Waveform │  │ Bloom + Accent   │  │ Foreground   │
│ Edge/Circle  │  │ AudioTrack Loop  │  │ Composite Pass   │  │ Service      │
│ Refiner      │  │                  │  │                  │  │ (dataSync)   │
└──────────────┘  └──────────────────┘  └──────────────────┘  └──────────────┘
```

#### Data Model & State

- **BoxVisionProject (`schemaVersion = 2`)**: `id`, `name`, `createdAt`, `updatedAt`, `imageUri` (or bundled demo asset ID), `imageWidth`, `imageHeight`, `exifOrientation`, `audioUri` (or bundled demo audio), `audioMetadata` (title, artist, durationMs, mimeType), `trimStartMs`, `trimEndMs`, `loopEnabled`, `calibration: CalibrationData`, `visualConfig: VisualLabConfig`, `exportDefaults: ExportConfiguration`, `decals: List<HardwareDecal>`.
- **CalibrationData**: `deviceProfile` (`STEREO_BOOMBOX`, `MONO_SPEAKER`, `CASSETTE_DECK`, `HIFI_SYSTEM`, `CUSTOM`), `disableRightSpeaker: Boolean`, normalized `[0..1000] × [0..1000]` pins across all **11 types** (`Screen`, `Speaker`, `WaveDisplay`, `EqMeter`, `LrRms`, `LrPeak`, `Progress`, `Notes`, `Reel`, `VuMeter`, `PowerLed`), each with stable ID, label, `visible`, `locked`, primary/extra flag, and validated `QuadGeometry` / `CircleGeometry` / `AnchorGeometry`.
- **VisualLabConfig**: Active `themeId` (`01`..`18`), per-region theme overrides (for secondary display quads), `ColorLabConfig` (global accent, `accentLockEnabled`, artwork palette slots, per-layer overrides, gradient stops), `SpectrumConfig` (bar density, scale, frequency bounds, gain, attack, release, smoothing, peak hold/fall, stereo layout), `SpeakerPhysicsConfig` (sub-bass displacement, transient punch, ring size/lifetime/glow, L/R link), `AudioReactivityMappings`, `MotionFxConfig` (bloom, blur, scanlines, CRT curvature, grain, vignette, chromatic aberration, pixelation, reduced motion), `MetadataTypeConfig`, and `PreviewQualityTier` (`Eco`, `Balanced`, `Studio`, `Ultra`, or `35%–150%`).
- **AudioTelemetrySnapshot**: Published at audio frame rate on a dedicated non-UI buffer for the GL renderer (64 log-spaced spectrum bands, 36 wave bands, 128 scope samples, sub/bass/mid/high energy, spectral flux transient, L/R RMS & peak with falling peak caps) while throttled UI telemetry updates drive Compose meters without recomposition storms.

#### Interactive Component & State Mapping

- **Mapping Canvas**: Custom `PointerInput` gesture handler separates two-finger centroid zoom/pan from one-finger handle/quad dragging (`Move` mode) and corner placement (`Add` mode). Every mutation pushes a deep immutable `CalibrationData` snapshot onto a bounded `50`-step undo/redo stack.
- **Visual Lab Controls**: Instant state flow updates update GL uniforms (`uThemeParams`, `uAccentColor`, `uSpectrumTex`, `uBloomAmount`, `uFxFlags`) on the next GL frame (`requestRender`), while project persistence is debounced (`400ms`) off the main thread.
- **Auto-Map Consent & Review**: Clicking **AI Auto-Map** opens `AiUploadConsentDialog`; accepting invokes `VisionMapperRepository` (Pass 1 structured extraction -> Pass 2 critique refinement -> `PixelGeometryRefiner` edge/radial snapping) and populates a review overlay where users accept/tweak detections before committing an undoable map update. Choosing **Offline CV** runs `LocalBoomboxCvAnalyzer` + `PixelGeometryRefiner` on `Dispatchers.Default`.
- **Export Pipeline**: **Export** runs `EncoderCapabilityChecker` on `Dispatchers.Default` to validate `MediaCodecList` limits for the chosen `(resolution, aspect, fps, codec, bitrate)`. Starting an export launches `ExportForegroundService` (`foregroundServiceType="dataSync"`), driving `EGLExportContext` + deterministic `BoomboxGLRenderer` frame steps alongside `AudioDecoder`/`AudioEncoder` into `MediaMuxer` and writing the final MP4 via `MediaStore` to `Movies/BoxVision/`.

#### Key Sequences & External Integrations

- **Firebase AI Logic Provisioning & App Check**: Before writing Firebase AI Kotlin code, complete `show_aistudio_ui(ui_type = "firebase_setup", requested_products = ["ai_logic"])`, verify `GetFirebaseTos`, call `ProvisionFirebase`, verify `google-services.json` SHA-1, and wire `configureAppCheck(this, intent)` synchronously before `setContent` in `MainActivity.onCreate()`.
- **Media & Font Assets**: Install `Space Grotesk` and `JetBrains Mono` via `font-util` into `res/font/`; generate the custom **BoxVision** adaptive launcher icon and bundled demo boombox artwork via `generate_image`; synthesize a real PCM/WAV demo music loop bundled in `res/raw/` so offline playback, FFT telemetry, and MP4 export work immediately on launch.
