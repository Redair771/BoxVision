package com.tushick.boxvision.feature.export

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.core.ui.components.PrecisionSliderRow
import com.tushick.boxvision.core.ui.components.RackCard
import com.tushick.boxvision.core.ui.components.StudioDestination
import com.tushick.boxvision.core.ui.components.StudioEditorDock
import com.tushick.boxvision.core.ui.components.formatDurationMs
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import com.tushick.boxvision.engine.export.ExportState
import com.tushick.boxvision.engine.export.ExportStateHolder
import com.tushick.boxvision.engine.graphics.BoomboxGLPreview
import com.tushick.boxvision.feature.studio.StudioViewModel
import kotlinx.coroutines.launch

internal object ExportFramingGestureMath {
  fun applyTransformDelta(
    config: ExportConfiguration,
    panX: Float,
    panY: Float,
    zoomChange: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    imageWidth: Float,
    imageHeight: Float
  ): ExportConfiguration {
    val safeW = viewportWidth.coerceAtLeast(1f)
    val safeH = viewportHeight.coerceAtLeast(1f)
    val viewAspect = safeW / safeH
    val imgAspect = imageWidth.coerceAtLeast(1f) / imageHeight.coerceAtLeast(1f)

    val startZoom = when (config.framingMode) {
      ExportFramingMode.FIT -> 1f
      ExportFramingMode.FILL -> (if (imgAspect > viewAspect) imgAspect / viewAspect else viewAspect / imgAspect).coerceIn(0.6f, 2.2f)
      ExportFramingMode.CUSTOM -> config.customZoom.coerceIn(0.6f, 2.2f)
    }
    val startPanX = if (config.framingMode == ExportFramingMode.CUSTOM) config.customPanX else 0f
    val startPanY = if (config.framingMode == ExportFramingMode.CUSTOM) config.customPanY else 0f

    val nextZoom = (startZoom * zoomChange).coerceIn(0.6f, 2.2f)
    val baseScaleX = if (imgAspect > viewAspect) 1f else (viewAspect / imgAspect)
    val baseScaleY = if (imgAspect > viewAspect) (imgAspect / viewAspect) else 1f

    val nextPanX = (startPanX + (panX / safeW) * baseScaleX / nextZoom).coerceIn(-1f, 1f)
    val nextPanY = (startPanY + (panY / safeH) * baseScaleY / nextZoom).coerceIn(-1f, 1f)

    return config.copy(
      framingMode = ExportFramingMode.CUSTOM,
      customZoom = nextZoom,
      customPanX = nextPanX,
      customPanY = nextPanY
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportWorkspaceScreen(
  viewModel: StudioViewModel,
  onBack: () -> Unit,
  onNavigateDestination: (StudioDestination) -> Unit
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val audioState by viewModel.audioUiState.collectAsStateWithLifecycle()
  val exportState by viewModel.exportState.collectAsStateWithLifecycle()
  val project = uiState.project
  val context = LocalContext.current

  val snackbarHostState = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()

  val notifPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
  ) { _ ->
    // Start foreground MP4 export regardless of notification grant; service still executes safely
    viewModel.startMp4Export()
  }

  fun triggerExportWithNotifCheck() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
      if (!granted) {
        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        return
      }
    }
    viewModel.startMp4Export()
  }

