package com.tushick.boxvision.feature.visuals

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.core.ui.components.PrecisionSliderRow
import com.tushick.boxvision.core.ui.components.RackCard
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import com.tushick.boxvision.core.ui.theme.parseColorSafe
import com.tushick.boxvision.data.media.ArtworkColorExtractor

@Composable
fun ThemesTabContent(
  config: VisualLabConfig,
  favoriteThemeIds: Set<String>,
  recentThemeIds: List<String>,
  onRequestThemeSelect: (VisualizerThemeSpec) -> Unit,
  onToggleFavorite: (String) -> Unit
) {
  var search by remember { mutableStateOf("") }
  var category by remember { mutableStateOf(ThemeCategory.ALL) }

  val filtered = remember(search, category) {
    VisualizerCatalog.themes.filter { t ->
      (category == ThemeCategory.ALL || t.category == category) &&
        (search.isBlank() || t.name.contains(search, ignoreCase = true) || t.id.contains(search))
    }
  }

  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
    modifier = Modifier.fillMaxSize()
  ) {
    item {
      OutlinedTextField(
        value = search,
        onValueChange = { search = it },
        placeholder = { Text("Search 18 GLSL themes…") },
        singleLine = true,
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        modifier = Modifier.fillMaxWidth().testTag("visuals_theme_search")
      )
    }

    item {
      LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(ThemeCategory.entries) { cat ->
          FilterChip(
            selected = cat == category,
            onClick = { category = cat },
            label = { Text(cat.label) }
          )
        }
      }
    }

    if (search.isBlank() && category == ThemeCategory.ALL && recentThemeIds.isNotEmpty()) {
      item {
        Text("Recent", style = MaterialTheme.typography.labelMedium, color = BoxVisionColors.TextSecondary)
        Spacer(Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(recentThemeIds) { id ->
            val spec = VisualizerCatalog.findById(id)
            FilterChip(
              selected = config.themeId == spec.id,
              onClick = { onRequestThemeSelect(spec) },
              label = { Text("${spec.id} ${spec.name}", maxLines = 1) }
            )
          }
        }
      }
    }

    items(filtered, key = { it.id }) { spec ->
      val selected = config.themeId == spec.id
      val isFav = spec.id in favoriteThemeIds
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else BoxVisionColors.SlateSurface,
        border = BorderStroke(
          1.dp,
          if (selected) MaterialTheme.colorScheme.primary else BoxVisionColors.HairlineBorder
        ),
        modifier = Modifier
          .fillMaxWidth()
          .clickable { onRequestThemeSelect(spec) }
          .testTag("theme_card_${spec.id}")
      ) {
        Row(
          modifier = Modifier.padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          Box(
            modifier = Modifier
              .size(36.dp)
              .clip(RoundedCornerShape(8.dp))
              .background(parseColorSafe(spec.defaultAccentHex)),
            contentAlignment = Alignment.Center
          ) {
            Text(spec.id, style = MonoNumericStyle, color = BoxVisionColors.ObsidianBg, fontWeight = FontWeight.Bold)
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(spec.name, style = MaterialTheme.typography.titleSmall)
            Text(spec.description, style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
          IconButton(onClick = { onToggleFavorite(spec.id) }) {
            Icon(
              imageVector = if (isFav) Icons.Filled.Star else Icons.Filled.StarBorder,
              contentDescription = "Favorite ${spec.name}",
              tint = if (isFav) BoxVisionColors.AmberAccent else BoxVisionColors.TextMuted
            )
          }
        }
      }
    }
  }
}

