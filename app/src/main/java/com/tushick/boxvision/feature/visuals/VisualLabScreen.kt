package com.tushick.boxvision.feature.visuals

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.core.ui.components.PrecisionSliderRow
import com.tushick.boxvision.core.ui.components.RackCard
import com.tushick.boxvision.core.ui.components.StudioDestination
import com.tushick.boxvision.core.ui.components.StudioEditorDock
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import com.tushick.boxvision.engine.graphics.BoomboxGLPreview
import com.tushick.boxvision.engine.graphics.ProgressBarBitmapBuilder
import com.tushick.boxvision.feature.studio.StudioViewModel
import kotlinx.coroutines.launch

private enum class VisualLabTab(val label: String) {
  THEMES("Themes"),
  LAYERS("Layers"),
  COLOR("Color"),
  REACT("React"),
  MOTION_FX("Motion & FX"),
  TYPE_QUALITY("Type & Quality"),
  PRESETS("Presets")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VisualLabScreen(
  viewModel: StudioViewModel,
  onBack: () -> Unit,
  onNavigateDestination: (StudioDestination) -> Unit
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val audioState by viewModel.audioUiState.collectAsStateWithLifecycle()
  val project = uiState.project

  var activeTab by remember { mutableStateOf(VisualLabTab.THEMES) }
  var advancedMode by remember { mutableStateOf(false) }
  var previewCollapsed by remember { mutableStateOf(false) }
  var isPreviewFullScreen by rememberSaveable { mutableStateOf(false) }
  var isHorizontalFullScreen by rememberSaveable { mutableStateOf(false) }
  var fullScreenFramingMode by rememberSaveable { mutableStateOf(ExportFramingMode.FIT) }
  var showFullScreenHud by remember { mutableStateOf(true) }
  var pendingThemeSwitch by remember { mutableStateOf<VisualizerThemeSpec?>(null) }

  BackHandler(enabled = isPreviewFullScreen) {
    isPreviewFullScreen = false
  }

  Scaffold(
    containerColor = if (isPreviewFullScreen) Color.Black else BoxVisionColors.ObsidianBg,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      if (!isPreviewFullScreen) {
        TopAppBar(
          colors = TopAppBarDefaults.topAppBarColors(containerColor = BoxVisionColors.ObsidianBg),
          navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag("visuals_back_button")) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Studio")
            }
          },
          title = { Text("Visual Lab", style = MaterialTheme.typography.titleMedium) },
          actions = {
            FilterChip(
              selected = advancedMode,
              onClick = { advancedMode = !advancedMode },
              label = { Text(if (advancedMode) "Advanced" else "Quick", maxLines = 1) },
              modifier = Modifier.padding(end = 4.dp).testTag("visuals_advanced_toggle")
            )
            IconButton(onClick = viewModel::undo, enabled = uiState.canUndo) {
              Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
            }
            IconButton(onClick = viewModel::redo, enabled = uiState.canRedo) {
              Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
            }
          }
        )
      }
    },
    bottomBar = {
      if (!isPreviewFullScreen) {
        StudioEditorDock(
          activeDestination = StudioDestination.VISUALS,
          onSelect = onNavigateDestination
        )
      }
    }
  ) { innerPadding ->
    if (project == null) {
      Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
      }
      return@Scaffold
    }

    val cfg = project.visualConfig
    if (isPreviewFullScreen) {
      val trimStart = audioState.trimStartMs
      val trimEnd = audioState.trimEndMs.takeIf { it > trimStart }
        ?: audioState.durationMs.takeIf { it > trimStart }
        ?: project.audioMetadata.durationMs.coerceAtLeast(trimStart + 1000L)
      val effectivePos = audioState.positionMs.coerceIn(trimStart, trimEnd)
      val spanMs = (trimEnd - trimStart).coerceAtLeast(1L)
      val sliderValue = ((effectivePos - trimStart).toFloat() / spanMs).coerceIn(0f, 1f)

      BoxWithConstraints(
        modifier = Modifier
          .fillMaxSize()
          .background(Color.Black)
      ) {
        val rotatePreview90 = isHorizontalFullScreen && maxWidth < maxHeight

        if (uiState.hardwareBitmap != null) {
          BoomboxGLPreview(
            project = project,
            hardwareBitmap = uiState.hardwareBitmap,
            telemetryEngine = viewModel.audioController.telemetryEngine,
            isPlaying = audioState.isPlaying,
            positionMs = audioState.positionMs,
            reducedMotionOverride = uiState.preferences.reducedMotion,
            framingMode = fullScreenFramingMode,
            renderScaleOverride = 1.0f,
            rotate90 = rotatePreview90,
            modifier = Modifier
              .fillMaxSize()
              .testTag("visuals_fs_preview")
          )
        } else {
          Text(
            text = "Loading hardware artwork…",
            style = MaterialTheme.typography.bodyMedium,
            color = BoxVisionColors.TextSecondary,
            modifier = Modifier.align(Alignment.Center)
          )
        }

        // Tap anywhere on the preview to toggle HUD controls visibility
        Box(
          modifier = Modifier
            .fillMaxSize()
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null
            ) {
              showFullScreenHud = !showFullScreenHud
            }
        )

        AnimatedVisibility(
          visible = showFullScreenHud,
          enter = fadeIn(),
          exit = fadeOut(),
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
        ) {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(12.dp)
          ) {
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = BoxVisionColors.ObsidianBg.copy(alpha = 0.86f),
              border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
              modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .widthIn(max = 620.dp)
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                Column(modifier = Modifier.weight(1f).padding(start = 6.dp)) {
                  Text(
                    text = VisualizerCatalog.findById(cfg.themeId).name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                  Text(
                    text = "${if (isHorizontalFullScreen) "Horizontal" else "Vertical"} · ${fullScreenFramingMode.name}",
                    style = MonoNumericStyle,
                    color = BoxVisionColors.TextSecondary,
                    maxLines = 1
                  )
                }
                FilledTonalButton(
                  onClick = { isHorizontalFullScreen = !isHorizontalFullScreen },
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                  modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("visuals_fs_orientation_button")
                ) {
                  Icon(
                    imageVector = Icons.Filled.ScreenRotation,
                    contentDescription = if (isHorizontalFullScreen) "Switch to vertical full-screen preview" else "Switch to horizontal full-screen preview",
                    modifier = Modifier.size(18.dp)
                  )
                  Spacer(Modifier.width(6.dp))
                  Text(
                    text = if (isHorizontalFullScreen) "Horiz" else "Vert",
                    maxLines = 1
                  )
                }
                IconButton(
                  onClick = {
                    fullScreenFramingMode = if (fullScreenFramingMode == ExportFramingMode.FIT) {
                      ExportFramingMode.FILL
                    } else {
                      ExportFramingMode.FIT
                    }
                  },
                  modifier = Modifier
                    .size(48.dp)
                    .testTag("visuals_fs_framing_button")
                ) {
                  Icon(
                    imageVector = if (fullScreenFramingMode == ExportFramingMode.FILL) Icons.Filled.FitScreen else Icons.Filled.AspectRatio,
                    contentDescription = if (fullScreenFramingMode == ExportFramingMode.FIT) "Switch to Fill framing" else "Switch to Fit framing"
                  )
                }
                IconButton(
                  onClick = { isPreviewFullScreen = false },
                  modifier = Modifier
                    .size(48.dp)
                    .testTag("visuals_fs_exit_button")
                ) {
                  Icon(Icons.Filled.FullscreenExit, contentDescription = "Exit full screen")
                }
              }
            }

            Surface(
              shape = RoundedCornerShape(16.dp),
              color = BoxVisionColors.ObsidianBg.copy(alpha = 0.86f),
              border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
              modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .widthIn(max = 560.dp)
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                FilledIconButton(
                  onClick = viewModel.audioController::togglePlayPause,
                  modifier = Modifier
                    .size(48.dp)
                    .testTag("visuals_fs_play_pause")
                ) {
                  Icon(
                    imageVector = if (audioState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (audioState.isPlaying) "Pause" else "Play"
                  )
                }
                Text(
                  text = ProgressBarBitmapBuilder.formatTimestamp(effectivePos - trimStart),
                  style = MonoNumericStyle,
                  color = BoxVisionColors.TextPrimary
                )
                Slider(
                  value = sliderValue,
                  onValueChange = { frac ->
                    viewModel.audioController.seekTo(trimStart + (spanMs * frac).toLong())
                  },
                  modifier = Modifier
                    .weight(1f)
                    .testTag("visuals_fs_seek_slider")
                )
                Text(
                  text = ProgressBarBitmapBuilder.formatTimestamp(spanMs),
                  style = MonoNumericStyle,
                  color = BoxVisionColors.TextSecondary
                )
              }
            }
          }
        }
      }
      return@Scaffold
    }

    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .padding(horizontal = 12.dp)
    ) {
      // Collapsible live preview strip
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = BoxVisionColors.SlateSurface,
        border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
        modifier = Modifier
          .fillMaxWidth()
          .height(if (previewCollapsed) 44.dp else 178.dp)
      ) {
        Box(modifier = Modifier.fillMaxSize()) {
          if (!previewCollapsed && uiState.hardwareBitmap != null) {
            BoomboxGLPreview(
              project = project,
              hardwareBitmap = uiState.hardwareBitmap,
              telemetryEngine = viewModel.audioController.telemetryEngine,
              isPlaying = audioState.isPlaying,
              positionMs = audioState.positionMs,
              reducedMotionOverride = uiState.preferences.reducedMotion,
              modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
            )
            Box(
              modifier = Modifier
                .fillMaxSize()
                .clickable(
                  interactionSource = remember { MutableInteractionSource() },
                  indication = null
                ) {
                  showFullScreenHud = true
                  isPreviewFullScreen = true
                }
            )
          } else if (previewCollapsed) {
            Text(
              text = "Preview Collapsed (${VisualizerCatalog.findById(cfg.themeId).name})",
              style = MaterialTheme.typography.labelMedium,
              color = BoxVisionColors.TextSecondary,
              modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp)
            )
          }
          Row(
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
          ) {
            IconButton(
              onClick = viewModel.audioController::togglePlayPause,
              modifier = Modifier.size(48.dp)
            ) {
              Icon(
                if (audioState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (audioState.isPlaying) "Pause" else "Play"
              )
            }
            IconButton(
              onClick = {
                previewCollapsed = false
                showFullScreenHud = true
                isPreviewFullScreen = true
              },
              modifier = Modifier.size(48.dp).testTag("visuals_preview_fullscreen_button")
            ) {
              Icon(
                Icons.Filled.Fullscreen,
                contentDescription = "Watch preview in full screen"
              )
            }
            IconButton(
              onClick = { previewCollapsed = !previewCollapsed },
              modifier = Modifier.size(48.dp)
            ) {
              Icon(
                if (previewCollapsed) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                contentDescription = "Collapse or expand live preview"
              )
            }
          }
        }
      }

      uiState.statusBanner?.let { banner ->
        Spacer(Modifier.height(6.dp))
        RackCard(
          borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
          modifier = Modifier.fillMaxWidth().testTag("visuals_status_banner")
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(
              banner,
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.weight(1f)
            )
            IconButton(
              onClick = viewModel::clearBanner,
              modifier = Modifier.size(48.dp)
            ) {
              Icon(Icons.Filled.Close, contentDescription = "Dismiss")
            }
          }
        }
      }

      Spacer(Modifier.height(8.dp))

      @Composable
      fun VisualLabTabRow() {
        LazyRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.fillMaxWidth()
        ) {
          items(VisualLabTab.entries) { tab ->
            FilterChip(
              selected = tab == activeTab,
              onClick = { activeTab = tab },
              label = { Text(tab.label, maxLines = 1) },
              modifier = Modifier.testTag("visuals_tab_${tab.name.lowercase()}")
            )
          }
        }
      }

      if (!uiState.preferences.oneHandedMode) {
        VisualLabTabRow()
        Spacer(Modifier.height(8.dp))
      }

      Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
        when (activeTab) {
          VisualLabTab.THEMES -> ThemesTabContent(
            config = cfg,
            favoriteThemeIds = uiState.preferences.favoriteThemeIds,
            recentThemeIds = uiState.preferences.recentThemeIds,
            onRequestThemeSelect = { spec ->
              if (cfg.colorLab.accentLocked) {
                viewModel.selectTheme(spec.id, keepCustomSettings = true)
              } else {
                pendingThemeSwitch = spec
              }
            },
            onToggleFavorite = viewModel::toggleFavoriteTheme
          )
          VisualLabTab.LAYERS -> LayersTabContent(
            config = cfg,
            onUpdateLayer = { updated ->
              viewModel.updateVisualConfig { c ->
                c.copy(layers = c.layers.map { if (it.layerId == updated.layerId) updated else it })
              }
            }
          )
          VisualLabTab.COLOR -> ColorLabTabContent(
            config = cfg,
            hardwareBitmap = uiState.hardwareBitmap,
            onUpdateColorLab = { nextLab -> viewModel.updateVisualConfig { it.copy(colorLab = nextLab) } },
            onResetColor = { viewModel.updateVisualConfig { it.copy(colorLab = ColorLabConfig()) } }
          )
          VisualLabTab.REACT -> ReactTabContent(
            config = cfg,
            advancedMode = advancedMode,
            onUpdateConfig = { transform -> viewModel.updateVisualConfig(transform = transform) }
          )
          VisualLabTab.MOTION_FX -> MotionFxTabContent(
            fx = cfg.motionFx,
            advancedMode = advancedMode,
            onUpdateFx = { nextFx -> viewModel.updateVisualConfig { it.copy(motionFx = nextFx) } },
            onResetFx = { viewModel.updateVisualConfig { it.copy(motionFx = MotionFxConfig()) } }
          )
          VisualLabTab.TYPE_QUALITY -> TypeAndQualityTabContent(
            config = cfg,
            onUpdateConfig = { transform -> viewModel.updateVisualConfig(transform = transform) }
          )
          VisualLabTab.PRESETS -> PresetsTabContent(
            presets = uiState.presets,
            onApply = viewModel::applyPreset,
            onSaveNew = viewModel::savePreset,
            onRename = viewModel::renamePreset,
            onDuplicate = viewModel::duplicatePreset,
            onToggleFav = viewModel::toggleFavoritePreset,
            onDelete = viewModel::deletePreset,
            onImportUri = viewModel::importPresetFromUri,
            onExportPreset = { preset -> viewModel.exportPresetUri(preset) },
            onShowBanner = viewModel::showBanner,
            onResetAllVisuals = { viewModel.updateVisualConfig { VisualLabConfig() } }
          )
        }
      }

      if (uiState.preferences.oneHandedMode) {
        Spacer(Modifier.height(6.dp))
        VisualLabTabRow()
        Spacer(Modifier.height(4.dp))
      }
    }
  }

  pendingThemeSwitch?.let { spec ->
    AlertDialog(
      onDismissRequest = { pendingThemeSwitch = null },
      title = { Text("Switch to ${spec.name}?") },
      text = { Text("Keep your current accent & post-FX settings, or load ${spec.name}'s signature color palette?") },
      confirmButton = {
        Button(onClick = {
          viewModel.selectTheme(spec.id, keepCustomSettings = false)
          pendingThemeSwitch = null
        }) { Text("Load Theme Palette") }
      },
      dismissButton = {
        OutlinedButton(onClick = {
          viewModel.selectTheme(spec.id, keepCustomSettings = true)
          pendingThemeSwitch = null
        }) { Text("Keep Custom Colors") }
      }
    )
  }
}

