package com.tushick.boxvision.feature.mapping

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.core.ui.components.PrecisionSliderRow
import com.tushick.boxvision.core.ui.components.RackCard
import com.tushick.boxvision.core.ui.components.StudioDestination
import com.tushick.boxvision.core.ui.components.StudioEditorDock
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import com.tushick.boxvision.engine.graphics.BoomboxGLPreview
import com.tushick.boxvision.feature.studio.AutoMapStatus
import com.tushick.boxvision.feature.studio.StudioViewModel

private enum class InspectorSheetHeight(val label: String, val heightDp: Int) {
  COLLAPSED("Collapsed", 54),
  HALF("Half", 250),
  EXPANDED("Expanded", 390)
}

private enum class InspectorTab(val label: String) {
  INSPECTOR("Inspector"),
  PINS("Pins & Tray"),
  AUTOMAP("Auto-Map")
}

private enum class NudgeStep(val label: String, val delta: Float) {
  COARSE("10", 10f),
  FINE("2", 2f),
  ULTRA("0.5", 0.5f)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MappingWorkspaceScreen(
  viewModel: StudioViewModel,
  onBack: () -> Unit,
  onNavigateDestination: (StudioDestination) -> Unit
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val audioState by viewModel.audioUiState.collectAsStateWithLifecycle()
  val project = uiState.project

  var mode by remember { mutableStateOf(MappingToolMode.MOVE) }
  var selectedPinId by remember { mutableStateOf<String?>("screen_primary") }
  var selectedCornerIdx by remember { mutableStateOf(0) }
  var isolatedPinId by remember { mutableStateOf<String?>(null) }
  var inspectorHeight by remember { mutableStateOf(InspectorSheetHeight.HALF) }
  var activeTab by remember { mutableStateOf(InspectorTab.INSPECTOR) }
  var nudgeStep by remember { mutableStateOf(NudgeStep.FINE) }
  var pendingAddType by remember { mutableStateOf<PinType?>(null) }
  var pinSearch by remember { mutableStateOf("") }
  var selectedCategory by remember { mutableStateOf<PinCategory?>(null) }
  var zoom by remember { mutableFloatStateOf(1f) }
  var panOffset by remember { mutableStateOf(Offset.Zero) }
  var showMiniPreview by remember { mutableStateOf(false) }
  var showAiConsentDialog by remember { mutableStateOf(false) }
  var deleteConfirmPin by remember { mutableStateOf<CalibrationPin?>(null) }
  var beforeDragProject by remember { mutableStateOf<BoxVisionProject?>(null) }
  var beforeReorderProject by remember { mutableStateOf<BoxVisionProject?>(null) }
  var isFullScreen by remember { mutableStateOf(false) }
  var viewRotationDeg by remember { mutableIntStateOf(0) }
  var showFullScreenModeMenu by remember { mutableStateOf(false) }

  BackHandler(enabled = isFullScreen) {
    isFullScreen = false
  }

  LaunchedEffect(project?.id) {
    if (selectedPinId == null || project?.calibration?.pins?.none { it.id == selectedPinId } == true) {
      selectedPinId = project?.calibration?.pins?.firstOrNull()?.id
    }
  }

  Scaffold(
    containerColor = BoxVisionColors.ObsidianBg,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      if (!isFullScreen) {
        TopAppBar(
          colors = TopAppBarDefaults.topAppBarColors(containerColor = BoxVisionColors.ObsidianBg),
          navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag("map_back_button")) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Studio")
            }
          },
          title = {
            Column {
              Text(
                "Mapping",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              Text(
                text = "${project?.calibration?.pins?.size ?: 0} pins · ${(zoom * 100).toInt()}%",
                style = MonoNumericStyle,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }
          },
          actions = {
            IconButton(
              onClick = { isFullScreen = true },
              modifier = Modifier.size(48.dp).testTag("map_fullscreen_button")
            ) {
              Icon(Icons.Filled.Fullscreen, contentDescription = "Full screen mapping")
            }
            IconButton(
              onClick = { showMiniPreview = !showMiniPreview },
              modifier = Modifier.size(48.dp).testTag("map_toggle_mini_preview")
            ) {
              Icon(
                imageVector = if (showMiniPreview) Icons.Filled.Visibility else Icons.Filled.PictureInPictureAlt,
                contentDescription = if (showMiniPreview) "Hide live mini-preview" else "Show live mini-preview",
                tint = if (showMiniPreview) MaterialTheme.colorScheme.primary else BoxVisionColors.TextPrimary
              )
            }
            IconButton(
              onClick = { zoom = 1f; panOffset = Offset.Zero },
              modifier = Modifier.size(48.dp).testTag("map_reset_zoom")
            ) {
              Icon(Icons.Filled.FitScreen, contentDescription = "Reset zoom")
            }
            IconButton(
              onClick = viewModel::undo,
              enabled = uiState.canUndo,
              modifier = Modifier.size(48.dp).testTag("map_undo")
            ) {
              Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
            }
            IconButton(
              onClick = viewModel::redo,
              enabled = uiState.canRedo,
              modifier = Modifier.size(48.dp).testTag("map_redo")
            ) {
              Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
            }
          }
        )
      }
    },
    bottomBar = {
      if (!isFullScreen) {
        StudioEditorDock(
          activeDestination = StudioDestination.MAP,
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

    val calibration = project.calibration
    val selectedPin = calibration.pins.firstOrNull { it.id == selectedPinId }
    val reviewResult = (uiState.autoMapStatus as? AutoMapStatus.ReviewPending)?.result

    @Composable
    fun ModeBarRow() {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        MappingToolMode.entries.forEach { m ->
          val active = mode == m
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else BoxVisionColors.SlateSurface,
            border = BorderStroke(
              1.dp,
              if (active) MaterialTheme.colorScheme.primary else BoxVisionColors.HairlineBorder
            ),
            modifier = Modifier
              .weight(1f)
              .defaultMinSize(minHeight = 42.dp)
              .clickable {
                mode = m
                if (m == MappingToolMode.ADD) {
                  inspectorHeight = InspectorSheetHeight.HALF
                  activeTab = InspectorTab.PINS
                }
              }
              .testTag("map_mode_${m.name.lowercase()}")
          ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
              Text(
                text = m.label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) MaterialTheme.colorScheme.primary else BoxVisionColors.TextSecondary,
                maxLines = 1
              )
            }
          }
        }
      }
    }

    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
    ) {
      uiState.statusBanner?.let { msg ->
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
          Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            IconButton(onClick = viewModel::clearBanner, modifier = Modifier.size(48.dp)) {
              Icon(Icons.Filled.Close, contentDescription = "Dismiss message", modifier = Modifier.size(18.dp))
            }
          }
        }
      }

      if (!isFullScreen && !uiState.preferences.oneHandedMode) {
        ModeBarRow()
      }

      // Interactive calibration stage
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
      ) {
        MappingInteractiveStage(
          bitmap = uiState.hardwareBitmap,
          calibration = calibration,
          previewOverlayPins = reviewResult?.calibration?.pins,
          selectedPinId = selectedPinId,
          isolatedPinId = isolatedPinId,
          mode = mode,
          showGridGuides = uiState.preferences.showGridGuides,
          loupeEnabled = uiState.preferences.loupeEnabled,
          zoom = zoom,
          panOffset = panOffset,
          viewRotationDeg = viewRotationDeg,
          audioMetadata = project.audioMetadata,
          projectName = project.name,
          onTransformChange = { z, p -> zoom = z; panOffset = p },
          onSelectPin = { id ->
            selectedPinId = id
            if (id != null && inspectorHeight == InspectorSheetHeight.COLLAPSED) {
              inspectorHeight = InspectorSheetHeight.HALF
            }
          },
          onPinGeometryLiveEdit = { pinId, newGeom ->
            if (beforeDragProject == null) beforeDragProject = project
            viewModel.updateCalibration(recordUndo = false) { cal ->
              cal.copy(pins = cal.pins.map { if (it.id == pinId) it.copy(geometry = newGeom) else it })
            }
          },
          onPinEditCommitted = {
            beforeDragProject?.let { prev -> viewModel.commitUndoSnapshot(prev) }
            beforeDragProject = null
          },
          onCanvasTapPlacePin = { normPt ->
            val typeToPlace = pendingAddType ?: PinType.POWER_LED
            if (!calibration.canAddPin(typeToPlace)) return@MappingInteractiveStage
            val newPin = createPinAtPoint(typeToPlace, normPt, calibration.extraCountFor(typeToPlace) + 1)
            viewModel.updateCalibration(recordUndo = true) { cal ->
              cal.copy(pins = listOf(newPin) + cal.pins)
            }
            selectedPinId = newPin.id
            pendingAddType = null
            mode = MappingToolMode.MOVE
            inspectorHeight = InspectorSheetHeight.HALF
            activeTab = InspectorTab.INSPECTOR
          }
        )

        // Toggleable floating live OpenGL shader mini-preview overlay
        androidx.compose.animation.AnimatedVisibility(
          visible = showMiniPreview && !uiState.isImageMissing && uiState.hardwareBitmap != null,
          enter = fadeIn(),
          exit = fadeOut(),
          modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(top = if (isFullScreen) 72.dp else 10.dp, end = 10.dp)
        ) {
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = BoxVisionColors.ObsidianBg,
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)),
            shadowElevation = 10.dp,
            modifier = Modifier
              .size(width = 148.dp, height = 198.dp)
              .testTag("map_mini_preview_card")
          ) {
            Box(modifier = Modifier.fillMaxSize()) {
              BoomboxGLPreview(
                project = project,
                hardwareBitmap = uiState.hardwareBitmap,
                telemetryEngine = viewModel.audioController.telemetryEngine,
                isPlaying = audioState.isPlaying,
                positionMs = audioState.positionMs,
                reducedMotionOverride = uiState.preferences.reducedMotion,
                renderScaleOverride = 0.85f,
                modifier = Modifier
                  .fillMaxSize()
                  .clip(RoundedCornerShape(13.dp))
              )
              Surface(
                shape = RoundedCornerShape(bottomEnd = 10.dp),
                color = BoxVisionColors.ObsidianBg.copy(alpha = 0.82f),
                modifier = Modifier.align(Alignment.TopStart)
              ) {
                Text(
                  text = "LIVE",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
              }
              Row(
                modifier = Modifier
                  .align(Alignment.BottomCenter)
                  .fillMaxWidth()
                  .padding(4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                if (!uiState.isAudioMissing) {
                  FilledTonalIconButton(
                    onClick = viewModel.audioController::togglePlayPause,
                    modifier = Modifier.size(48.dp).testTag("map_mini_preview_play")
                  ) {
                    Icon(
                      imageVector = if (audioState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                      contentDescription = if (audioState.isPlaying) "Pause preview audio" else "Play preview audio"
                    )
                  }
                } else {
                  Spacer(Modifier.size(48.dp))
                }
                FilledTonalIconButton(
                  onClick = { showMiniPreview = false },
                  modifier = Modifier.size(48.dp).testTag("map_mini_preview_close")
                ) {
                  Icon(Icons.Filled.Close, contentDescription = "Close live mini-preview")
                }
              }
            }
          }
        }

        // Tap-to-place Add-Mode Banner with Drop Center & Cancel actions
        val placeType = pendingAddType ?: PinType.POWER_LED
        val canPlaceType = calibration.canAddPin(placeType)
        if (mode == MappingToolMode.ADD && uiState.autoMapStatus is AutoMapStatus.Idle) {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = BoxVisionColors.ObsidianBg.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
            modifier = Modifier
              .align(Alignment.TopStart)
              .padding(top = if (isFullScreen) 72.dp else 10.dp, start = 10.dp, end = 10.dp)
              .widthIn(max = 260.dp)
              .testTag("map_add_banner")
          ) {
            Column(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = if (canPlaceType) "Tap photo to place ${placeType.displayName}" else "${placeType.displayName} limit reached",
                style = MaterialTheme.typography.labelMedium,
                color = BoxVisionColors.TextPrimary
              )
              Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (canPlaceType) {
                  FilledTonalButton(
                    onClick = {
                      val newPin = createPinAtPoint(
                        placeType,
                        NormalizedPoint(500f, 500f),
                        calibration.extraCountFor(placeType) + 1
                      )
                      viewModel.updateCalibration(recordUndo = true) { cal -> cal.copy(pins = listOf(newPin) + cal.pins) }
                      selectedPinId = newPin.id
                      pendingAddType = null
                      mode = MappingToolMode.MOVE
                      inspectorHeight = InspectorSheetHeight.HALF
                      activeTab = InspectorTab.INSPECTOR
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("map_add_drop_center")
                  ) {
                    Text("Drop Center")
                  }
                }
                TextButton(
                  onClick = {
                    pendingAddType = null
                    mode = MappingToolMode.MOVE
                  },
                  modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("map_add_cancel")
                ) {
                  Text("Cancel")
                }
              }
            }
          }
        }

        // Precision mode D-Pad overlay
        if (mode == MappingToolMode.PRECISION && selectedPin != null) {
          PrecisionNudgePad(
            pin = selectedPin,
            selectedCornerIdx = selectedCornerIdx,
            step = nudgeStep,
            onSelectCorner = { selectedCornerIdx = it },
            onSelectStep = { nudgeStep = it },
            onNudge = { dx, dy ->
              if (selectedPin.locked) return@PrecisionNudgePad
              val (uDx, uDy) = MappingTransformMath.unrotateDelta(
                dx * nudgeStep.delta,
                dy * nudgeStep.delta,
                viewRotationDeg
              )
              val nextGeom = nudgePinGeometry(selectedPin.geometry, selectedCornerIdx, uDx, uDy)
              viewModel.updateCalibration { cal ->
                cal.copy(pins = cal.pins.map { if (it.id == selectedPin.id && !it.locked) it.copy(geometry = nextGeom) else it })
              }
            },
            onRadiusDelta = { dr ->
              if (selectedPin.locked) return@PrecisionNudgePad
              val g = selectedPin.geometry
              if (g is PinGeometry.Circle) {
                val next = g.copy(radius = g.radius + dr * nudgeStep.delta).clamped()
                viewModel.updateCalibration { cal ->
                  cal.copy(pins = cal.pins.map { if (it.id == selectedPin.id && !it.locked) it.copy(geometry = next) else it })
                }
              }
            },
            modifier = Modifier
              .align(Alignment.BottomEnd)
              .padding(10.dp)
          )
        }

        // Auto-Map Review Banner overlay
        val topBannerPad = if (isFullScreen) 72.dp else 10.dp
        when (val am = uiState.autoMapStatus) {
          is AutoMapStatus.Running -> {
            Surface(
              shape = RoundedCornerShape(12.dp),
              color = BoxVisionColors.SlateSurface.copy(alpha = 0.94f),
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
              modifier = Modifier.align(Alignment.TopCenter).padding(top = topBannerPad, start = 10.dp, end = 10.dp)
            ) {
              Row(
                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(am.stage, style = MaterialTheme.typography.bodySmall)
                TextButton(
                  onClick = viewModel::cancelAutoMap,
                  modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("automap_cancel_button")
                ) {
                  Text("Cancel", color = BoxVisionColors.ErrorCrimson)
                }
              }
            }
          }
          is AutoMapStatus.ReviewPending -> {
            RackCard(
              borderColor = BoxVisionColors.LimeAccent,
              modifier = Modifier.align(Alignment.TopCenter).padding(top = topBannerPad, start = 10.dp, end = 10.dp).fillMaxWidth(0.95f)
            ) {
              Text(
                "${am.result.providerName} Preview Ready",
                style = MaterialTheme.typography.titleSmall,
                color = BoxVisionColors.LimeAccent
              )
              Text(am.result.summary, style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.TextSecondary)
              Spacer(Modifier.height(8.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                  onClick = viewModel::dismissAutoMap,
                  modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                ) { Text("Discard") }
                Button(
                  onClick = { viewModel.acceptAutoMapResult(am.result) },
                  modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("automap_accept_button")
                ) { Text("Accept Pins") }
              }
            }
          }
          is AutoMapStatus.Error -> {
            RackCard(
              borderColor = BoxVisionColors.ErrorCrimson,
              modifier = Modifier.align(Alignment.TopCenter).padding(top = topBannerPad, start = 10.dp, end = 10.dp).fillMaxWidth(0.95f)
            ) {
              Text("Auto-Map Error", style = MaterialTheme.typography.titleSmall, color = BoxVisionColors.ErrorCrimson)
              Text(am.message, style = MaterialTheme.typography.bodySmall)
              Spacer(Modifier.height(6.dp))
              TextButton(
                onClick = viewModel::dismissAutoMap,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
              ) { Text("Dismiss") }
            }
          }
          AutoMapStatus.Idle -> Unit
        }

        // Full-screen compact floating corner bar & status pill
        if (isFullScreen) {
          Surface(
            shape = RoundedCornerShape(14.dp),
            color = BoxVisionColors.ObsidianBg.copy(alpha = 0.90f),
            border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
            shadowElevation = 8.dp,
            modifier = Modifier
              .align(Alignment.TopEnd)
              .padding(10.dp)
              .testTag("map_fs_toolbar")
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Box {
                TextButton(
                  onClick = { showFullScreenModeMenu = true },
                  modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_fs_mode_button")
                ) {
                  Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                  Spacer(Modifier.width(2.dp))
                  Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = "Select mapping tool mode",
                    modifier = Modifier.size(18.dp)
                  )
                }
                DropdownMenu(
                  expanded = showFullScreenModeMenu,
                  onDismissRequest = { showFullScreenModeMenu = false }
                ) {
                  MappingToolMode.entries.forEach { m ->
                    DropdownMenuItem(
                      text = { Text(m.label) },
                      leadingIcon = {
                        if (mode == m) {
                          Icon(Icons.Filled.Check, contentDescription = null)
                        }
                      },
                      onClick = {
                        mode = m
                        showFullScreenModeMenu = false
                      },
                      modifier = Modifier.testTag("map_fs_mode_option_${m.name.lowercase()}")
                    )
                  }
                }
              }

              IconButton(
                onClick = viewModel::undo,
                enabled = uiState.canUndo,
                modifier = Modifier.size(48.dp).testTag("map_fs_undo")
              ) {
                Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
              }

              IconButton(
                onClick = viewModel::redo,
                enabled = uiState.canRedo,
                modifier = Modifier.size(48.dp).testTag("map_fs_redo")
              ) {
                Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
              }

              IconButton(
                onClick = {
                  viewRotationDeg = (viewRotationDeg + 90) % 360
                  panOffset = Offset.Zero
                },
                modifier = Modifier.size(48.dp).testTag("map_fs_rotate_button")
              ) {
                Icon(
                  imageVector = Icons.Filled.RotateRight,
                  contentDescription = "Rotate view 90 degrees",
                  tint = if (viewRotationDeg != 0) MaterialTheme.colorScheme.primary else BoxVisionColors.TextPrimary
                )
              }

              if (zoom > 1.02f) {
                IconButton(
                  onClick = { zoom = 1f; panOffset = Offset.Zero },
                  modifier = Modifier.size(48.dp).testTag("map_fs_reset_zoom")
                ) {
                  Icon(Icons.Filled.FitScreen, contentDescription = "Reset zoom")
                }
              }

              IconButton(
                onClick = { isFullScreen = false },
                modifier = Modifier.size(48.dp).testTag("map_exit_fullscreen_button")
              ) {
                Icon(Icons.Filled.FullscreenExit, contentDescription = "Exit full screen")
              }
            }
          }

          Surface(
            shape = RoundedCornerShape(10.dp),
            color = BoxVisionColors.ObsidianBg.copy(alpha = 0.84f),
            border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
            modifier = Modifier
              .align(Alignment.BottomStart)
              .padding(
                start = 10.dp,
                bottom = 10.dp,
                end = if (mode == MappingToolMode.PRECISION && selectedPin != null) 224.dp else 10.dp
              )
              .testTag("map_fs_status_pill")
          ) {
            val rotSuffix = if (viewRotationDeg != 0) " · ${viewRotationDeg}°" else ""
            Text(
              text = "${selectedPin?.label ?: "No pin"} · ${(zoom * 100).toInt()}%$rotSuffix",
              style = MonoNumericStyle,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
          }
        }
      }

      if (!isFullScreen && uiState.preferences.oneHandedMode) {
        ModeBarRow()
      }

      // Collapsible 3-state bottom inspector panel
      if (!isFullScreen) {
        Surface(
          color = BoxVisionColors.SlateSurface,
          border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
          modifier = Modifier
            .fillMaxWidth()
            .height(inspectorHeight.heightDp.dp)
        ) {
        Column(modifier = Modifier.fillMaxSize()) {
          // Header strip with collapse height cycler + tab selector
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              InspectorTab.entries.forEach { tab ->
                val sel = tab == activeTab
                FilterChip(
                  selected = sel,
                  onClick = {
                    activeTab = tab
                    if (inspectorHeight == InspectorSheetHeight.COLLAPSED) {
                      inspectorHeight = InspectorSheetHeight.HALF
                    }
                  },
                  label = { Text(tab.label, maxLines = 1) },
                  modifier = Modifier.height(36.dp).testTag("map_tab_${tab.name.lowercase()}")
                )
              }
            }
            IconButton(
              onClick = {
                inspectorHeight = when (inspectorHeight) {
                  InspectorSheetHeight.COLLAPSED -> InspectorSheetHeight.HALF
                  InspectorSheetHeight.HALF -> InspectorSheetHeight.EXPANDED
                  InspectorSheetHeight.EXPANDED -> InspectorSheetHeight.COLLAPSED
                }
              },
              modifier = Modifier.size(48.dp).testTag("map_inspector_height_toggle")
            ) {
              Icon(
                imageVector = if (inspectorHeight == InspectorSheetHeight.EXPANDED) {
                  Icons.Filled.KeyboardArrowDown
                } else {
                  Icons.Filled.KeyboardArrowUp
                },
                contentDescription = "Cycle inspector height"
              )
            }
          }

          if (inspectorHeight != InspectorSheetHeight.COLLAPSED) {
            HorizontalDivider(color = BoxVisionColors.HairlineBorder)
            Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)) {
              when (activeTab) {
                InspectorTab.INSPECTOR -> PinInspectorTab(
                  calibration = calibration,
                  audioMetadata = project.audioMetadata,
                  selectedPin = selectedPin,
                  isolatedPinId = isolatedPinId,
                  perRegionThemes = project.visualConfig.perRegionThemes,
                  onSnapEdge = { pin -> viewModel.snapSelectedPin(pin.id) },
                  onToggleLock = { pin ->
                    viewModel.updateCalibration { cal ->
                      cal.copy(pins = cal.pins.map { if (it.id == pin.id) it.copy(locked = !it.locked) else it })
                    }
                  },
                  onToggleVisible = { pin ->
                    viewModel.updateCalibration { cal ->
                      cal.copy(pins = cal.pins.map { if (it.id == pin.id) it.copy(visible = !it.visible) else it })
                    }
                  },
                  onToggleIsolate = { pin ->
                    isolatedPinId = if (isolatedPinId == pin.id) null else pin.id
                  },
                  onToggleMonoSpeaker = { disableRight ->
                    viewModel.updateCalibration { it.copy(disableRightSpeaker = disableRight) }
                  },
                  onOpacityChange = { pin, op ->
                    viewModel.updateCalibration(recordUndo = false) { cal ->
                      cal.copy(pins = cal.pins.map { if (it.id == pin.id) it.copy(opacity = op) else it })
                    }
                  },
                  onOverlayStyleChange = { pin, style ->
                    viewModel.updateCalibration { cal ->
                      cal.copy(pins = cal.pins.map { if (it.id == pin.id) it.copy(overlayStyle = style) else it })
                    }
                  },
                  onQuadThemeOverride = { pin, themeId ->
                    viewModel.updateVisualConfig { cfg ->
                      val next = cfg.perRegionThemes.toMutableMap()
                      if (themeId == null) next.remove(pin.id) else next[pin.id] = themeId
                      cfg.copy(perRegionThemes = next)
                    }
                  },
                  onRequestDelete = { deleteConfirmPin = it }
                )
                InspectorTab.PINS -> PinTrayAndListTab(
                  calibration = calibration,
                  selectedPinId = selectedPinId,
                  search = pinSearch,
                  onSearchChange = { pinSearch = it },
                  categoryFilter = selectedCategory,
                  onCategoryChange = { selectedCategory = it },
                  onAddPinClick = { type ->
                    if (calibration.canAddPin(type)) {
                      pendingAddType = type
                      mode = MappingToolMode.ADD
                      inspectorHeight = InspectorSheetHeight.COLLAPSED
                    }
                  },
                  onSelectAndCenter = { pin ->
                    selectedPinId = pin.id
                    activeTab = InspectorTab.INSPECTOR
                  },
                  onMovePinStep = { pinId, delta -> viewModel.movePinLayer(pinId, delta) },
                  onBeginDragReorder = {
                    if (beforeReorderProject == null) beforeReorderProject = project
                  },
                  onReorderLive = { fromIndex, toIndex ->
                    viewModel.reorderPinLayer(fromIndex, toIndex, recordUndo = false)
                  },
                  onEndDragReorder = {
                    beforeReorderProject?.let { prev -> viewModel.commitUndoSnapshot(prev) }
                    beforeReorderProject = null
                  }
                )
                InspectorTab.AUTOMAP -> AutoMapTab(
                  onRunOfflineCv = viewModel::startOfflineCvAutoMap,
                  onRequestGeminiCloud = { showAiConsentDialog = true }
                )
              }
            }
          }
        }
      }
      }
    }
  }

  if (showAiConsentDialog) {
    AlertDialog(
      onDismissRequest = { showAiConsentDialog = false },
      title = { Text("Cloud Vision Auto-Map") },
      text = {
        Text(
          "BoxVision will send a resized copy of your hardware photo to Google Gemini via Firebase AI Logic to detect screen corners, speakers, reels, and meters. No other personal files are uploaded."
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showAiConsentDialog = false
            viewModel.startCloudGeminiAutoMap()
          },
          modifier = Modifier.testTag("ai_consent_confirm")
        ) { Text("Allow & Detect") }
      },
      dismissButton = {
        TextButton(onClick = { showAiConsentDialog = false }) { Text("Use Offline CV") }
      }
    )
  }

  deleteConfirmPin?.let { pin ->
    AlertDialog(
      onDismissRequest = { deleteConfirmPin = null },
      title = { Text("Remove ${pin.label}?") },
      text = { Text("This deletes the mapped region from the canvas. You can Undo anytime.") },
      confirmButton = {
        Button(
          colors = ButtonDefaults.buttonColors(containerColor = BoxVisionColors.ErrorCrimson),
          onClick = {
            val remaining = uiState.project?.calibration?.pins?.filterNot { it.id == pin.id }.orEmpty()
            viewModel.updateCalibration { cal -> cal.copy(pins = cal.pins.filterNot { it.id == pin.id }) }
            selectedPinId = remaining.firstOrNull()?.id
            deleteConfirmPin = null
          }
        ) { Text("Remove") }
      },
      dismissButton = {
        TextButton(onClick = { deleteConfirmPin = null }) { Text("Cancel") }
      }
    )
  }
}