@Composable
fun LayersTabContent(
  config: VisualLabConfig,
  onUpdateLayer: (LayerConfig) -> Unit
) {
  var colorPickerLayer by remember { mutableStateOf<LayerConfig?>(null) }

  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(10.dp),
    contentPadding = PaddingValues(bottom = 24.dp),
    modifier = Modifier.fillMaxSize()
  ) {
    item {
      Text(
        "Render Stack Order (1 Back → 12 Front)",
        style = MaterialTheme.typography.labelMedium,
        color = BoxVisionColors.TextSecondary
      )
    }
    items(config.layers.sortedBy { it.layerId.renderOrder }, key = { it.layerId.name }) { layer ->
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              "${layer.layerId.renderOrder}. ${layer.layerId.displayName}",
              style = MaterialTheme.typography.titleSmall
            )
            if (layer.locked) {
              Text(
                "Locked — unlock to edit",
                style = MaterialTheme.typography.labelSmall,
                color = BoxVisionColors.WarningAmber
              )
            }
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = { onUpdateLayer(layer.copy(locked = !layer.locked)) },
              modifier = Modifier.size(48.dp).testTag("layer_lock_${layer.layerId.name}")
            ) {
              Icon(
                if (layer.locked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                contentDescription = if (layer.locked) "Unlock ${layer.layerId.displayName}" else "Lock ${layer.layerId.displayName}",
                tint = if (layer.locked) BoxVisionColors.WarningAmber else BoxVisionColors.TextMuted
              )
            }
            Switch(
              checked = layer.visible,
              enabled = !layer.locked,
              onCheckedChange = { if (!layer.locked) onUpdateLayer(layer.copy(visible = it)) },
              modifier = Modifier.testTag("layer_visible_${layer.layerId.name}")
            )
          }
        }
        if (layer.visible) {
          PrecisionSliderRow(
            label = "Opacity",
            value = layer.opacity,
            range = 0f..1f,
            enabled = !layer.locked,
            valueFormatter = { "${(it * 100).toInt()}%" },
            onValueChange = { if (!layer.locked) onUpdateLayer(layer.copy(opacity = it)) },
            testTag = "layer_opacity_${layer.layerId.name}"
          )
          val effectiveHex = layer.customColorHex ?: config.colorLab.globalAccentHex
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = !layer.locked) { colorPickerLayer = layer }
                .padding(vertical = 4.dp)
            ) {
              Box(
                modifier = Modifier
                  .size(26.dp)
                  .clip(CircleShape)
                  .background(parseColorSafe(effectiveHex))
                  .border(1.dp, BoxVisionColors.HairlineBorder, CircleShape)
              )
              Column {
                Text("Layer Color", style = MaterialTheme.typography.labelMedium)
                Text(
                  text = layer.customColorHex ?: "Palette Default ($effectiveHex)",
                  style = MonoNumericStyle,
                  color = BoxVisionColors.TextSecondary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              TextButton(
                enabled = !layer.locked,
                onClick = { colorPickerLayer = layer },
                modifier = Modifier
                  .defaultMinSize(minHeight = 48.dp)
                  .testTag("layer_color_pick_${layer.layerId.name}")
              ) { Text("Color") }
              if (layer.customColorHex != null) {
                TextButton(
                  enabled = !layer.locked,
                  onClick = { if (!layer.locked) onUpdateLayer(layer.copy(customColorHex = null)) },
                  modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("layer_color_reset_${layer.layerId.name}")
                ) { Text("Reset") }
              }
            }
          }
        }
      }
    }
  }

  colorPickerLayer?.let { target ->
    LayerColorPickerDialog(
      layer = target,
      paletteCandidates = buildList {
        add(config.colorLab.globalAccentHex)
        addAll(config.colorLab.userPaletteSlots)
        addAll(config.colorLab.artworkSwatches)
      }.distinct(),
      onSelectHex = { hex ->
        onUpdateLayer(target.copy(customColorHex = hex))
        colorPickerLayer = null
      },
      onResetToDefault = {
        onUpdateLayer(target.copy(customColorHex = null))
        colorPickerLayer = null
      },
      onDismiss = { colorPickerLayer = null }
    )
  }
}

