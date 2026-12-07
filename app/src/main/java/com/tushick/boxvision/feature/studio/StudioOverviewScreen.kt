package com.tushick.boxvision.feature.studio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tushick.boxvision.core.model.VisualizerCatalog
import com.tushick.boxvision.core.ui.components.RackCard
import com.tushick.boxvision.core.ui.components.StudioDestination
import com.tushick.boxvision.core.ui.components.StudioEditorDock
import com.tushick.boxvision.core.ui.components.formatDurationMs
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import com.tushick.boxvision.engine.graphics.BoomboxGLPreview

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioOverviewScreen(
  viewModel: StudioViewModel,
  onBackToLibrary: () -> Unit,
  onNavigateDestination: (StudioDestination) -> Unit,
  onOpenSettings: () -> Unit,
  onOpenDiagnostics: () -> Unit
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val audioState by viewModel.audioUiState.collectAsStateWithLifecycle()
  val project = uiState.project
  var showOverflow by remember { mutableStateOf(false) }
  var showDecalsDialog by remember { mutableStateOf(false) }

  val relinkPhotoLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia()
  ) { uri ->
    if (uri != null) viewModel.relinkImage(uri)
  }

  val relinkAudioLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) viewModel.importAudioTrack(uri)
  }

  Scaffold(
    containerColor = BoxVisionColors.ObsidianBg,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = BoxVisionColors.ObsidianBg),
        navigationIcon = {
          IconButton(
            onClick = onBackToLibrary,
            modifier = Modifier.testTag("studio_back_button")
          ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Library")
          }
        },
        title = {
          Column {
            Text(
              text = project?.name ?: "Studio",
              style = MaterialTheme.typography.titleMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              val saveColor = when (uiState.saveStatus) {
                SaveStatus.SAVED -> BoxVisionColors.SuccessGreen
                SaveStatus.SAVING -> MaterialTheme.colorScheme.primary
                SaveStatus.UNSAVED -> BoxVisionColors.WarningAmber
              }
              Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(saveColor))
              Text(
                text = uiState.saveStatus.label,
                style = MaterialTheme.typography.labelSmall,
                color = BoxVisionColors.TextSecondary
              )
            }
          }
        },
        actions = {
          IconButton(
            onClick = viewModel::undo,
            enabled = uiState.canUndo,
            modifier = Modifier.testTag("studio_undo")
          ) {
            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
          }
          IconButton(
            onClick = viewModel::redo,
            enabled = uiState.canRedo,
            modifier = Modifier.testTag("studio_redo")
          ) {
            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
          }
          Box {
            IconButton(
              onClick = { showOverflow = true },
              modifier = Modifier.testTag("studio_overflow")
            ) {
              Icon(Icons.Filled.MoreVert, contentDescription = "Studio options")
            }
            DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
              DropdownMenuItem(
                text = { Text("Hardware Decals") },
                leadingIcon = { Icon(Icons.Filled.Loyalty, contentDescription = null) },
                onClick = { showOverflow = false; showDecalsDialog = true }
              )
              DropdownMenuItem(
                text = { Text("Replace Photo") },
                leadingIcon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = null) },
                onClick = {
                  showOverflow = false
                  relinkPhotoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
              )
              DropdownMenuItem(
                text = { Text("Studio Settings") },
                leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null) },
                onClick = { showOverflow = false; onOpenSettings() }
              )
              DropdownMenuItem(
                text = { Text("Crash & Diagnostics") },
                leadingIcon = { Icon(Icons.Filled.BugReport, contentDescription = null) },
                onClick = { showOverflow = false; onOpenDiagnostics() }
              )
            }
          }
        }
      )
    },
    bottomBar = {
      StudioEditorDock(
        activeDestination = null,
        onSelect = onNavigateDestination
      )
    }
  ) { innerPadding ->
    if (uiState.isLoading || project == null) {
      Box(
        modifier = Modifier.fillMaxSize().padding(innerPadding),
        contentAlignment = Alignment.Center
      ) {
        CircularProgressIndicator()
      }
      return@Scaffold
    }

    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .padding(horizontal = 12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      uiState.statusBanner?.let { msg ->
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
          modifier = Modifier.fillMaxWidth()
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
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

      // Central live OpenGL ES 3.0 Boombox canvas
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
          .clip(RoundedCornerShape(18.dp))
          .background(BoxVisionColors.SlateSurface)
      ) {
        if (uiState.isImageMissing || uiState.hardwareBitmap == null) {
          Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            Icon(Icons.Filled.BrokenImage, contentDescription = null, tint = BoxVisionColors.WarningAmber, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(10.dp))
            Text("Hardware photo unavailable", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text("Relink a hardware image to restore the live visualizer stage.", style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.TextSecondary)
            Spacer(Modifier.height(14.dp))
            Button(
              onClick = {
                relinkPhotoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
              },
              modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) { Text("Relink Hardware Photo") }
          }
        } else {
          BoomboxGLPreview(
            project = project,
            hardwareBitmap = uiState.hardwareBitmap,
            telemetryEngine = viewModel.audioController.telemetryEngine,
            isPlaying = audioState.isPlaying,
            positionMs = audioState.positionMs,
            reducedMotionOverride = uiState.preferences.reducedMotion,
            modifier = Modifier.fillMaxSize().testTag("studio_gl_preview")
          )

          // Top status pill overlay
          val theme = VisualizerCatalog.findById(project.visualConfig.themeId)
          Surface(
            shape = RoundedCornerShape(99.dp),
            color = BoxVisionColors.ObsidianBg.copy(alpha = 0.78f),
            border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
            modifier = Modifier
              .align(Alignment.TopStart)
              .padding(10.dp)
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = "${theme.id} · ${theme.name}",
                style = MaterialTheme.typography.labelSmall,
                color = BoxVisionColors.TextPrimary
              )
              Text(
                text = "· ${project.visualConfig.qualityTier.label}",
                style = MonoNumericStyle,
                color = MaterialTheme.colorScheme.primary
              )
            }
          }
        }
      }

      // Interactive scrubbable transport & audio status strip
      var isScrubbing by remember { mutableStateOf(false) }
      var scrubFraction by remember { mutableFloatStateOf(0f) }
      var wasPlayingBeforeScrub by remember { mutableStateOf(false) }

      val trimStart = audioState.trimStartMs.coerceAtLeast(0L)
      val trimEnd = audioState.trimEndMs.coerceAtLeast(trimStart)
      val span = (trimEnd - trimStart).coerceAtLeast(1L)
      val liveFraction = ((audioState.positionMs - trimStart).toFloat() / span).coerceIn(0f, 1f)
      val displayFraction = if (isScrubbing) scrubFraction else liveFraction
      val displayPosMs = if (isScrubbing) trimStart + (displayFraction * span).toLong() else audioState.positionMs
      val isTrimmed = trimStart > 0L || (audioState.durationMs > 0L && trimEnd < audioState.durationMs)

      RackCard(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          FilledIconButton(
            onClick = {
              if (uiState.isAudioMissing) {
                relinkAudioLauncher.launch(arrayOf("audio/*"))
              } else {
                viewModel.audioController.togglePlayPause()
              }
            },
            colors = IconButtonDefaults.filledIconButtonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = Color(0xFF061018)
            ),
            modifier = Modifier
              .size(48.dp)
              .testTag("studio_play_pause")
          ) {
            Icon(
              imageVector = when {
                uiState.isAudioMissing -> Icons.Filled.AudioFile
                audioState.isPlaying -> Icons.Filled.Pause
                else -> Icons.Filled.PlayArrow
              },
              contentDescription = if (audioState.isPlaying) "Pause audio" else "Play audio"
            )
          }

          Column(modifier = Modifier.weight(1f)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Row(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                Text(
                  text = project.audioMetadata.title,
                  style = MaterialTheme.typography.titleSmall,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f, fill = false)
                )
                if (isTrimmed && !uiState.isAudioMissing) {
                  Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                  ) {
                    Text(
                      text = "TRIM",
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                  }
                }
              }
              Text(
                text = if (uiState.isAudioMissing) {
                  "No Track"
                } else {
                  "${formatDurationMs(displayPosMs)} / ${formatDurationMs(trimEnd)}"
                },
                style = MonoNumericStyle,
                fontWeight = FontWeight.SemiBold,
                color = if (uiState.isAudioMissing) BoxVisionColors.WarningAmber else BoxVisionColors.TextPrimary
              )
            }
            Slider(
              value = if (uiState.isAudioMissing) 0f else displayFraction,
              onValueChange = { frac ->
                if (!uiState.isAudioMissing && span > 1L) {
                  if (!isScrubbing) {
                    isScrubbing = true
                    wasPlayingBeforeScrub = audioState.isPlaying
                    if (audioState.isPlaying) {
                      viewModel.audioController.pause()
                    }
                  }
                  scrubFraction = frac.coerceIn(0f, 1f)
                  val targetMs = trimStart + (scrubFraction * span).toLong()
                  viewModel.audioController.seekTo(targetMs)
                }
              },
              onValueChangeFinished = {
                if (isScrubbing) {
                  val targetMs = trimStart + (scrubFraction * span).toLong()
                  isScrubbing = false
                  viewModel.audioController.seekTo(targetMs)
                  if (wasPlayingBeforeScrub) {
                    wasPlayingBeforeScrub = false
                    viewModel.audioController.play()
                  }
                }
              },
              enabled = !uiState.isAudioMissing && span > 1L,
              modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .testTag("studio_transport_slider")
            )
          }
        }
      }
    }
  }

  if (showDecalsDialog && project != null) {
    HardwareDecalsDialog(
      decals = project.decals,
      accentHex = project.visualConfig.colorLab.globalAccentHex,
      onSaveDecals = { updated ->
        viewModel.mutateProject { it.copy(decals = updated) }
      },
      onDismiss = { showDecalsDialog = false }
    )
  }
}
