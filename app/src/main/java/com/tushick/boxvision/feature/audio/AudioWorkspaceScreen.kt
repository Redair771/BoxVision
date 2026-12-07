package com.tushick.boxvision.feature.audio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tushick.boxvision.core.ui.components.RackCard
import com.tushick.boxvision.core.ui.components.StudioDestination
import com.tushick.boxvision.core.ui.components.StudioEditorDock
import com.tushick.boxvision.core.ui.components.formatDurationMs
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import com.tushick.boxvision.feature.studio.StudioViewModel
import kotlin.math.abs

private enum class WaveformDragTarget {
  NONE,
  TRIM_START,
  TRIM_END,
  PLAYHEAD
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioWorkspaceScreen(
  viewModel: StudioViewModel,
  onBack: () -> Unit,
  onNavigateDestination: (StudioDestination) -> Unit
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val audioState by viewModel.audioUiState.collectAsStateWithLifecycle()
  val project = uiState.project

  val audioPicker = rememberLauncherForActivityResult(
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
          IconButton(onClick = onBack, modifier = Modifier.testTag("audio_back_button")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Studio")
          }
        },
        title = { Text("Audio & Trim", style = MaterialTheme.typography.titleMedium) },
        actions = {
          FilledTonalButton(
            onClick = { audioPicker.launch(arrayOf("audio/*")) },
            modifier = Modifier.padding(end = 8.dp).testTag("audio_pick_track_button")
          ) {
            Icon(Icons.Filled.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Choose Track")
          }
        }
      )
    },
    bottomBar = {
      StudioEditorDock(
        activeDestination = StudioDestination.AUDIO,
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

    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      uiState.statusBanner?.let { msg ->
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
          modifier = Modifier.fillMaxWidth()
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

      // Track metadata & customization card
      var editingMetadata by remember(project.id) { mutableStateOf(false) }
      var draftTitle by remember(project.id, project.audioMetadata.title) { mutableStateOf(project.audioMetadata.title) }
      var draftArtist by remember(project.id, project.audioMetadata.artist) { mutableStateOf(project.audioMetadata.artist) }
      var draftAlbum by remember(project.id, project.audioMetadata.album) { mutableStateOf(project.audioMetadata.album) }

      RackCard(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(
            modifier = Modifier
              .weight(1f)
              .clickable {
                draftTitle = project.audioMetadata.title
                draftArtist = project.audioMetadata.artist
                draftAlbum = project.audioMetadata.album
                editingMetadata = !editingMetadata
              }
          ) {
            Text(
              text = project.audioMetadata.title,
              style = MaterialTheme.typography.titleMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            val subtitleParts = buildList {
              add(project.audioMetadata.artist)
              if (project.audioMetadata.album.isNotBlank()) add(project.audioMetadata.album)
              add(audioState.statusMessage)
            }
            Text(
              text = subtitleParts.joinToString(" · "),
              style = MaterialTheme.typography.bodySmall,
              color = BoxVisionColors.TextSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = {
                draftTitle = project.audioMetadata.title
                draftArtist = project.audioMetadata.artist
                draftAlbum = project.audioMetadata.album
                editingMetadata = !editingMetadata
              },
              modifier = Modifier.size(48.dp).testTag("audio_edit_metadata_button")
            ) {
              Icon(
                imageVector = if (editingMetadata) Icons.Filled.ExpandLess else Icons.Filled.Edit,
                contentDescription = if (editingMetadata) "Close metadata editor" else "Edit song metadata",
                tint = if (editingMetadata) MaterialTheme.colorScheme.primary else BoxVisionColors.TextPrimary
              )
            }
            IconButton(
              onClick = {
                viewModel.updateAudioTrim(audioState.trimStartMs, audioState.trimEndMs, !audioState.loopEnabled)
              },
              modifier = Modifier.size(48.dp).testTag("audio_loop_toggle")
            ) {
              Icon(
                imageVector = Icons.Filled.Repeat,
                contentDescription = "Toggle loop playback",
                tint = if (audioState.loopEnabled) MaterialTheme.colorScheme.primary else BoxVisionColors.TextMuted
              )
            }
          }
        }

        AnimatedVisibility(visible = editingMetadata) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            HorizontalDivider(color = BoxVisionColors.HairlineBorder)
            Text(
              text = "Track Metadata (updates Screen & Mapped Overlays)",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary
            )
            OutlinedTextField(
              value = draftTitle,
              onValueChange = { draftTitle = it.take(80) },
              label = { Text("Song Title") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("audio_meta_title_input")
            )
            OutlinedTextField(
              value = draftArtist,
              onValueChange = { draftArtist = it.take(80) },
              label = { Text("Artist") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("audio_meta_artist_input")
            )
            OutlinedTextField(
              value = draftAlbum,
              onValueChange = { draftAlbum = it.take(80) },
              label = { Text("Album / Subtitle (optional)") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("audio_meta_album_input")
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              OutlinedButton(
                onClick = {
                  viewModel.resetAudioMetadataToFileTags()
                  editingMetadata = false
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("audio_meta_reset_button")
              ) { Text("Reset Tags") }
              Spacer(Modifier.weight(1f))
              TextButton(
                onClick = {
                  draftTitle = project.audioMetadata.title
                  draftArtist = project.audioMetadata.artist
                  draftAlbum = project.audioMetadata.album
                  editingMetadata = false
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("audio_meta_cancel_button")
              ) { Text("Cancel") }
              Button(
                onClick = {
                  viewModel.updateAudioMetadata(draftTitle, draftArtist, draftAlbum)
                  editingMetadata = false
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("audio_meta_save_button")
              ) { Text("Save") }
            }
          }
        }

        Spacer(Modifier.height(10.dp))

        // Transport controls
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledIconButton(
              onClick = viewModel.audioController::togglePlayPause,
              enabled = audioState.durationMs > 0L,
              colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color(0xFF061018)
              ),
              modifier = Modifier.size(48.dp).testTag("audio_play_pause")
            ) {
              Icon(
                if (audioState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (audioState.isPlaying) "Pause" else "Play"
              )
            }
            OutlinedIconButton(
              onClick = { viewModel.audioController.seekTo(audioState.trimStartMs) },
              enabled = audioState.durationMs > 0L,
              modifier = Modifier.size(48.dp)
            ) {
              Icon(Icons.Filled.SkipPrevious, contentDescription = "Jump to Trim Start")
            }
          }

          Column(horizontalAlignment = Alignment.End) {
            Text(
              text = "${formatDurationMs(audioState.positionMs)} / ${formatDurationMs(audioState.durationMs)}",
              style = MonoNumericStyle,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.primary
            )
            val clipSpan = (audioState.trimEndMs - audioState.trimStartMs).coerceAtLeast(0L)
            Text(
              text = "Clip: ${formatDurationMs(clipSpan)}",
              style = MaterialTheme.typography.labelSmall,
              color = BoxVisionColors.TextSecondary
            )
          }
        }
      }

      // Interactive 160-bin waveform & trim handles
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Waveform & Trim Range", style = MaterialTheme.typography.titleSmall)
          TextButton(
            onClick = { viewModel.updateAudioTrim(0L, audioState.durationMs, audioState.loopEnabled) },
            enabled = audioState.durationMs > 0L
          ) { Text("Reset Trim") }
        }
        Text(
          "Drag the amber In/Out handles to trim export length, or drag inside to scrub.",
          style = MaterialTheme.typography.labelSmall,
          color = BoxVisionColors.TextSecondary
        )
        Spacer(Modifier.height(10.dp))

        WaveformTrimmerCanvas(
          bins = audioState.waveformBins,
          durationMs = audioState.durationMs,
          trimStartMs = audioState.trimStartMs,
          trimEndMs = audioState.trimEndMs,
          positionMs = audioState.positionMs,
          accentColor = MaterialTheme.colorScheme.primary,
          onTrimLive = { s, e -> viewModel.audioController.updateTrimAndLoop(s, e, audioState.loopEnabled) },
          onTrimCommit = { s, e -> viewModel.updateAudioTrim(s, e, audioState.loopEnabled) },
          onSeek = viewModel.audioController::seekTo,
          modifier = Modifier
            .fillMaxWidth()
            .height(128.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(BoxVisionColors.ObsidianBg)
            .testTag("audio_waveform_trimmer")
        )

        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("In: ${formatDurationMs(audioState.trimStartMs)}", style = MonoNumericStyle, color = BoxVisionColors.AmberAccent)
          Text("Out: ${formatDurationMs(audioState.trimEndMs)}", style = MonoNumericStyle, color = BoxVisionColors.AmberAccent)
        }
      }

      // Live FFT Spectrum & Stereo Meters Card
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Live FFT Spectrum & Stereo Telemetry", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(10.dp))

        val accent = MaterialTheme.colorScheme.primary
        Canvas(
          modifier = Modifier
            .fillMaxWidth()
            .height(84.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(BoxVisionColors.ObsidianBg)
        ) {
          val bands = audioState.uiBandsPreview
          val n = bands.size.coerceAtLeast(1)
          val gap = 4.dp.toPx()
          val barW = ((size.width - gap * (n + 1)) / n).coerceAtLeast(2f)
          bands.forEachIndexed { idx, level ->
            val h = (level.coerceIn(0f, 1f) * (size.height - 12.dp.toPx())).coerceAtLeast(3f)
            val x = gap + idx * (barW + gap)
            val y = size.height - h - 6.dp.toPx()
            drawRoundRect(
              color = accent.copy(alpha = 0.35f + level * 0.65f),
              topLeft = Offset(x, y),
              size = Size(barW, h),
              cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            )
          }
        }

        Spacer(Modifier.height(12.dp))
        TelemetryBarRow("Sub-Bass", audioState.uiSubBass, BoxVisionColors.CyanAccent)
        TelemetryBarRow("Bass", audioState.uiBass, BoxVisionColors.LimeAccent)
        TelemetryBarRow("Midrange", audioState.uiMid, BoxVisionColors.AmberAccent)
        TelemetryBarRow("Treble", audioState.uiTreble, BoxVisionColors.VioletAccent)
        Spacer(Modifier.height(6.dp))
        TelemetryBarRow("Left RMS / Peak", audioState.uiLeftRms, MaterialTheme.colorScheme.primary, peak = audioState.uiLeftPeak)
        TelemetryBarRow("Right RMS / Peak", audioState.uiRightRms, MaterialTheme.colorScheme.primary, peak = audioState.uiRightPeak)
      }
    }
  }
}

@Composable
private fun TelemetryBarRow(
  label: String,
  value: Float,
  color: Color,
  peak: Float? = null
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = BoxVisionColors.TextSecondary, modifier = Modifier.width(106.dp))
    Box(
      modifier = Modifier
        .weight(1f)
        .height(8.dp)
        .clip(RoundedCornerShape(4.dp))
        .background(BoxVisionColors.ObsidianBg)
    ) {
      Box(
        modifier = Modifier
          .fillMaxHeight()
          .fillMaxWidth(value.coerceIn(0f, 1f))
          .background(color)
      )
      if (peak != null) {
        Box(
          modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth(peak.coerceIn(0f, 1f))
            .background(BoxVisionColors.ErrorCrimson.copy(alpha = 0.25f))
        )
      }
    }
    Text("${(value * 100).toInt()}%", style = MonoNumericStyle, modifier = Modifier.width(40.dp))
  }
}