@Composable
private fun PrecisionNudgePad(
  pin: CalibrationPin,
  selectedCornerIdx: Int,
  step: NudgeStep,
  onSelectCorner: (Int) -> Unit,
  onSelectStep: (NudgeStep) -> Unit,
  onNudge: (dx: Float, dy: Float) -> Unit,
  onRadiusDelta: (Float) -> Unit,
  modifier: Modifier = Modifier
) {
  val isLocked = pin.locked
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = BoxVisionColors.ObsidianBg.copy(alpha = 0.92f),
    border = BorderStroke(
      1.dp,
      if (isLocked) BoxVisionColors.WarningAmber.copy(alpha = 0.7f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
    ),
    modifier = modifier.width(210.dp)
  ) {
    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      if (isLocked) {
        Text(
          text = "Pin Locked (Unlock to Nudge)",
          style = MaterialTheme.typography.labelSmall,
          color = BoxVisionColors.WarningAmber,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
      if (pin.geometry is PinGeometry.Quad) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          listOf("TL", "TR", "BR", "BL").forEachIndexed { i, lbl ->
            FilterChip(
              selected = selectedCornerIdx == i,
              onClick = { onSelectCorner(i) },
              enabled = !isLocked,
              label = { Text(lbl) },
              modifier = Modifier.weight(1f).height(34.dp)
            )
          }
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        NudgeStep.entries.forEach { s ->
          FilterChip(
            selected = step == s,
            onClick = { onSelectStep(s) },
            enabled = !isLocked,
            label = { Text(s.label) },
            modifier = Modifier.weight(1f).height(32.dp)
          )
        }
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
      ) {
        IconButton(onClick = { onNudge(-1f, 0f) }, enabled = !isLocked, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Filled.KeyboardArrowLeft, contentDescription = "Nudge left")
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          IconButton(onClick = { onNudge(0f, -1f) }, enabled = !isLocked, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Nudge up")
          }
          IconButton(onClick = { onNudge(0f, 1f) }, enabled = !isLocked, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Nudge down")
          }
        }
        IconButton(onClick = { onNudge(1f, 0f) }, enabled = !isLocked, modifier = Modifier.size(48.dp)) {
          Icon(Icons.Filled.KeyboardArrowRight, contentDescription = "Nudge right")
        }
      }
      if (pin.geometry is PinGeometry.Circle) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedButton(
            onClick = { onRadiusDelta(-1f) },
            enabled = !isLocked,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
          ) { Text("R -") }
          OutlinedButton(
            onClick = { onRadiusDelta(1f) },
            enabled = !isLocked,
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
          ) { Text("R +") }
        }
      }
    }
  }
}