@Composable
private fun LayerColorPickerDialog(
  layer: LayerConfig,
  paletteCandidates: List<String>,
  onSelectHex: (String) -> Unit,
  onResetToDefault: () -> Unit,
  onDismiss: () -> Unit
) {
  var hexInput by remember(layer.layerId, layer.customColorHex) {
    mutableStateOf(layer.customColorHex ?: paletteCandidates.firstOrNull() ?: "#00E5FF")
  }
  val isValidHex = remember(hexInput) { Regex("^#[0-9A-F]{6}$").matches(hexInput) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("${layer.layerId.displayName} Color") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Pick a palette swatch or enter #RRGGBB:", style = MaterialTheme.typography.bodySmall, color = BoxVisionColors.TextSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          items(paletteCandidates) { hex ->
            Box(
              modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable { hexInput = hex.uppercase() },
              contentAlignment = Alignment.Center
            ) {
              Box(
                modifier = Modifier
                  .size(38.dp)
                  .clip(CircleShape)
                  .background(parseColorSafe(hex))
                  .border(
                    width = if (hex.equals(hexInput, true)) 2.dp else 1.dp,
                    color = if (hex.equals(hexInput, true)) Color.White else BoxVisionColors.HairlineBorder,
                    shape = CircleShape
                  )
              )
            }
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Box(
            modifier = Modifier
              .size(40.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(if (isValidHex) parseColorSafe(hexInput) else BoxVisionColors.GraphiteElevated)
              .border(1.dp, BoxVisionColors.HairlineBorder, RoundedCornerShape(10.dp))
          )
          OutlinedTextField(
            value = hexInput,
            onValueChange = { hexInput = it.uppercase().take(7) },
            label = { Text("Custom #RRGGBB") },
            singleLine = true,
            isError = !isValidHex,
            supportingText = if (!isValidHex) {
              { Text("Use format #RRGGBB (e.g. #00E5FF)") }
            } else null,
            modifier = Modifier.weight(1f)
          )
        }
      }
    },
    dismissButton = {
      Row {
        if (layer.customColorHex != null) {
          TextButton(
            onClick = onResetToDefault,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
          ) { Text("Use Palette") }
        }
        TextButton(
          onClick = onDismiss,
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) { Text("Cancel") }
      }
    },
    confirmButton = {
      Button(
        enabled = isValidHex,
        onClick = { onSelectHex(hexInput) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
      ) { Text("Apply") }
    }
  )
}

private enum class ColorEditTarget(val label: String) {
  ACCENT("Accent"),
  PEAK("Peak")
}

