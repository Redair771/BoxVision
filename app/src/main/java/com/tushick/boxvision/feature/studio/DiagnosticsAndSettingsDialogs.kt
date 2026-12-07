package com.tushick.boxvision.feature.studio

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.core.persistence.SnapStrength
import com.tushick.boxvision.core.persistence.StudioPreferences
import com.tushick.boxvision.core.ui.components.PrecisionSliderRow
import com.tushick.boxvision.core.ui.components.RackCard
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import com.tushick.boxvision.core.ui.theme.parseColorSafe
import com.tushick.boxvision.diagnostics.CrashLogger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun StudioSettingsDialog(
  preferences: StudioPreferences,
  onSetAccent: (StudioAccentPreset) -> Unit,
  onSetReducedMotion: (Boolean) -> Unit,
  onSetLoupeEnabled: (Boolean) -> Unit,
  onSetSnapStrength: (SnapStrength) -> Unit,
  onSetGridGuides: (Boolean) -> Unit,
  onSetOneHandedMode: (Boolean) -> Unit,
  onDismiss: () -> Unit
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Studio Settings") },
    text = {
      LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.heightIn(max = 420.dp)
      ) {
        item {
          Text("Creator Accent Palette", style = MaterialTheme.typography.titleSmall)
          Spacer(Modifier.height(6.dp))
          Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth()
          ) {
            StudioAccentPreset.entries.forEach { preset ->
              val selected = preset == preferences.accentPreset
              Box(
                modifier = Modifier
                  .size(48.dp)
                  .clip(CircleShape)
                  .clickable { onSetAccent(preset) },
                contentAlignment = Alignment.Center
              ) {
                Box(
                  modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(parseColorSafe(preset.hex)),
                  contentAlignment = Alignment.Center
                ) {
                  if (selected) {
                    Icon(
                      Icons.Filled.Check,
                      contentDescription = preset.label,
                      tint = BoxVisionColors.ObsidianBg,
                      modifier = Modifier.size(18.dp)
                    )
                  }
                }
              }
            }
          }
          Text(
            preferences.accentPreset.label,
            style = MaterialTheme.typography.labelSmall,
            color = BoxVisionColors.TextSecondary,
            modifier = Modifier.padding(top = 4.dp)
          )
        }

        item {
          SettingsToggleRow(
            title = "Calibration Magnifier Loupe",
            subtitle = "Show 3× zoom loupe while dragging corners",
            checked = preferences.loupeEnabled,
            onCheckedChange = onSetLoupeEnabled
          )
        }

        item {
          Text("Edge Snap Strength", style = MaterialTheme.typography.titleSmall)
          Spacer(Modifier.height(6.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SnapStrength.entries.forEach { snap ->
              FilterChip(
                selected = snap == preferences.snapStrength,
                onClick = { onSetSnapStrength(snap) },
                label = { Text(snap.label) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
              )
            }
          }
        }

        item {
          SettingsToggleRow(
            title = "Rule-of-Thirds Grid Guides",
            subtitle = "Display alignment guides in Mapping workspace",
            checked = preferences.showGridGuides,
            onCheckedChange = onSetGridGuides
          )
        }

        item {
          SettingsToggleRow(
            title = "One-Handed Bottom Controls",
            subtitle = "Keep calibration tools anchored in thumb reach",
            checked = preferences.oneHandedMode,
            onCheckedChange = onSetOneHandedMode
          )
        }

        item {
          SettingsToggleRow(
            title = "Reduced Motion Mode",
            subtitle = "Soften rapid strobe, particle burst, and glitch motion",
            checked = preferences.reducedMotion,
            onCheckedChange = onSetReducedMotion
          )
        }
      }
    },
    confirmButton = {
      Button(onClick = onDismiss, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
        Text("Done")
      }
    }
  )
}

@Composable
private fun SettingsToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 48.dp)
      .clickable { onCheckedChange(!checked) }
      .padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
      Text(title, style = MaterialTheme.typography.bodyMedium)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.TextSecondary)
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