  Scaffold(
    containerColor = BoxVisionColors.ObsidianBg,
    contentWindowInsets = WindowInsets.safeDrawing,
    snackbarHost = { SnackbarHost(snackbarHostState) },
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = BoxVisionColors.ObsidianBg),
        navigationIcon = {
          IconButton(onClick = onBack, modifier = Modifier.testTag("export_back_button")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Studio")
          }
        },
        title = { Text("Export MP4", style = MaterialTheme.typography.titleMedium) }
      )
    },
    bottomBar = {
      StudioEditorDock(
        activeDestination = StudioDestination.EXPORT,
        onSelect = onNavigateDestination
      )
    }
  ) { innerPadding ->
    if (project == null) {
      Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
      }
      return@Scaffold
    }

    val cfg = project.exportConfig
    val (outW, outH) = cfg.outputDimensions()
    val durMs = project.effectiveDurationMs()
    val estMb = cfg.estimateFileSizeBytes(durMs) / (1024.0 * 1024.0)
    val preflight = uiState.preflightResult
    val scopedExportState: ExportState = if (exportState.projectId == null || exportState.projectId == project.id) {
      exportState
    } else {
      ExportState.Idle
    }
    val otherProjectExportState: ExportState? =
      exportState.takeIf { it !is ExportState.Idle && it.projectId != null && it.projectId != project.id }

    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      // Cross-project export badge when another project has active/completed export
      otherProjectExportState?.let { other ->
        val otherLabel = when (other) {
          is ExportState.Running -> "Exporting \"${other.projectName}\" (${(other.progress * 100).toInt()}%)"
          is ExportState.Completed -> "Finished exporting \"${other.projectName}\""
          is ExportState.Failed -> "Previous export \"${other.projectName ?: "Project"}\" failed"
          is ExportState.Cancelled -> "Cancelled export \"${other.projectName ?: "Project"}\""
          ExportState.Idle -> ""
        }
        RackCard(
          borderColor = if (other is ExportState.Running) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else BoxVisionColors.HairlineBorder,
          modifier = Modifier.fillMaxWidth().testTag("export_other_project_badge")
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Row(
              modifier = Modifier.weight(1f),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Icon(
                imageVector = if (other is ExportState.Running) Icons.Filled.HourglassTop else Icons.Filled.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
              )
              Text(otherLabel, style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.TextPrimary)
            }
            if (other is ExportState.Running) {
              TextButton(
                onClick = viewModel::cancelMp4Export,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
              ) { Text("Cancel", color = BoxVisionColors.ErrorCrimson) }
            } else {
              TextButton(
                onClick = ExportStateHolder::reset,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
              ) { Text("Dismiss") }
            }
          }
        }
      }

      // Live Interactive Export Framing Preview
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Live Framing Preview", style = MaterialTheme.typography.titleSmall)
            Text(
              text = if (cfg.framingMode == ExportFramingMode.CUSTOM) {
                "${cfg.aspectRatio.label} · Custom ${String.format("%.2f", cfg.customZoom)}×"
              } else {
                "${cfg.aspectRatio.label} · ${cfg.framingMode.label}"
              },
              style = MonoNumericStyle,
              color = MaterialTheme.colorScheme.primary
            )
          }
          val isDefaultFraming = cfg.framingMode == ExportFramingMode.FIT &&
            cfg.customZoom == 1f && cfg.customPanX == 0f && cfg.customPanY == 0f
          TextButton(
            onClick = {
              viewModel.updateExportConfig {
                it.copy(
                  framingMode = ExportFramingMode.FIT,
                  customPanX = 0f,
                  customPanY = 0f,
                  customZoom = 1f
                )
              }
            },
            enabled = !isDefaultFraming,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("export_reset_framing")
          ) {
            Text("Reset")
          }
        }
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(
          modifier = Modifier.fillMaxWidth(),
          contentAlignment = Alignment.Center
        ) {
          val aspect = cfg.aspectRatio.w.toFloat() / cfg.aspectRatio.h.coerceAtLeast(1)
          val maxH = 264.dp
          val targetW = (maxH * aspect).coerceAtMost(maxWidth)
          val targetH = targetW / aspect
          var previewSize by remember { mutableStateOf(IntSize.Zero) }
          Box(
            modifier = Modifier
              .size(width = targetW, height = targetH)
              .clip(RoundedCornerShape(14.dp))
              .background(BoxVisionColors.ObsidianBg)
              .border(1.dp, BoxVisionColors.HairlineBorder, RoundedCornerShape(14.dp))
              .onSizeChanged { previewSize = it }
              .pointerInput(uiState.hardwareBitmap, outW, outH) {
                detectTransformGestures { _, pan, zoom, _ ->
                  val bmpW = uiState.hardwareBitmap?.width ?: outW
                  val bmpH = uiState.hardwareBitmap?.height ?: outH
                  viewModel.updateExportConfig { latest ->
                    ExportFramingGestureMath.applyTransformDelta(
                      config = latest,
                      panX = pan.x,
                      panY = pan.y,
                      zoomChange = zoom,
                      viewportWidth = previewSize.width.toFloat().coerceAtLeast(1f),
                      viewportHeight = previewSize.height.toFloat().coerceAtLeast(1f),
                      imageWidth = bmpW.toFloat().coerceAtLeast(1f),
                      imageHeight = bmpH.toFloat().coerceAtLeast(1f)
                    )
                  }
                }
              }
              .testTag("export_live_preview_viewport")
          ) {
            if (!uiState.isImageMissing && uiState.hardwareBitmap != null) {
              BoomboxGLPreview(
                project = project,
                hardwareBitmap = uiState.hardwareBitmap,
                telemetryEngine = viewModel.audioController.telemetryEngine,
                isPlaying = audioState.isPlaying,
                positionMs = audioState.positionMs,
                reducedMotionOverride = uiState.preferences.reducedMotion,
                framingMode = cfg.framingMode,
                customPanX = cfg.customPanX,
                customPanY = cfg.customPanY,
                customZoom = cfg.customZoom,
                renderScaleOverride = 0.75f,
                modifier = Modifier.fillMaxSize()
              )
            } else {
              Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
              ) {
                Icon(Icons.Filled.BrokenImage, contentDescription = null, tint = BoxVisionColors.WarningAmber)
                Spacer(Modifier.height(6.dp))
                Text("Hardware image unavailable", style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.TextSecondary)
              }
            }

            if (!uiState.isAudioMissing) {
              FilledTonalIconButton(
                onClick = viewModel.audioController::togglePlayPause,
                modifier = Modifier
                  .align(Alignment.BottomEnd)
                  .padding(6.dp)
                  .size(48.dp)
                  .testTag("export_preview_play_pause")
              ) {
                Icon(
                  imageVector = if (audioState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                  contentDescription = if (audioState.isPlaying) "Pause preview audio" else "Play preview audio"
                )
              }
            }
          }
        }
        Spacer(Modifier.height(6.dp))
        Text(
          "Drag to pan · Pinch to zoom · Live audio reactive stage",
          style = MaterialTheme.typography.labelSmall,
          color = BoxVisionColors.TextSecondary
        )
      }

      // Creator Intent Presets
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Creator Export Presets", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(ExportPresetIntent.entries) { intent ->
            ElevatedAssistChip(
              onClick = {
                viewModel.updateExportConfig { cur ->
                  when (intent) {
                    ExportPresetIntent.SOCIAL_VERTICAL -> cur.copy(
                      resolution = ExportResolution.R1080P,
                      aspectRatio = ExportAspectRatio.RATIO_9_16,
                      fps = 60,
                      codec = VideoCodecOption.AVC,
                      videoBitrateMbps = 30
                    )
                    ExportPresetIntent.WIDE_VIDEO -> cur.copy(
                      resolution = ExportResolution.R1080P,
                      aspectRatio = ExportAspectRatio.RATIO_16_9,
                      fps = 60,
                      codec = VideoCodecOption.AVC,
                      videoBitrateMbps = 30
                    )
                    ExportPresetIntent.SQUARE -> cur.copy(
                      resolution = ExportResolution.R1080P,
                      aspectRatio = ExportAspectRatio.RATIO_1_1,
                      fps = 30,
                      codec = VideoCodecOption.AVC,
                      videoBitrateMbps = 20
                    )
                    ExportPresetIntent.HIGH_QUALITY -> cur.copy(
                      resolution = ExportResolution.R1440P,
                      aspectRatio = ExportAspectRatio.RATIO_9_16,
                      fps = 60,
                      codec = VideoCodecOption.HEVC,
                      videoBitrateMbps = 45
                    )
                  }
                }
              },
              label = { Text(intent.label) },
              modifier = Modifier.testTag("export_preset_${intent.name.lowercase()}")
            )
          }
        }
      }

      // Framing & Canvas Composition
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Framing & Canvas Aspect", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(ExportAspectRatio.entries) { ratio ->
            FilterChip(
              selected = cfg.aspectRatio == ratio,
              onClick = { viewModel.updateExportConfig { it.copy(aspectRatio = ratio) } },
              label = { Text(ratio.label) }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          ExportFramingMode.entries.forEach { mode ->
            FilterChip(
              selected = cfg.framingMode == mode,
              onClick = { viewModel.updateExportConfig { it.copy(framingMode = mode) } },
              label = { Text(mode.label) }
            )
          }
        }
        if (cfg.framingMode == ExportFramingMode.CUSTOM) {
          PrecisionSliderRow(
            label = "Zoom",
            value = cfg.customZoom,
            range = 0.6f..2.2f,
            valueFormatter = { "${String.format("%.2f", it)}×" },
            onValueChange = { z -> viewModel.updateExportConfig { it.copy(customZoom = z) } }
          )
          PrecisionSliderRow(
            label = "Pan X",
            value = cfg.customPanX,
            range = -1f..1f,
            valueFormatter = { String.format("%.2f", it) },
            onValueChange = { px -> viewModel.updateExportConfig { it.copy(customPanX = px) } }
          )
          PrecisionSliderRow(
            label = "Pan Y",
            value = cfg.customPanY,
            range = -1f..1f,
            valueFormatter = { String.format("%.2f", it) },
            onValueChange = { py -> viewModel.updateExportConfig { it.copy(customPanY = py) } }
          )
        }
      }

      // Resolution, FPS, Codec & Bitrate
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Video Encoding Settings", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(ExportResolution.entries) { res ->
            FilterChip(
              selected = cfg.resolution == res,
              onClick = { viewModel.updateExportConfig { it.copy(resolution = res) } },
              label = { Text(res.label) }
            )
          }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(24, 30, 60, 120).forEach { fps ->
            FilterChip(
              selected = cfg.fps == fps,
              onClick = { viewModel.updateExportConfig { it.copy(fps = fps) } },
              label = { Text("$fps fps") }
            )
          }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          VideoCodecOption.entries.forEach { codec ->
            FilterChip(
              selected = cfg.codec == codec,
              onClick = { viewModel.updateExportConfig { it.copy(codec = codec) } },
              label = { Text(codec.label) }
            )
          }
        }
        PrecisionSliderRow(
          label = "Video Bitrate",
          value = cfg.videoBitrateMbps.toFloat(),
          range = 8f..60f,
          valueFormatter = { "${it.toInt()} Mbps" },
          onValueChange = { mbps -> viewModel.updateExportConfig { it.copy(videoBitrateMbps = mbps.toInt()) } }
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("Output: ${outW}×${outH}", style = MonoNumericStyle, color = BoxVisionColors.TextSecondary)
          Text(
            "Est: ${String.format("%.1f", estMb)} MB (${formatDurationMs(durMs)})",
            style = MonoNumericStyle,
            color = MaterialTheme.colorScheme.primary
          )
        }
      }

      // Hardware Codec Preflight Check
      if (preflight != null) {
        RackCard(
          borderColor = if (preflight.isSupported) BoxVisionColors.SuccessGreen.copy(alpha = 0.5f) else BoxVisionColors.WarningAmber,
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
              imageVector = if (preflight.isSupported) Icons.Filled.CheckCircle else Icons.Filled.Warning,
              contentDescription = null,
              tint = if (preflight.isSupported) BoxVisionColors.SuccessGreen else BoxVisionColors.WarningAmber
            )
            Text(
              text = preflight.warningOrReason ?: preflight.summary,
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.weight(1f)
            )
          }
          preflight.recommendedFallback?.let { fb ->
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
              onClick = { viewModel.updateExportConfig { fb } },
              modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("export_apply_fallback")
            ) {
              Text("Apply Recommended Fallback (${fb.resolution.label} · ${fb.fps} fps)")
            }
          }
        }
      }

      // Active / Completed / Idle Export Action Card (Scoped to active project)
      when (val st = scopedExportState) {
        is ExportState.Running -> {
          RackCard(borderColor = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth()) {
            Text("Rendering MP4…", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
              progress = { st.progress.coerceIn(0f, 1f) },
              modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text("${st.renderedFrames} / ${st.totalFrames} frames", style = MonoNumericStyle)
              Text(
                st.estimatedRemainingMs?.let { "ETA ${formatDurationMs(it)}" } ?: "Encoding…",
                style = MonoNumericStyle,
                color = BoxVisionColors.TextSecondary
              )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
              onClick = viewModel::cancelMp4Export,
              modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("export_cancel_button")
            ) {
              Text("Cancel Export", color = BoxVisionColors.ErrorCrimson)
            }
          }
        }
        is ExportState.Completed -> {
          RackCard(borderColor = BoxVisionColors.SuccessGreen, modifier = Modifier.fillMaxWidth()) {
            Text("Export Complete", style = MaterialTheme.typography.titleMedium, color = BoxVisionColors.SuccessGreen)
            Text(
              "Saved to Movies/BoxVision/${st.fileName} (${String.format("%.1f", st.sizeBytes / (1024.0 * 1024.0))} MB)",
              style = MaterialTheme.typography.bodySmall,
              color = BoxVisionColors.TextSecondary
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(
                onClick = {
                  val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(st.outputUri, "video/mp4")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                  }
                  runCatching { context.startActivity(viewIntent) }.onFailure {
                    scope.launch { snackbarHostState.showSnackbar("No video player installed on this device.") }
                  }
                },
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
              ) { Text("Play Video") }
              Button(
                onClick = {
                  val share = Intent(Intent.ACTION_SEND).apply {
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_STREAM, st.outputUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                  }
                  runCatching { context.startActivity(Intent.createChooser(share, "Share BoxVision MP4")) }.onFailure {
                    scope.launch { snackbarHostState.showSnackbar("No sharing app available on this device.") }
                  }
                },
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
              ) { Text("Share MP4") }
            }
            Spacer(Modifier.height(6.dp))
            TextButton(
              onClick = ExportStateHolder::reset,
              modifier = Modifier.align(Alignment.End).defaultMinSize(minHeight = 48.dp)
            ) {
              Text("Export Another")
            }
          }
        }
        is ExportState.Failed, is ExportState.Cancelled -> {
          val msg = if (st is ExportState.Failed) st.message else (st as ExportState.Cancelled).message
          RackCard(borderColor = BoxVisionColors.ErrorCrimson, modifier = Modifier.fillMaxWidth()) {
            Text(msg, style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.ErrorCrimson)
            Spacer(Modifier.height(8.dp))
            Button(
              onClick = { triggerExportWithNotifCheck() },
              enabled = !uiState.isImageMissing && !uiState.isAudioMissing && otherProjectExportState !is ExportState.Running,
              modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
            ) { Text("Retry Export MP4") }
          }
        }
        ExportState.Idle -> {
          val blockedByOtherRunning = otherProjectExportState is ExportState.Running
          Button(
            onClick = { triggerExportWithNotifCheck() },
            enabled = !uiState.isImageMissing && !uiState.isAudioMissing && durMs > 0L && !blockedByOtherRunning,
            modifier = Modifier
              .fillMaxWidth()
              .defaultMinSize(minHeight = 54.dp)
              .testTag("export_start_button")
          ) {
            Icon(Icons.Filled.MovieCreation, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
              if (blockedByOtherRunning) "Export Busy (Another Project)" else "Export MP4 to Gallery",
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      }
    }
  }
}