@Composable
private fun ReactTabContent(
  config: VisualLabConfig,
  advancedMode: Boolean,
  onUpdateConfig: ((VisualLabConfig) -> VisualLabConfig) -> Unit
) {
  val spec = config.spectrum
  val phys = config.speakerPhysics
  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
    modifier = Modifier.fillMaxSize()
  ) {
    item {
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Spectrum & DSP", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        PrecisionSliderRow(
          label = "Input Gain",
          value = spec.gain,
          range = 0.25f..2.5f,
          valueFormatter = { "${(it * 100).toInt()}%" },
          helpText = "Amplifies quiet audio tracks into the FFT analyzer before peak normalization.",
          onValueChange = { v -> onUpdateConfig { it.copy(spectrum = it.spectrum.copy(gain = v)) } }
        )
        PrecisionSliderRow(
          label = "Attack",
          value = spec.attack,
          range = 0.1f..1f,
          valueFormatter = { "${(it * 100).toInt()}%" },
          helpText = "How fast bars snap upward on drum hits and transients.",
          onValueChange = { v -> onUpdateConfig { it.copy(spectrum = it.spectrum.copy(attack = v)) } }
        )
        PrecisionSliderRow(
          label = "Decay",
          value = spec.decay,
          range = 0.1f..1f,
          valueFormatter = { "${(it * 100).toInt()}%" },
          helpText = "How smoothly bars release downward between beats.",
          onValueChange = { v -> onUpdateConfig { it.copy(spectrum = it.spectrum.copy(decay = v)) } }
        )
        if (advancedMode) {
          PrecisionSliderRow(
            label = "Peak Hold (ms)",
            value = spec.peakHoldMs.toFloat(),
            range = 0f..1500f,
            valueFormatter = { "${it.toInt()} ms" },
            helpText = "Freeze duration of top peak caps before they fall.",
            onValueChange = { v -> onUpdateConfig { it.copy(spectrum = it.spectrum.copy(peakHoldMs = v.toInt())) } }
          )
          PrecisionSliderRow(
            label = "Bar Density",
            value = spec.density,
            range = 0.2f..1f,
            valueFormatter = { "${(24 + (it.coerceIn(0.1f, 1f) * 72f).toInt())} bands" },
            helpText = "Scales discrete EQ themes up to 96 logarithmic bands (continuous path themes always run at 128 bands at 60 FPS).",
            onValueChange = { v -> onUpdateConfig { it.copy(spectrum = it.spectrum.copy(density = v)) } }
          )
          Text("Frequency Scale", style = MaterialTheme.typography.labelMedium)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FrequencyScale.entries.forEach { fs ->
              FilterChip(
                selected = spec.frequencyScale == fs,
                onClick = { onUpdateConfig { it.copy(spectrum = it.spectrum.copy(frequencyScale = fs)) } },
                label = { Text(fs.label) }
              )
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Show Calibrated dB Grid", style = MaterialTheme.typography.bodySmall)
            Switch(
              checked = spec.showDbGrid,
              onCheckedChange = { on -> onUpdateConfig { it.copy(spectrum = it.spectrum.copy(showDbGrid = on)) } }
            )
          }
        }
      }
    }

    item {
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Speaker Woofer Physics", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        PrecisionSliderRow(
          label = "Sub-Bass Sensitivity",
          value = phys.bassSensitivity,
          range = 0.2f..2.2f,
          valueFormatter = { "${(it * 100).toInt()}%" },
          onValueChange = { v -> onUpdateConfig { it.copy(speakerPhysics = it.speakerPhysics.copy(bassSensitivity = v)) } }
        )
        PrecisionSliderRow(
          label = "Cone Displacement",
          value = phys.coneDisplacement,
          range = 0f..2f,
          valueFormatter = { "${(it * 100).toInt()}%" },
          onValueChange = { v -> onUpdateConfig { it.copy(speakerPhysics = it.speakerPhysics.copy(coneDisplacement = v)) } }
        )
        PrecisionSliderRow(
          label = "Light Ring Glow",
          value = phys.ringGlow,
          range = 0f..1.5f,
          valueFormatter = { "${(it * 100).toInt()}%" },
          onValueChange = { v -> onUpdateConfig { it.copy(speakerPhysics = it.speakerPhysics.copy(ringGlow = v)) } }
        )
      }
    }

    if (advancedMode) {
      item {
        Text("Reactivity Signal Routing", style = MaterialTheme.typography.titleSmall)
      }
      items(config.reactivityMappings, key = { it.id }) { m ->
        RackCard(modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("${m.source.label} → ${m.target.label}", style = MaterialTheme.typography.labelMedium)
              Text("Curve: ${m.curve.label}", style = MaterialTheme.typography.labelSmall, color = BoxVisionColors.TextSecondary)
            }
            Switch(
              checked = m.inverted,
              onCheckedChange = { inv ->
                onUpdateConfig { c ->
                  c.copy(reactivityMappings = c.reactivityMappings.map { if (it.id == m.id) it.copy(inverted = inv) else it })
                }
              }
            )
          }
          PrecisionSliderRow(
            label = "Sensitivity",
            value = m.sensitivity,
            range = 0.1f..2.5f,
            valueFormatter = { "${String.format("%.2f", it)}×" },
            onValueChange = { s ->
              onUpdateConfig { c ->
                c.copy(reactivityMappings = c.reactivityMappings.map { if (it.id == m.id) it.copy(sensitivity = s) else it })
              }
            }
          )
        }
      }
    }
  }
}