@Composable
private fun PinInspectorTab(
  calibration: CalibrationData,
  audioMetadata: AudioMetadata,
  selectedPin: CalibrationPin?,
  isolatedPinId: String?,
  perRegionThemes: Map<String, String>,
  onSnapEdge: (CalibrationPin) -> Unit,
  onToggleLock: (CalibrationPin) -> Unit,
  onToggleVisible: (CalibrationPin) -> Unit,
  onToggleIsolate: (CalibrationPin) -> Unit,
  onToggleMonoSpeaker: (Boolean) -> Unit,
  onOpacityChange: (CalibrationPin, Float) -> Unit,
  onOverlayStyleChange: (CalibrationPin, PinOverlayStyle) -> Unit,
  onQuadThemeOverride: (CalibrationPin, String?) -> Unit,
  onRequestDelete: (CalibrationPin) -> Unit
) {
  LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Mono Speaker Mode", style = MaterialTheme.typography.bodyMedium)
          Text("Hide Right Speaker for single-woofer hardware", style = MaterialTheme.typography.labelSmall, color = BoxVisionColors.TextSecondary)
        }
        Switch(
          checked = calibration.disableRightSpeaker,
          onCheckedChange = onToggleMonoSpeaker,
          modifier = Modifier.testTag("map_mono_speaker_switch")
        )
      }
    }

    if (selectedPin == null) {
      item {
        Text("Tap any screen, speaker, meter, or metadata overlay on the hardware photo to inspect it.", color = BoxVisionColors.TextSecondary)
      }
      return@LazyColumn
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(selectedPin.label, style = MaterialTheme.typography.titleMedium)
          Text("${selectedPin.type.displayName} · ${selectedPin.type.geometryKind.name}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Row {
          IconButton(onClick = { onToggleVisible(selectedPin) }) {
            Icon(
              if (selectedPin.visible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
              contentDescription = "Toggle visibility"
            )
          }
          IconButton(onClick = { onToggleLock(selectedPin) }) {
            Icon(
              if (selectedPin.locked) Icons.Filled.Lock else Icons.Filled.LockOpen,
              contentDescription = "Toggle lock"
            )
          }
          IconButton(onClick = { onToggleIsolate(selectedPin) }) {
            Icon(
              Icons.Filled.CenterFocusStrong,
              contentDescription = "Isolate pin",
              tint = if (isolatedPinId == selectedPin.id) MaterialTheme.colorScheme.primary else BoxVisionColors.TextSecondary
            )
          }
          if (selectedPin.type.allowPrimaryDelete || !selectedPin.isPrimary) {
            IconButton(onClick = { onRequestDelete(selectedPin) }) {
              Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete pin", tint = BoxVisionColors.ErrorCrimson)
            }
          }
        }
      }
    }

    item {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
          onClick = { onSnapEdge(selectedPin) },
          enabled = !selectedPin.locked,
          modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("map_snap_edge_button")
        ) {
          Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(if (selectedPin.locked) "Unlock to Snap" else "Snap to Edge")
        }
      }
    }

    item {
      PrecisionSliderRow(
        label = "Layer Opacity",
        value = selectedPin.opacity,
        range = 0.1f..1f,
        valueFormatter = { "${(it * 100).toInt()}%" },
        onValueChange = { onOpacityChange(selectedPin, it) }
      )
    }

    if (selectedPin.type.isMetadataPin) {
      item {
        val style = selectedPin.overlayStyle
        val previewLine = when (selectedPin.type) {
          PinType.TRACK_TITLE -> audioMetadata.title
          PinType.ARTIST -> if (style.showAlbum && audioMetadata.album.isNotBlank()) {
            "${audioMetadata.artist} · ${audioMetadata.album}"
          } else {
            audioMetadata.artist
          }
          PinType.METADATA_CARD -> if (style.showAlbum && audioMetadata.album.isNotBlank()) {
            "${audioMetadata.title} — ${audioMetadata.artist} · ${audioMetadata.album}"
          } else {
            "${audioMetadata.title} — ${audioMetadata.artist}"
          }
          else -> ""
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Overlay Text: $previewLine",
            style = MaterialTheme.typography.labelSmall,
            color = BoxVisionColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
          )
          Text("Overlay Backdrop", style = MaterialTheme.typography.labelMedium, color = BoxVisionColors.TextSecondary)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PinOverlayBackdrop.entries.forEach { b ->
              FilterChip(
                selected = style.backdrop == b,
                onClick = { onOverlayStyleChange(selectedPin, style.copy(backdrop = b)) },
                label = { Text(b.label, maxLines = 1) },
                modifier = Modifier.testTag("pin_meta_backdrop_${b.name.lowercase()}")
              )
            }
          }
          Text("Text Alignment", style = MaterialTheme.typography.labelMedium, color = BoxVisionColors.TextSecondary)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MetadataAlignment.entries.forEach { al ->
              FilterChip(
                selected = style.alignment == al,
                onClick = { onOverlayStyleChange(selectedPin, style.copy(alignment = al)) },
                label = { Text(al.label, maxLines = 1) },
                modifier = Modifier.testTag("pin_meta_align_${al.name.lowercase()}")
              )
            }
          }
          if (selectedPin.type == PinType.ARTIST || selectedPin.type == PinType.METADATA_CARD) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text("Include Album / Subtitle", style = MaterialTheme.typography.bodySmall)
              Switch(
                checked = style.showAlbum,
                onCheckedChange = { on -> onOverlayStyleChange(selectedPin, style.copy(showAlbum = on)) },
                modifier = Modifier.testTag("pin_meta_show_album_switch")
              )
            }
          }
          Text("Text Color", style = MaterialTheme.typography.labelMedium, color = BoxVisionColors.TextSecondary)
          val colorChoices = listOf(
            "Auto" to null,
            "White" to "#FFFFFF",
            "Cyan" to "#00E5FF",
            "Amber" to "#FFB000",
            "Lime" to "#10E88A",
            "Coral" to "#FF3B5C"
          )
          LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(colorChoices) { (lbl, hex) ->
              FilterChip(
                selected = style.customTextColorHex == hex,
                onClick = { onOverlayStyleChange(selectedPin, style.copy(customTextColorHex = hex)) },
                label = { Text(lbl, maxLines = 1) },
                modifier = Modifier.testTag("pin_meta_color_${lbl.lowercase()}")
              )
            }
          }
        }
      }
    }

    if (!selectedPin.type.isMetadataPin && (selectedPin.type == PinType.SCREEN || selectedPin.geometry is PinGeometry.Quad)) {
      item {
        val overrideId = perRegionThemes[selectedPin.id]
        Text("Quad Theme Override", style = MaterialTheme.typography.labelMedium, color = BoxVisionColors.TextSecondary)
        Spacer(Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          item {
            FilterChip(
              selected = overrideId == null,
              onClick = { onQuadThemeOverride(selectedPin, null) },
              label = { Text("Global") }
            )
          }
          items(VisualizerCatalog.themes) { spec ->
            FilterChip(
              selected = overrideId == spec.id,
              onClick = { onQuadThemeOverride(selectedPin, spec.id) },
              label = { Text("${spec.id} ${spec.name}", maxLines = 1) }
            )
          }
        }
      }
    }
  }
}