@Composable
fun ColorLabTabContent(
  config: VisualLabConfig,
  hardwareBitmap: Bitmap?,
  onUpdateColorLab: (ColorLabConfig) -> Unit,
  onResetColor: () -> Unit
) {
  val lab = config.colorLab
  var accentInput by remember(lab.globalAccentHex) { mutableStateOf(lab.globalAccentHex) }
  var peakInput by remember(lab.peakColorHex) { mutableStateOf(lab.peakColorHex) }
  var editTarget by remember { mutableStateOf(ColorEditTarget.ACCENT) }
  var selectedSlotIdx by remember { mutableIntStateOf(0) }
  var showEyedropper by remember { mutableStateOf(false) }

  val activeHex = if (editTarget == ColorEditTarget.ACCENT) lab.globalAccentHex else lab.peakColorHex
  val harmonies = remember(activeHex) { ArtworkColorExtractor.computeHarmonies(activeHex) }

  fun applyHexToTarget(hex: String) {
    if (editTarget == ColorEditTarget.ACCENT) {
      onUpdateColorLab(lab.copy(globalAccentHex = hex, glowColorHex = hex))
    } else {
      onUpdateColorLab(lab.copy(peakColorHex = hex))
    }
  }

  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(12.dp),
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
          Text("Color Target", style = MaterialTheme.typography.titleSmall)
          TextButton(
            onClick = onResetColor,
            modifier = Modifier.testTag("color_reset_button")
          ) { Text("Reset Colors") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          ColorEditTarget.entries.forEach { target ->
            FilterChip(
              selected = editTarget == target,
              onClick = { editTarget = target },
              label = { Text("Edit ${target.label}") },
              modifier = Modifier.testTag("color_target_${target.name.lowercase()}")
            )
          }
        }
        Spacer(Modifier.height(10.dp))

        Text("Global Accent Color", style = MaterialTheme.typography.labelMedium, color = BoxVisionColors.TextSecondary)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Box(
            modifier = Modifier
              .size(48.dp)
              .clip(RoundedCornerShape(10.dp))
              .clickable { editTarget = ColorEditTarget.ACCENT },
            contentAlignment = Alignment.Center
          ) {
            Box(
              modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(parseColorSafe(lab.globalAccentHex))
                .border(
                  width = if (editTarget == ColorEditTarget.ACCENT) 2.dp else 1.dp,
                  color = if (editTarget == ColorEditTarget.ACCENT) Color.White else Color.White.copy(alpha = 0.25f),
                  shape = RoundedCornerShape(10.dp)
                )
            )
          }
          val isAccentValid = remember(accentInput) { Regex("^#[0-9A-F]{6}$").matches(accentInput) }
          OutlinedTextField(
            value = accentInput,
            onValueChange = { raw ->
              val clean = raw.uppercase().take(7)
              accentInput = clean
              if (Regex("^#[0-9A-F]{6}$").matches(clean)) {
                onUpdateColorLab(lab.copy(globalAccentHex = clean, glowColorHex = clean))
              }
            },
            label = { Text("Accent #RRGGBB") },
            singleLine = true,
            isError = !isAccentValid,
            supportingText = if (!isAccentValid) {
              { Text("Enter valid 6-digit hex (e.g. #00E5FF)") }
            } else null,
            modifier = Modifier.weight(1f).testTag("color_accent_hex_input")
          )
          if (hardwareBitmap != null) {
            FilledTonalIconButton(
              onClick = {
                editTarget = ColorEditTarget.ACCENT
                showEyedropper = true
              },
              modifier = Modifier.size(48.dp).testTag("color_eyedropper_button")
            ) {
              Icon(Icons.Filled.Colorize, contentDescription = "Sample accent color from hardware photo")
            }
          }
        }

        Spacer(Modifier.height(10.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Peak Hold / Clip Color", style = MaterialTheme.typography.labelMedium, color = BoxVisionColors.TextSecondary)
          TextButton(
            onClick = { onUpdateColorLab(lab.copy(peakColorHex = ColorLabConfig().peakColorHex)) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("color_peak_reset")
          ) { Text("Default") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Box(
            modifier = Modifier
              .size(48.dp)
              .clip(RoundedCornerShape(10.dp))
              .clickable { editTarget = ColorEditTarget.PEAK },
            contentAlignment = Alignment.Center
          ) {
            Box(
              modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(parseColorSafe(lab.peakColorHex))
                .border(
                  width = if (editTarget == ColorEditTarget.PEAK) 2.dp else 1.dp,
                  color = if (editTarget == ColorEditTarget.PEAK) Color.White else Color.White.copy(alpha = 0.25f),
                  shape = RoundedCornerShape(10.dp)
                )
            )
          }
          val isPeakValid = remember(peakInput) { Regex("^#[0-9A-F]{6}$").matches(peakInput) }
          OutlinedTextField(
            value = peakInput,
            onValueChange = { raw ->
              val clean = raw.uppercase().take(7)
              peakInput = clean
              if (Regex("^#[0-9A-F]{6}$").matches(clean)) {
                onUpdateColorLab(lab.copy(peakColorHex = clean))
              }
            },
            label = { Text("Peak #RRGGBB") },
            singleLine = true,
            isError = !isPeakValid,
            supportingText = if (!isPeakValid) {
              { Text("Enter valid 6-digit hex (e.g. #FF3B5C)") }
            } else null,
            modifier = Modifier.weight(1f).testTag("color_peak_hex_input")
          )
          if (hardwareBitmap != null) {
            FilledTonalIconButton(
              onClick = {
                editTarget = ColorEditTarget.PEAK
                showEyedropper = true
              },
              modifier = Modifier.size(48.dp).testTag("color_peak_eyedropper_button")
            ) {
              Icon(Icons.Filled.Colorize, contentDescription = "Sample peak color from hardware photo")
            }
          }
        }

        Spacer(Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Lock Accent Across Theme Changes", style = MaterialTheme.typography.bodySmall)
          Switch(
            checked = lab.accentLocked,
            onCheckedChange = { onUpdateColorLab(lab.copy(accentLocked = it)) }
          )
        }
      }
    }

    if (lab.artworkSwatches.isNotEmpty()) {
      item {
        RackCard(modifier = Modifier.fillMaxWidth()) {
          Text("Extracted Hardware Swatches (→ ${editTarget.label})", style = MaterialTheme.typography.titleSmall)
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            lab.artworkSwatches.forEach { hex ->
              Box(
                modifier = Modifier
                  .size(48.dp)
                  .clip(CircleShape)
                  .clickable { applyHexToTarget(hex) },
                contentAlignment = Alignment.Center
              ) {
                Box(
                  modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(parseColorSafe(hex))
                    .border(
                      width = if (hex.equals(activeHex, true)) 2.dp else 1.dp,
                      color = if (hex.equals(activeHex, true)) Color.White else BoxVisionColors.HairlineBorder,
                      shape = CircleShape
                    )
                )
              }
            }
          }
        }
      }
    }

    item {
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Text("Color Harmonies (from ${editTarget.label})", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(harmonies) { (label, hex) ->
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = BoxVisionColors.GraphiteElevated,
              border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
              modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .clickable { applyHexToTarget(hex) }
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                Box(modifier = Modifier.size(16.dp).clip(CircleShape).background(parseColorSafe(hex)))
                Text(label, style = MaterialTheme.typography.labelSmall)
              }
            }
          }
        }
      }
    }

    item {
      RackCard(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("User Palette Slots", style = MaterialTheme.typography.titleSmall)
          TextButton(
            onClick = { onUpdateColorLab(lab.copy(userPaletteSlots = ColorLabConfig().userPaletteSlots)) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("color_slots_reset")
          ) { Text("Reset Slots") }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
          lab.userPaletteSlots.forEachIndexed { idx, slotHex ->
            val isSlotSelected = idx == selectedSlotIdx
            Box(
              modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable {
                  selectedSlotIdx = idx
                  applyHexToTarget(slotHex)
                }
                .testTag("color_palette_slot_$idx"),
              contentAlignment = Alignment.Center
            ) {
              Box(
                modifier = Modifier
                  .size(40.dp)
                  .clip(CircleShape)
                  .background(parseColorSafe(slotHex))
                  .border(
                    width = if (isSlotSelected) 2.5.dp else 1.dp,
                    color = if (isSlotSelected) Color.White else BoxVisionColors.HairlineBorder,
                    shape = CircleShape
                  )
              )
            }
          }
        }
        Spacer(Modifier.height(10.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "Slot ${selectedSlotIdx + 1}: ${lab.userPaletteSlots.getOrElse(selectedSlotIdx) { "" }}",
            style = MonoNumericStyle,
            color = BoxVisionColors.TextSecondary
          )
          OutlinedButton(
            onClick = {
              val nextSlots = lab.userPaletteSlots.toMutableList()
              if (selectedSlotIdx in nextSlots.indices) {
                nextSlots[selectedSlotIdx] = activeHex
                onUpdateColorLab(lab.copy(userPaletteSlots = nextSlots))
              }
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("color_save_to_slot")
          ) {
            Text("Save ${editTarget.label} to Slot ${selectedSlotIdx + 1}")
          }
        }
      }
    }
  }

  if (showEyedropper && hardwareBitmap != null) {
    PhotoEyedropperDialog(
      bitmap = hardwareBitmap,
      onPickHex = { hex ->
        applyHexToTarget(hex)
        showEyedropper = false
      },
      onDismiss = { showEyedropper = false }
    )
  }
}