@Composable
private fun MotionFxTabContent(
  fx: MotionFxConfig,
  advancedMode: Boolean,
  onUpdateFx: (MotionFxConfig) -> Unit,
  onResetFx: () -> Unit
) {
  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
    modifier = Modifier.fillMaxSize()
  ) {
    item {
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Post-FX & Motion", style = MaterialTheme.typography.titleSmall)
          TextButton(onClick = onResetFx) { Text("Reset FX") }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Bypass Post-Processing", style = MaterialTheme.typography.bodySmall)
          Switch(checked = fx.bypassPostFx, onCheckedChange = { onUpdateFx(fx.copy(bypassPostFx = it)) })
        }
        PrecisionSliderRow(
          label = "Motion Intensity",
          value = fx.intensity,
          range = 0.2f..2f,
          valueFormatter = { "${(it * 100).toInt()}%" },
          onValueChange = { onUpdateFx(fx.copy(intensity = it)) }
        )
        PrecisionSliderRow(
          label = "Bloom & Halation",
          value = fx.bloom,
          range = 0f..1.5f,
          valueFormatter = { "${(it * 100).toInt()}%" },
          onValueChange = { onUpdateFx(fx.copy(bloom = it)) }
        )
        PrecisionSliderRow(
          label = "Scanlines",
          value = fx.scanlines,
          range = 0f..1f,
          valueFormatter = { "${(it * 100).toInt()}%" },
          onValueChange = { onUpdateFx(fx.copy(scanlines = it)) }
        )
        if (advancedMode) {
          PrecisionSliderRow(
            label = "CRT Curvature",
            value = fx.crtCurvature,
            range = 0f..0.8f,
            valueFormatter = { "${(it * 100).toInt()}%" },
            onValueChange = { onUpdateFx(fx.copy(crtCurvature = it)) }
          )
          PrecisionSliderRow(
            label = "Chromatic Aberration",
            value = fx.chromaticAberration,
            range = 0f..1f,
            valueFormatter = { "${(it * 100).toInt()}%" },
            onValueChange = { onUpdateFx(fx.copy(chromaticAberration = it)) }
          )
          PrecisionSliderRow(
            label = "Film Grain",
            value = fx.grain,
            range = 0f..0.6f,
            valueFormatter = { "${(it * 100).toInt()}%" },
            onValueChange = { onUpdateFx(fx.copy(grain = it)) }
          )
          PrecisionSliderRow(
            label = "Vignette",
            value = fx.vignette,
            range = 0f..1f,
            valueFormatter = { "${(it * 100).toInt()}%" },
            onValueChange = { onUpdateFx(fx.copy(vignette = it)) }
          )
        }
      }
    }
  }
}