@Composable
private fun WaveformTrimmerCanvas(
  bins: FloatArray,
  durationMs: Long,
  trimStartMs: Long,
  trimEndMs: Long,
  positionMs: Long,
  accentColor: Color,
  onTrimLive: (Long, Long) -> Unit,
  onTrimCommit: (Long, Long) -> Unit,
  onSeek: (Long) -> Unit,
  modifier: Modifier = Modifier
) {
  val density = LocalDensity.current
  val handleHitPx = with(density) { 28.dp.toPx() }
  var widthPx by remember { mutableFloatStateOf(1f) }
  val curDuration by rememberUpdatedState(durationMs)
  val curStart by rememberUpdatedState(trimStartMs)
  val curEnd by rememberUpdatedState(trimEndMs)
  val curOnTrimLive by rememberUpdatedState(onTrimLive)
  val curOnTrimCommit by rememberUpdatedState(onTrimCommit)
  val curOnSeek by rememberUpdatedState(onSeek)

  Canvas(
    modifier = modifier
      .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
      .pointerInput(durationMs) {
        awaitEachGesture {
          val down = awaitFirstDown()
          if (curDuration <= 0L) return@awaitEachGesture
          val startX = (curStart.toFloat() / curDuration) * widthPx
          val endX = (curEnd.toFloat() / curDuration) * widthPx
          val target = when {
            abs(down.position.x - startX) <= handleHitPx -> WaveformDragTarget.TRIM_START
            abs(down.position.x - endX) <= handleHitPx -> WaveformDragTarget.TRIM_END
            else -> WaveformDragTarget.PLAYHEAD
          }
          fun xToMs(x: Float): Long = ((x / widthPx).coerceIn(0f, 1f) * curDuration).toLong()

          var pendingStart = curStart
          var pendingEnd = curEnd
          var trimEdited = false

          if (target == WaveformDragTarget.PLAYHEAD) curOnSeek(xToMs(down.position.x))
          down.consume()

          while (true) {
            val ev = awaitPointerEvent()
            val ch = ev.changes.firstOrNull() ?: break
            if (!ch.pressed) break
            val ms = xToMs(ch.position.x)
            when (target) {
              WaveformDragTarget.TRIM_START -> {
                pendingStart = ms.coerceIn(0L, (pendingEnd - 500L).coerceAtLeast(0L))
                trimEdited = true
                curOnTrimLive(pendingStart, pendingEnd)
              }
              WaveformDragTarget.TRIM_END -> {
                pendingEnd = ms.coerceIn((pendingStart + 500L).coerceAtMost(curDuration), curDuration)
                trimEdited = true
                curOnTrimLive(pendingStart, pendingEnd)
              }
              WaveformDragTarget.PLAYHEAD -> curOnSeek(ms)
              WaveformDragTarget.NONE -> Unit
            }
            ch.consume()
          }
          if (trimEdited) {
            curOnTrimCommit(pendingStart, pendingEnd)
          }
        }
      }
  ) {
    val n = bins.size.coerceAtLeast(1)
    val barStep = size.width / n
    val barW = (barStep * 0.68f).coerceAtLeast(1.5f)
    val midY = size.height * 0.5f

    val trimStartX = if (durationMs > 0L) (trimStartMs.toFloat() / durationMs) * size.width else 0f
    val trimEndX = if (durationMs > 0L) (trimEndMs.toFloat() / durationMs) * size.width else size.width
    val playX = if (durationMs > 0L) (positionMs.toFloat() / durationMs) * size.width else 0f

    // Highlight active trimmed window
    drawRect(
      color = accentColor.copy(alpha = 0.08f),
      topLeft = Offset(trimStartX, 0f),
      size = Size((trimEndX - trimStartX).coerceAtLeast(1f), size.height)
    )

    bins.forEachIndexed { idx, amp ->
      val x = idx * barStep + barStep * 0.16f
      val inRange = x in trimStartX..trimEndX
      val h = (amp.coerceIn(0.03f, 1f) * size.height * 0.78f)
      drawRoundRect(
        color = if (inRange) accentColor else BoxVisionColors.TextMuted.copy(alpha = 0.35f),
        topLeft = Offset(x, midY - h * 0.5f),
        size = Size(barW, h),
        cornerRadius = CornerRadius(2f, 2f)
      )
    }

    // Playhead cursor
    drawLine(Color.White, Offset(playX, 0f), Offset(playX, size.height), strokeWidth = 2.dp.toPx())

    // Trim In/Out handles
    drawLine(BoxVisionColors.AmberAccent, Offset(trimStartX, 0f), Offset(trimStartX, size.height), strokeWidth = 3.dp.toPx())
    drawCircle(BoxVisionColors.AmberAccent, radius = 8.dp.toPx(), center = Offset(trimStartX, 14.dp.toPx()))
    drawLine(BoxVisionColors.AmberAccent, Offset(trimEndX, 0f), Offset(trimEndX, size.height), strokeWidth = 3.dp.toPx())
    drawCircle(BoxVisionColors.AmberAccent, radius = 8.dp.toPx(), center = Offset(trimEndX, size.height - 14.dp.toPx()))
  }
}