@Composable
private fun PinTrayAndListTab(
  calibration: CalibrationData,
  selectedPinId: String?,
  search: String,
  onSearchChange: (String) -> Unit,
  categoryFilter: PinCategory?,
  onCategoryChange: (PinCategory?) -> Unit,
  onAddPinClick: (PinType) -> Unit,
  onSelectAndCenter: (CalibrationPin) -> Unit,
  onMovePinStep: (pinId: String, delta: Int) -> Unit,
  onBeginDragReorder: () -> Unit,
  onReorderLive: (fromIndex: Int, toIndex: Int) -> Unit,
  onEndDragReorder: () -> Unit
) {
  val filteredTypes = remember(search, categoryFilter) {
    PinType.entries.filter { t ->
      (categoryFilter == null || t.category == categoryFilter) &&
        (search.isBlank() || t.displayName.contains(search, ignoreCase = true))
    }
  }
  val listState = rememberLazyListState()
  var draggingPinId by remember { mutableStateOf<String?>(null) }
  var dragOffsetY by remember { mutableFloatStateOf(0f) }
  val currentPins by rememberUpdatedState(calibration.pins)
  val currentOnBeginDrag by rememberUpdatedState(onBeginDragReorder)
  val currentOnReorderLive by rememberUpdatedState(onReorderLive)
  val currentOnEndDrag by rememberUpdatedState(onEndDragReorder)

  LazyColumn(
    state = listState,
    verticalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.fillMaxSize()
  ) {
    item {
      OutlinedTextField(
        value = search,
        onValueChange = onSearchChange,
        placeholder = { Text("Search ${PinType.entries.size} pin types…") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
      )
    }
    item {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = categoryFilter == null, onClick = { onCategoryChange(null) }, label = { Text("All") })
        PinCategory.entries.forEach { cat ->
          FilterChip(
            selected = categoryFilter == cat,
            onClick = { onCategoryChange(if (categoryFilter == cat) null else cat) },
            label = { Text(cat.label) }
          )
        }
      }
    }
    items(filteredTypes, key = { it.id }) { type ->
      val extraUsed = calibration.extraCountFor(type)
      val canAdd = calibration.canAddPin(type)
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = BoxVisionColors.GraphiteElevated,
        border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(type.displayName, style = MaterialTheme.typography.titleSmall)
            Text(type.description, style = MaterialTheme.typography.labelSmall, color = BoxVisionColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          Button(
            onClick = { onAddPinClick(type) },
            enabled = canAdd,
            modifier = Modifier.defaultMinSize(minHeight = 40.dp).testTag("add_pin_${type.id}")
          ) {
            Text(if (canAdd) "+ Add ($extraUsed/${type.maxExtraCount})" else "Cap 4/4", maxLines = 1)
          }
        }
      }
    }
    item(key = "mapped_pins_header") {
      HorizontalDivider(color = BoxVisionColors.HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("Mapped Pins (${calibration.pins.size})", style = MaterialTheme.typography.titleSmall)
        Surface(
          shape = RoundedCornerShape(8.dp),
          color = BoxVisionColors.GraphiteElevated,
          border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder)
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            Icon(
              imageVector = Icons.Filled.Layers,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(14.dp)
            )
            Text(
              text = "Top = Front · Bottom = Back",
              style = MaterialTheme.typography.labelSmall,
              color = BoxVisionColors.TextSecondary,
              maxLines = 1
            )
          }
        }
      }
    }
    itemsIndexed(calibration.pins, key = { _, pin -> "mapped_${pin.id}" }) { index, pin ->
      val sel = pin.id == selectedPinId
      val isDragging = draggingPinId == pin.id
      val isFront = index == 0
      val isBack = index == calibration.pins.lastIndex && calibration.pins.size > 1
      val layerBadgeText = when {
        isFront -> "FRONT"
        isBack -> "BACK"
        else -> "L${calibration.pins.size - index}"
      }
      val layerBadgeColor = when {
        isFront -> BoxVisionColors.CyanAccent
        isBack -> BoxVisionColors.TextSecondary
        else -> BoxVisionColors.TextSecondary
      }

      Surface(
        shape = RoundedCornerShape(10.dp),
        color = when {
          isDragging -> BoxVisionColors.GraphiteElevated
          sel -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
          else -> BoxVisionColors.ObsidianBg
        },
        border = BorderStroke(
          width = if (isDragging) 1.5.dp else 1.dp,
          color = when {
            isDragging -> MaterialTheme.colorScheme.primary
            sel -> MaterialTheme.colorScheme.primary
            else -> BoxVisionColors.HairlineBorder
          }
        ),
        shadowElevation = if (isDragging) 8.dp else 0.dp,
        modifier = Modifier
          .fillMaxWidth()
          .zIndex(if (isDragging) 1f else 0f)
          .graphicsLayer {
            translationY = if (isDragging) dragOffsetY else 0f
            scaleX = if (isDragging) 1.02f else 1f
            scaleY = if (isDragging) 1.02f else 1f
          }
          .clickable { onSelectAndCenter(pin) }
          .testTag("mapped_pin_row_${pin.id}")
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(start = 2.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .size(48.dp)
              .pointerInput(pin.id) {
                detectDragGestures(
                  onDragStart = {
                    draggingPinId = pin.id
                    dragOffsetY = 0f
                    currentOnBeginDrag()
                  },
                  onDragEnd = {
                    draggingPinId = null
                    dragOffsetY = 0f
                    currentOnEndDrag()
                  },
                  onDragCancel = {
                    draggingPinId = null
                    dragOffsetY = 0f
                    currentOnEndDrag()
                  },
                  onDrag = { change, dragAmount ->
                    change.consume()
                    dragOffsetY += dragAmount.y
                    val pinsList = currentPins
                    val curIdx = pinsList.indexOfFirst { it.id == pin.id }
                    if (curIdx >= 0) {
                      val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                        it.key == "mapped_${pin.id}"
                      }
                      val stepPx = ((itemInfo?.size ?: 132) + 20).toFloat()
                      if (dragOffsetY > stepPx * 0.55f && curIdx < pinsList.lastIndex) {
                        currentOnReorderLive(curIdx, curIdx + 1)
                        dragOffsetY -= stepPx
                      } else if (dragOffsetY < -stepPx * 0.55f && curIdx > 0) {
                        currentOnReorderLive(curIdx, curIdx - 1)
                        dragOffsetY += stepPx
                      }
                    }
                  }
                )
              }
              .testTag("pin_drag_${pin.id}")
          ) {
            Icon(
              imageVector = Icons.Filled.DragHandle,
              contentDescription = "Drag to reorder ${pin.label} layer",
              tint = if (isDragging) MaterialTheme.colorScheme.primary else BoxVisionColors.TextSecondary,
              modifier = Modifier.size(22.dp)
            )
          }

          Column(
            modifier = Modifier.weight(1f).padding(end = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = pin.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (sel || isFront) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
              )
              Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (isFront) BoxVisionColors.CyanAccent.copy(alpha = 0.16f) else BoxVisionColors.GraphiteElevated,
                border = BorderStroke(
                  1.dp,
                  if (isFront) BoxVisionColors.CyanAccent.copy(alpha = 0.55f) else BoxVisionColors.HairlineBorder
                )
              ) {
                Text(
                  text = layerBadgeText,
                  style = MaterialTheme.typography.labelSmall,
                  color = layerBadgeColor,
                  maxLines = 1,
                  modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
              }
            }
            val statusParts = buildList {
              add(pin.type.displayName)
              if (pin.locked) add("Locked")
              if (!pin.visible) add("Hidden")
            }
            Text(
              text = statusParts.joinToString(" · "),
              style = MaterialTheme.typography.labelSmall,
              color = BoxVisionColors.TextSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }

          IconButton(
            onClick = { onMovePinStep(pin.id, -1) },
            enabled = index > 0,
            modifier = Modifier.size(48.dp).testTag("pin_move_up_${pin.id}")
          ) {
            Icon(
              imageVector = Icons.Filled.ArrowUpward,
              contentDescription = "Move ${pin.label} forward",
              tint = if (index > 0) BoxVisionColors.TextPrimary else BoxVisionColors.TextSecondary.copy(alpha = 0.35f),
              modifier = Modifier.size(18.dp)
            )
          }
          IconButton(
            onClick = { onMovePinStep(pin.id, 1) },
            enabled = index < calibration.pins.lastIndex,
            modifier = Modifier.size(48.dp).testTag("pin_move_down_${pin.id}")
          ) {
            Icon(
              imageVector = Icons.Filled.ArrowDownward,
              contentDescription = "Move ${pin.label} backward",
              tint = if (index < calibration.pins.lastIndex) BoxVisionColors.TextPrimary else BoxVisionColors.TextSecondary.copy(alpha = 0.35f),
              modifier = Modifier.size(18.dp)
            )
          }
        }
      }
    }
  }
}