@Composable
private fun TypeAndQualityTabContent(
  config: VisualLabConfig,
  onUpdateConfig: ((VisualLabConfig) -> VisualLabConfig) -> Unit
) {
  val meta = config.metadataType
  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
    modifier = Modifier.fillMaxSize()
  ) {
    item {
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Metadata Pin Typography", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        Text(
          text = "Controls typography for Title, Artist, and Track Metadata pins placed in Mapping. Add a Progress pin separately if desired.",
          style = MaterialTheme.typography.bodySmall,
          color = BoxVisionColors.TextSecondary
        )
        Spacer(Modifier.height(8.dp))
        Text("Font Family", style = MaterialTheme.typography.labelMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(MetadataFontChoice.entries) { fc ->
            FilterChip(
              selected = meta.fontChoice == fc,
              onClick = { onUpdateConfig { it.copy(metadataType = it.metadataType.copy(fontChoice = fc)) } },
              label = { Text(fc.label) }
            )
          }
        }
        PrecisionSliderRow(
          label = "Letter Spacing",
          value = meta.letterSpacing,
          range = 0f..0.18f,
          valueFormatter = { "${String.format("%.2f", it)} em" },
          onValueChange = { v -> onUpdateConfig { it.copy(metadataType = it.metadataType.copy(letterSpacing = v)) } }
        )
      }
    }

    item {
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Live Preview Quality Tier", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(PreviewQualityTier.entries) { tier ->
            FilterChip(
              selected = config.qualityTier == tier,
              onClick = { onUpdateConfig { it.copy(qualityTier = tier) } },
              label = { Text("${tier.label} (${tier.scalePercent}%)") }
            )
          }
        }
        if (config.qualityTier == PreviewQualityTier.CUSTOM) {
          PrecisionSliderRow(
            label = "Custom Render Scale",
            value = config.customQualityPercent.toFloat(),
            range = 35f..150f,
            valueFormatter = { "${it.toInt()}%" },
            onValueChange = { v -> onUpdateConfig { it.copy(customQualityPercent = v.toInt()) } }
          )
        }
      }
    }
  }
}

