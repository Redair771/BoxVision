package com.tushick.boxvision.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.PinDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import java.util.Locale

enum class StudioDestination(
  val route: String,
  val label: String,
  val icon: ImageVector,
  val testTag: String
) {
  MAP("map", "Map", Icons.Filled.PinDrop, "dock_map"),
  VISUALS("visuals", "Visuals", Icons.Filled.Tune, "dock_visuals"),
  AUDIO("audio", "Audio", Icons.Filled.GraphicEq, "dock_audio"),
  EXPORT("export", "Export", Icons.Filled.MovieCreation, "dock_export")
}

@Composable
fun RackCard(
  modifier: Modifier = Modifier,
  borderColor: Color = BoxVisionColors.HairlineBorder,
  containerColor: Color = BoxVisionColors.SlateSurface,
  content: @Composable ColumnScope.() -> Unit
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(14.dp),
    color = containerColor,
    border = BorderStroke(1.dp, borderColor),
    tonalElevation = 2.dp
  ) {
    Column(modifier = Modifier.padding(14.dp), content = content)
  }
}

@Composable
fun StudioEditorDock(
  activeDestination: StudioDestination?,
  onSelect: (StudioDestination) -> Unit,
  modifier: Modifier = Modifier
) {
  Surface(
    modifier = modifier.fillMaxWidth(),
    color = BoxVisionColors.SlateSurface.copy(alpha = 0.96f),
    border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
    tonalElevation = 6.dp
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 8.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.SpaceEvenly,
      verticalAlignment = Alignment.CenterVertically
    ) {
      StudioDestination.entries.forEach { dest ->
        val selected = dest == activeDestination
        val tint = if (selected) MaterialTheme.colorScheme.primary else BoxVisionColors.TextSecondary
        val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent
        Column(
          modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable { onSelect(dest) }
            .testTag(dest.testTag)
            .padding(vertical = 6.dp, horizontal = 4.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center
        ) {
          Icon(
            imageVector = dest.icon,
            contentDescription = dest.label,
            tint = tint,
            modifier = Modifier.size(20.dp)
          )
          Spacer(modifier = Modifier.height(3.dp))
          Text(
            text = dest.label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
      }
    }
  }
}

@Composable
fun PrecisionSliderRow(
  label: String,
  value: Float,
  range: ClosedFloatingPointRange<Float>,
  valueFormatter: (Float) -> String,
  onValueChange: (Float) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  helpText: String? = null,
  testTag: String? = null
) {
  var showHelp by remember { mutableStateOf(false) }
  var showNumericDialog by remember { mutableStateOf(false) }

  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.weight(1f)
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.bodyMedium,
          color = if (enabled) BoxVisionColors.TextPrimary else BoxVisionColors.TextMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        if (!helpText.isNullOrBlank()) {
          IconButton(
            onClick = { showHelp = !showHelp },
            modifier = Modifier.size(48.dp)
          ) {
            Icon(
              imageVector = Icons.Filled.HelpOutline,
              contentDescription = "Explain $label",
              tint = BoxVisionColors.TextMuted,
              modifier = Modifier.size(18.dp)
            )
          }
        }
      }
      Box(
        modifier = Modifier
          .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
          .clip(RoundedCornerShape(8.dp))
          .clickable(enabled = enabled) { showNumericDialog = true },
        contentAlignment = Alignment.CenterEnd
      ) {
        Surface(
          shape = RoundedCornerShape(6.dp),
          color = BoxVisionColors.GraphiteElevated,
          border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder)
        ) {
          Text(
            text = valueFormatter(value),
            style = MonoNumericStyle,
            color = if (enabled) MaterialTheme.colorScheme.primary else BoxVisionColors.TextMuted,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
          )
        }
      }
    }

    if (showHelp && !helpText.isNullOrBlank()) {
      Text(
        text = helpText,
        style = MaterialTheme.typography.bodySmall,
        color = BoxVisionColors.TextSecondary,
        modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
      )
    }

    Slider(
      value = value.coerceIn(range.start, range.endInclusive),
      onValueChange = onValueChange,
      enabled = enabled,
      valueRange = range,
      modifier = Modifier
        .fillMaxWidth()
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    )
  }

  if (showNumericDialog) {
    var text by remember(value) {
      mutableStateOf(String.format(Locale.US, "%.2f", value))
    }
    val parsedValue = text.trim().toFloatOrNull()
    val isValid = parsedValue != null
    AlertDialog(
      onDismissRequest = { showNumericDialog = false },
      title = { Text("Set $label") },
      text = {
        OutlinedTextField(
          value = text,
          onValueChange = { text = it },
          singleLine = true,
          isError = !isValid,
          label = { Text("Range ${range.start} – ${range.endInclusive}") },
          supportingText = if (!isValid) {
            { Text("Enter a valid number") }
          } else null
        )
      },
      confirmButton = {
        TextButton(
          enabled = isValid,
          onClick = {
            parsedValue?.let { parsed ->
              onValueChange(parsed.coerceIn(range.start, range.endInclusive))
            }
            showNumericDialog = false
          },
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) { Text("Apply") }
      },
      dismissButton = {
        TextButton(
          onClick = { showNumericDialog = false },
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) { Text("Cancel") }
      }
    )
  }
}

fun formatDurationMs(ms: Long): String {
  val totalSec = (ms / 1000L).coerceAtLeast(0L)
  val mins = totalSec / 60L
  val secs = totalSec % 60L
  return String.format(Locale.US, "%02d:%02d", mins, secs)
}