@Composable
fun DiagnosticsLogsDialog(onDismiss: () -> Unit) {
  val reports by CrashLogger.reports.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var shareError by remember { mutableStateOf<String?>(null) }

  fun shareFormat(fmt: String) {
    shareError = null
    runCatching {
      val uri = CrashLogger.exportReportUri(context, fmt)
        ?: error("Unable to generate diagnostic report file.")
      val mime = when (fmt) {
        "json" -> "application/json"
        "md" -> "text/markdown"
        else -> "text/plain"
      }
      val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      context.startActivity(Intent.createChooser(intent, "Export BoxVision Diagnostics"))
    }.onFailure { err ->
      shareError = err.message ?: "No compatible share target found."
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Diagnostics & Crash Logs") },
    text = {
      Column(modifier = Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          "Secrets and tokens are automatically redacted before saving or sharing.",
          style = MaterialTheme.typography.bodySmall,
          color = BoxVisionColors.TextSecondary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedButton(
            onClick = { shareFormat("txt") },
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
          ) { Text("TXT") }
          OutlinedButton(
            onClick = { shareFormat("md") },
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
          ) { Text("MD") }
          OutlinedButton(
            onClick = { shareFormat("json") },
            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
          ) { Text("JSON") }
        }
        shareError?.let { msg ->
          Text(msg, style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.ErrorCrimson)
        }
        if (reports.isEmpty()) {
          RackCard(modifier = Modifier.fillMaxWidth()) {
            Text("No crash or error reports recorded.", style = MaterialTheme.typography.bodyMedium)
            Text(
              "Breadcrumbs and active studio snapshots are captured automatically.",
              style = MaterialTheme.typography.bodySmall,
              color = BoxVisionColors.TextSecondary
            )
          }
        } else {
          LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(reports, key = { it.id }) { r ->
              val time = SimpleDateFormat("MMM d HH:mm:ss", Locale.US).format(Date(r.timestampMs))
              RackCard(modifier = Modifier.fillMaxWidth()) {
                Text("[${r.severity}] ${r.tag} · $time", style = MonoNumericStyle, color = BoxVisionColors.WarningAmber)
                Spacer(Modifier.height(2.dp))
                Text(r.message, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(r.studioSnapshot, style = MaterialTheme.typography.labelSmall, color = BoxVisionColors.TextMuted)
              }
            }
          }
        }
      }
    },
    dismissButton = {
      if (reports.isNotEmpty()) {
        TextButton(
          onClick = CrashLogger::clearAll,
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) {
          Text("Clear All", color = BoxVisionColors.ErrorCrimson)
        }
      }
    },
    confirmButton = {
      Button(onClick = onDismiss, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text("Close") }
    }
  )
}

@Composable
fun HardwareDecalsDialog(
  decals: List<HardwareDecal>,
  accentHex: String,
  onSaveDecals: (List<HardwareDecal>) -> Unit,
  onDismiss: () -> Unit
) {
  var customText by remember { mutableStateOf("BOXVISION") }
  var selectedStyle by remember { mutableStateOf(DecalPresetStyle.REC) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Hardware Decals & Badges") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.heightIn(max = 440.dp)) {
        Text("Add tactile retro chassis badges:", style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.TextSecondary)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DecalPresetStyle.entries.take(3).forEach { style ->
            FilterChip(
              selected = selectedStyle == style,
              onClick = { selectedStyle = style; customText = style.defaultText },
              label = { Text(style.label, maxLines = 1) },
              modifier = Modifier.weight(1f)
            )
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          DecalPresetStyle.entries.drop(3).forEach { style ->
            FilterChip(
              selected = selectedStyle == style,
              onClick = { selectedStyle = style; customText = style.defaultText },
              label = { Text(style.label, maxLines = 1) },
              modifier = Modifier.weight(1f)
            )
          }
        }
        OutlinedTextField(
          value = customText,
          onValueChange = { customText = it.take(20) },
          label = { Text("Badge Label") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        Button(
          onClick = {
            val added = HardwareDecal(
              id = "decal_${System.currentTimeMillis()}",
              style = selectedStyle,
              text = customText.ifBlank { selectedStyle.defaultText },
              x = 500f,
              y = (240f + decals.size * 48f).coerceAtMost(820f),
              colorHex = accentHex
            )
            onSaveDecals(decals + added)
          },
          modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
        ) {
          Icon(Icons.Filled.Add, contentDescription = null)
          Spacer(Modifier.width(6.dp))
          Text("Add Decal Badge")
        }

        if (decals.isNotEmpty()) {
          LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(decals, key = { it.id }) { d ->
              Surface(
                shape = RoundedCornerShape(10.dp),
                color = BoxVisionColors.GraphiteElevated,
                border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder)
              ) {
                Column(modifier = Modifier.padding(10.dp)) {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Text(d.text, style = MaterialTheme.typography.titleSmall, color = parseColorSafe(d.colorHex))
                    IconButton(
                      onClick = { onSaveDecals(decals.filterNot { it.id == d.id }) },
                      modifier = Modifier.testTag("delete_decal_${d.id}")
                    ) {
                      Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove badge", tint = BoxVisionColors.ErrorCrimson)
                    }
                  }
                  PrecisionSliderRow(
                    label = "X Position",
                    value = d.x,
                    range = 80f..920f,
                    valueFormatter = { "${it.toInt()}" },
                    onValueChange = { newX ->
                      onSaveDecals(decals.map { if (it.id == d.id) it.copy(x = newX) else it })
                    }
                  )
                  PrecisionSliderRow(
                    label = "Y Position",
                    value = d.y,
                    range = 80f..920f,
                    valueFormatter = { "${it.toInt()}" },
                    onValueChange = { newY ->
                      onSaveDecals(decals.map { if (it.id == d.id) it.copy(y = newY) else it })
                    }
                  )
                  PrecisionSliderRow(
                    label = "Scale",
                    value = d.scale,
                    range = 0.6f..2.0f,
                    valueFormatter = { "${String.format(Locale.US, "%.2f", it)}×" },
                    onValueChange = { newScale ->
                      onSaveDecals(decals.map { if (it.id == d.id) it.copy(scale = newScale) else it })
                    }
                  )
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Text("Neon Glow", style = MaterialTheme.typography.bodySmall)
                    Switch(
                      checked = d.glowEnabled,
                      onCheckedChange = { glow ->
                        onSaveDecals(decals.map { if (it.id == d.id) it.copy(glowEnabled = glow) else it })
                      }
                    )
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = {
      Button(onClick = onDismiss) { Text("Done") }
    }
  )
}