@Composable
private fun PhotoEyedropperDialog(
  bitmap: Bitmap,
  onPickHex: (String) -> Unit,
  onDismiss: () -> Unit
) {
  var sampledHex by remember { mutableStateOf(ArtworkColorExtractor.samplePixelHex(bitmap, 500f, 500f)) }
  var boxSize by remember { mutableStateOf(IntSize(1, 1)) }
  val imgBmp = remember(bitmap) { bitmap.asImageBitmap() }

  fun sampleAt(x: Float, y: Float) {
    val nx = (x / boxSize.width.coerceAtLeast(1)) * 1000f
    val ny = (y / boxSize.height.coerceAtLeast(1)) * 1000f
    sampledHex = ArtworkColorExtractor.samplePixelHex(bitmap, nx, ny)
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Sample Photo Color") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Box(
            modifier = Modifier
              .size(32.dp)
              .clip(CircleShape)
              .background(parseColorSafe(sampledHex))
          )
          Text(sampledHex, style = MonoNumericStyle)
        }
        Image(
          bitmap = imgBmp,
          contentDescription = "Tap or drag to sample hardware pixel color",
          contentScale = ContentScale.Fit,
          modifier = Modifier
            .fillMaxWidth()
            .height(260.dp)
            .clip(RoundedCornerShape(12.dp))
            .onSizeChanged { boxSize = it }
            .pointerInput(bitmap) {
              detectTapGestures { offset -> sampleAt(offset.x, offset.y) }
            }
            .pointerInput(bitmap) {
              detectDragGestures { change, _ ->
                sampleAt(change.position.x, change.position.y)
              }
            }
        )
      }
    },
    confirmButton = {
      Button(onClick = { onPickHex(sampledHex) }) { Text("Use Color") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    }
  )
}