@Composable
private fun AutoMapTab(
  onRunOfflineCv: () -> Unit,
  onRequestGeminiCloud: () -> Unit
) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
    Text(
      "Detect screens, speaker cones, reels, and VU meters automatically, then review & accept before committing.",
      style = MaterialTheme.typography.bodySmall,
      color = BoxVisionColors.TextSecondary
    )
    Button(
      onClick = onRequestGeminiCloud,
      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 50.dp).testTag("automap_gemini_button")
    ) {
      Icon(Icons.Filled.AutoAwesome, contentDescription = null)
      Spacer(Modifier.width(8.dp))
      Text("Gemini AI Auto-Map (Cloud Vision + Edge Snap)")
    }
    OutlinedButton(
      onClick = onRunOfflineCv,
      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 50.dp).testTag("automap_offline_cv_button")
    ) {
      Icon(Icons.Filled.Memory, contentDescription = null)
      Spacer(Modifier.width(8.dp))
      Text("Offline CV Detector (On-Device Sobel + Radial)")
    }
  }
}

private fun createPinAtPoint(type: PinType, pt: NormalizedPoint, index: Int): CalibrationPin {
  val id = "${type.id}_${System.currentTimeMillis()}"
  val geom = when (type.geometryKind) {
    PinGeometryKind.QUAD -> {
      val halfW = when (type) {
        PinType.PROGRESS -> 150f
        PinType.LR_RMS, PinType.LR_PEAK -> 42f
        PinType.TRACK_TITLE -> 160f
        PinType.ARTIST -> 150f
        PinType.METADATA_CARD -> 175f
        else -> 110f
      }
      val halfH = when (type) {
        PinType.PROGRESS -> 14f
        PinType.LR_RMS, PinType.LR_PEAK -> 115f
        PinType.TRACK_TITLE -> 26f
        PinType.ARTIST -> 24f
        PinType.METADATA_CARD -> 44f
        else -> 45f
      }
      PinGeometry.Quad(
        topLeft = NormalizedPoint(pt.x - halfW, pt.y - halfH).clamped(),
        topRight = NormalizedPoint(pt.x + halfW, pt.y - halfH).clamped(),
        bottomRight = NormalizedPoint(pt.x + halfW, pt.y + halfH).clamped(),
        bottomLeft = NormalizedPoint(pt.x - halfW, pt.y + halfH).clamped()
      )
    }
    PinGeometryKind.CIRCLE -> PinGeometry.Circle(pt.x, pt.y, if (type == PinType.NOTES) 90f else 110f).clamped()
    PinGeometryKind.ANCHOR -> PinGeometry.Anchor(pt.x, pt.y, 26f).clamped()
  }
  return CalibrationPin(
    id = id,
    type = type,
    label = "${type.displayName} $index",
    isPrimary = false,
    geometry = geom
  )
}

private fun nudgePinGeometry(geom: PinGeometry, cornerIdx: Int, dx: Float, dy: Float): PinGeometry =
  when (geom) {
    is PinGeometry.Quad -> {
      val c = geom.corners()[cornerIdx.coerceIn(0, 3)]
      geom.withCorner(cornerIdx.coerceIn(0, 3), NormalizedPoint(c.x + dx, c.y + dy))
    }
    is PinGeometry.Circle -> geom.copy(centerX = geom.centerX + dx, centerY = geom.centerY + dy).clamped()
    is PinGeometry.Anchor -> geom.copy(centerX = geom.centerX + dx, centerY = geom.centerY + dy).clamped()
  }