@Composable
private fun PresetsTabContent(
  presets: List<VisualizerPreset>,
  onApply: (VisualizerPreset) -> Unit,
  onSaveNew: (String) -> Unit,
  onRename: (String, String) -> Unit,
  onDuplicate: (VisualizerPreset) -> Unit,
  onToggleFav: (String) -> Unit,
  onDelete: (String) -> Unit,
  onImportUri: (android.net.Uri) -> Unit,
  onExportPreset: suspend (VisualizerPreset) -> android.net.Uri,
  onShowBanner: (String) -> Unit,
  onResetAllVisuals: () -> Unit
) {
  var newPresetName by remember { mutableStateOf("") }
  var saveNameError by remember { mutableStateOf(false) }
  var renamingPreset by remember { mutableStateOf<VisualizerPreset?>(null) }
  var deletingPreset by remember { mutableStateOf<VisualizerPreset?>(null) }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) onImportUri(uri)
  }

  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
    modifier = Modifier.fillMaxSize()
  ) {
    item {
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Save Current Look as Preset", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
          OutlinedTextField(
            value = newPresetName,
            onValueChange = {
              newPresetName = it.take(60)
              if (saveNameError && newPresetName.isNotBlank()) saveNameError = false
            },
            placeholder = { Text("Preset name") },
            singleLine = true,
            isError = saveNameError,
            supportingText = if (saveNameError) {
              { Text("Enter a preset name before saving") }
            } else null,
            modifier = Modifier.weight(1f).testTag("preset_name_input")
          )
          Button(
            onClick = {
              val clean = newPresetName.trim()
              if (clean.isEmpty()) {
                saveNameError = true
              } else {
                onSaveNew(clean)
                newPresetName = ""
                saveNameError = false
              }
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("preset_save_button")
          ) { Text("Save") }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
          ) { Text("Import JSON") }
          OutlinedButton(
            onClick = onResetAllVisuals,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
          ) { Text("Reset All Visuals", color = BoxVisionColors.WarningAmber) }
        }
      }
    }

    items(presets, key = { it.id }) { p ->
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(
            modifier = Modifier
              .weight(1f)
              .defaultMinSize(minHeight = 48.dp)
              .clickable { onApply(p) },
            verticalArrangement = Arrangement.Center
          ) {
            Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
              "Theme ${p.config.themeId} · ${if (p.isBuiltIn) "Built-in" else "Custom"}",
              style = MonoNumericStyle,
              color = BoxVisionColors.TextSecondary
            )
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = { onToggleFav(p.id) },
              modifier = Modifier.size(48.dp).testTag("preset_fav_${p.id}")
            ) {
              Icon(
                if (p.isFavorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                contentDescription = "Favorite preset",
                tint = if (p.isFavorite) BoxVisionColors.AmberAccent else BoxVisionColors.TextMuted
              )
            }
            IconButton(
              onClick = { onDuplicate(p) },
              modifier = Modifier.size(48.dp).testTag("preset_duplicate_${p.id}")
            ) {
              Icon(Icons.Filled.ContentCopy, contentDescription = "Duplicate preset")
            }
            if (!p.isBuiltIn) {
              IconButton(
                onClick = { renamingPreset = p },
                modifier = Modifier.size(48.dp).testTag("preset_rename_${p.id}")
              ) {
                Icon(Icons.Filled.Edit, contentDescription = "Rename preset")
              }
            }
            IconButton(
              onClick = {
                scope.launch {
                  runCatching {
                    val uri = onExportPreset(p)
                    val share = Intent(Intent.ACTION_SEND).apply {
                      type = "application/json"
                      putExtra(Intent.EXTRA_STREAM, uri)
                      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(share, "Share BoxVision Preset"))
                  }.onFailure { err ->
                    onShowBanner("Unable to share preset: ${err.message ?: "No share app available"}")
                  }
                }
              },
              modifier = Modifier.size(48.dp).testTag("preset_share_${p.id}")
            ) {
              Icon(Icons.Filled.Share, contentDescription = "Share preset JSON")
            }
            if (!p.isBuiltIn) {
              IconButton(
                onClick = { deletingPreset = p },
                modifier = Modifier.size(48.dp).testTag("preset_delete_${p.id}")
              ) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete preset", tint = BoxVisionColors.ErrorCrimson)
              }
            }
          }
        }
      }
    }
  }

  renamingPreset?.let { target ->
    var renameText by remember(target.id) { mutableStateOf(target.name) }
    val trimmed = renameText.trim()
    val invalid = trimmed.isEmpty()
    AlertDialog(
      onDismissRequest = { renamingPreset = null },
      title = { Text("Rename Preset") },
      text = {
        OutlinedTextField(
          value = renameText,
          onValueChange = { renameText = it.take(60) },
          singleLine = true,
          isError = invalid,
          label = { Text("Preset name") },
          supportingText = if (invalid) {
            { Text("Preset name cannot be empty") }
          } else null
        )
      },
      confirmButton = {
        Button(
          enabled = !invalid,
          onClick = {
            onRename(target.id, trimmed)
            renamingPreset = null
          },
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) { Text("Save") }
      },
      dismissButton = {
        TextButton(
          onClick = { renamingPreset = null },
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) { Text("Cancel") }
      }
    )
  }

  deletingPreset?.let { target ->
    AlertDialog(
      onDismissRequest = { deletingPreset = null },
      title = { Text("Delete \"${target.name}\"?") },
      text = { Text("This permanently deletes the custom preset from your library.") },
      confirmButton = {
        Button(
          colors = ButtonDefaults.buttonColors(containerColor = BoxVisionColors.ErrorCrimson),
          onClick = {
            onDelete(target.id)
            deletingPreset = null
          },
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) { Text("Delete") }
      },
      dismissButton = {
        TextButton(
          onClick = { deletingPreset = null },
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) { Text("Cancel") }
      }
    )
  }
}
