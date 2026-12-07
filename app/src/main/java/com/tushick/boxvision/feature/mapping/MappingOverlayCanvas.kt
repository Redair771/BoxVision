package com.tushick.boxvision.feature.mapping

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tushick.boxvision.core.model.*
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class MappingToolMode(val label: String) {
  SELECT("Select"),
  MOVE("Move"),
  ADD("Add"),
  PRECISION("Precision")
}

private enum class DragTargetKind {
  NONE,
  QUAD_CORNER,
  QUAD_BODY,
  CIRCLE_CENTER,
  CIRCLE_RADIUS,
  ANCHOR_CENTER,
  PAN_CANVAS
}

object MappingTransformMath {
  fun normalizeDegrees(deg: Int): Int {
    val m = deg % 360
    return if (m < 0) m + 360 else m
  }

  fun rotateNorm(pt: NormalizedPoint, rotationDeg: Int): NormalizedPoint =
    when (normalizeDegrees(rotationDeg)) {
      90 -> NormalizedPoint(NORMALIZED_SPACE_MAX - pt.y, pt.x)
      180 -> NormalizedPoint(NORMALIZED_SPACE_MAX - pt.x, NORMALIZED_SPACE_MAX - pt.y)
      270 -> NormalizedPoint(pt.y, NORMALIZED_SPACE_MAX - pt.x)
      else -> pt
    }

  fun unrotateNorm(rotPt: NormalizedPoint, rotationDeg: Int): NormalizedPoint =
    when (normalizeDegrees(rotationDeg)) {
      90 -> NormalizedPoint(rotPt.y, NORMALIZED_SPACE_MAX - rotPt.x)
      180 -> NormalizedPoint(NORMALIZED_SPACE_MAX - rotPt.x, NORMALIZED_SPACE_MAX - rotPt.y)
      270 -> NormalizedPoint(NORMALIZED_SPACE_MAX - rotPt.y, rotPt.x)
      else -> rotPt
    }

  fun unrotateDelta(dxRot: Float, dyRot: Float, rotationDeg: Int): Pair<Float, Float> =
    when (normalizeDegrees(rotationDeg)) {
      90 -> dyRot to -dxRot
      180 -> -dxRot to -dyRot
      270 -> -dyRot to dxRot
      else -> dxRot to dyRot
    }
}

@Composable
fun MappingInteractiveStage(
  bitmap: Bitmap?,
  calibration: CalibrationData,
  previewOverlayPins: List<CalibrationPin>?,
  selectedPinId: String?,
  isolatedPinId: String?,
  mode: MappingToolMode,
  showGridGuides: Boolean,
  loupeEnabled: Boolean,
  zoom: Float,
  panOffset: Offset,
  viewRotationDeg: Int = 0,
  audioMetadata: AudioMetadata = AudioMetadata(),
  projectName: String = "",
  onTransformChange: (newZoom: Float, newPan: Offset) -> Unit,
  onSelectPin: (String?) -> Unit,
  onPinGeometryLiveEdit: (pinId: String, newGeom: PinGeometry) -> Unit,
  onPinEditCommitted: () -> Unit,
  onCanvasTapPlacePin: (NormalizedPoint) -> Unit,
  modifier: Modifier = Modifier
) {
  val density = LocalDensity.current
  val handleHitPx = with(density) { 48.dp.toPx() * 0.5f }
  val anchorHitPx = with(density) { 26.dp.toPx() }
  val circleMinHitPx = with(density) { 24.dp.toPx() }
  var stageSize by remember { mutableStateOf(Size(1f, 1f)) }
  var activeDragFocusNorm by remember { mutableStateOf<NormalizedPoint?>(null) }

  val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
  val activePins = previewOverlayPins ?: calibration.pins
  val normRotDeg = MappingTransformMath.normalizeDegrees(viewRotationDeg)

  // Compute fitted image rectangle inside stage at zoom=1 accounting for temporary 90°/270° view rotation
  val fitRect = remember(stageSize, bitmap, normRotDeg) {
    if (bitmap == null || stageSize.width <= 1f || stageSize.height <= 1f) {
      Rect(0f, 0f, stageSize.width, stageSize.height)
    } else {
      val swapped = normRotDeg == 90 || normRotDeg == 270
      val effW = if (swapped) bitmap.height.toFloat() else bitmap.width.toFloat()
      val effH = if (swapped) bitmap.width.toFloat() else bitmap.height.toFloat()
      val imgAspect = effW / effH.coerceAtLeast(1f)
      val boxAspect = stageSize.width / stageSize.height
      if (imgAspect > boxAspect) {
        val w = stageSize.width
        val h = w / imgAspect
        Rect(0f, (stageSize.height - h) * 0.5f, w, (stageSize.height + h) * 0.5f)
      } else {
        val h = stageSize.height
        val w = h * imgAspect
        Rect((stageSize.width - w) * 0.5f, 0f, (stageSize.width + w) * 0.5f, h)
      }
    }
  }

  val unrotatedFitWidth = if (normRotDeg == 90 || normRotDeg == 270) fitRect.height else fitRect.width

  fun normToScreen(pt: NormalizedPoint, z: Float = zoom, pan: Offset = panOffset, rot: Int = normRotDeg): Offset {
    val rPt = MappingTransformMath.rotateNorm(pt, rot)
    val baseX = fitRect.left + (rPt.x / 1000f) * fitRect.width
    val baseY = fitRect.top + (rPt.y / 1000f) * fitRect.height
    val cx = stageSize.width * 0.5f
    val cy = stageSize.height * 0.5f
    return Offset(
      x = (baseX - cx) * z + cx + pan.x,
      y = (baseY - cy) * z + cy + pan.y
    )
  }

  fun screenToNorm(pos: Offset, z: Float = zoom, pan: Offset = panOffset, rot: Int = normRotDeg): NormalizedPoint {
    val cx = stageSize.width * 0.5f
    val cy = stageSize.height * 0.5f
    val baseX = ((pos.x - pan.x - cx) / z) + cx
    val baseY = ((pos.y - pan.y - cy) / z) + cy
    val rx = ((baseX - fitRect.left) / fitRect.width.coerceAtLeast(1f)) * 1000f
    val ry = ((baseY - fitRect.top) / fitRect.height.coerceAtLeast(1f)) * 1000f
    return MappingTransformMath.unrotateNorm(NormalizedPoint(rx, ry), rot).clamped()
  }

  val currentZoom by rememberUpdatedState(zoom)
  val currentPan by rememberUpdatedState(panOffset)
  val currentRotation by rememberUpdatedState(normRotDeg)
  val currentFitWidth by rememberUpdatedState(fitRect.width)
  val currentFitHeight by rememberUpdatedState(fitRect.height)
  val currentUnrotFitWidth by rememberUpdatedState(unrotatedFitWidth)
  val currentMode by rememberUpdatedState(mode)
  val currentPins by rememberUpdatedState(activePins)
  val currentSelectedId by rememberUpdatedState(selectedPinId)
  val currentIsolatedId by rememberUpdatedState(isolatedPinId)
  val currentOnTransformChange by rememberUpdatedState(onTransformChange)
  val currentOnSelectPin by rememberUpdatedState(onSelectPin)
  val currentOnPinGeometryLiveEdit by rememberUpdatedState(onPinGeometryLiveEdit)
  val currentOnPinEditCommitted by rememberUpdatedState(onPinEditCommitted)
  val currentOnCanvasTapPlacePin by rememberUpdatedState(onCanvasTapPlacePin)

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(Color(0xFF06080C))
      .onSizeChanged { stageSize = Size(it.width.toFloat(), it.height.toFloat()) }
      .pointerInput(fitRect, stageSize, normRotDeg) {
        awaitEachGesture {
          val firstDown = awaitFirstDown(requireUnconsumed = false)
          val startPos = firstDown.position
          var targetKind = DragTargetKind.NONE
          var targetPinId: String? = null
          var targetCornerIdx = -1
          var initialPin: CalibrationPin? = null
          var prevSinglePos = startPos
          var movedDist = 0f

          val pinsSnapshot = currentPins.filter {
            it.visible && (currentIsolatedId == null || it.id == currentIsolatedId)
          }

          if (currentMode == MappingToolMode.MOVE) {
            // Check selected pin handles first
            val selPin = pinsSnapshot.firstOrNull { it.id == currentSelectedId && !it.locked }
            if (selPin != null) {
              when (val g = selPin.geometry) {
                is PinGeometry.Quad -> {
                  g.corners().forEachIndexed { idx, corner ->
                    val s = normToScreen(corner, currentZoom, currentPan, currentRotation)
                    if (hypot(startPos.x - s.x, startPos.y - s.y) <= handleHitPx) {
                      targetKind = DragTargetKind.QUAD_CORNER
                      targetPinId = selPin.id
                      targetCornerIdx = idx
                      initialPin = selPin
                    }
                  }
                  if (targetKind == DragTargetKind.NONE && isPointInsideQuadScreen(startPos, g) { p ->
                      normToScreen(p, currentZoom, currentPan, currentRotation)
                    }
                  ) {
                    targetKind = DragTargetKind.QUAD_BODY
                    targetPinId = selPin.id
                    initialPin = selPin
                  }
                }
                is PinGeometry.Circle -> {
                  val c = normToScreen(NormalizedPoint(g.centerX, g.centerY), currentZoom, currentPan, currentRotation)
                  val rScreen = (g.radius / 1000f) * currentUnrotFitWidth * currentZoom
                  val edgeHandle = Offset(c.x + rScreen, c.y)
                  when {
                    hypot(startPos.x - edgeHandle.x, startPos.y - edgeHandle.y) <= handleHitPx -> {
                      targetKind = DragTargetKind.CIRCLE_RADIUS
                      targetPinId = selPin.id
                      initialPin = selPin
                    }
                    hypot(startPos.x - c.x, startPos.y - c.y) <= max(handleHitPx, rScreen) -> {
                      targetKind = DragTargetKind.CIRCLE_CENTER
                      targetPinId = selPin.id
                      initialPin = selPin
                    }
                  }
                }
                is PinGeometry.Anchor -> {
                  val c = normToScreen(NormalizedPoint(g.centerX, g.centerY), currentZoom, currentPan, currentRotation)
                  if (hypot(startPos.x - c.x, startPos.y - c.y) <= handleHitPx) {
                    targetKind = DragTargetKind.ANCHOR_CENTER
                    targetPinId = selPin.id
                    initialPin = selPin
                  }
                }
              }
            }
          }

          if (targetKind == DragTargetKind.NONE && currentMode != MappingToolMode.PRECISION && currentZoom > 1.02f) {
            targetKind = DragTargetKind.PAN_CANVAS
          }

          var wasMultiTouch = false

          while (true) {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break

            if (pressed.size >= 2) {
              wasMultiTouch = true
              targetKind = DragTargetKind.NONE
              if (activeDragFocusNorm != null) {
                activeDragFocusNorm = null
                currentOnPinEditCommitted()
              }
              val zoomChange = event.calculateZoom()
              val panChange = event.calculatePan()
              val centroid = event.calculateCentroid(useCurrent = false)
              val nextZoom = (currentZoom * zoomChange).coerceIn(1f, 5f)
              val factor = if (currentZoom > 0f) nextZoom / currentZoom else 1f
              val cx = stageSize.width * 0.5f
              val cy = stageSize.height * 0.5f
              val nextPan = if (nextZoom <= 1.01f) {
                Offset.Zero
              } else {
                val maxPanX = stageSize.width * (nextZoom - 1f) * 0.55f
                val maxPanY = stageSize.height * (nextZoom - 1f) * 0.55f
                Offset(
                  x = ((currentPan.x + panChange.x) - (centroid.x - cx) * (factor - 1f)).coerceIn(-maxPanX, maxPanX),
                  y = ((currentPan.y + panChange.y) - (centroid.y - cy) * (factor - 1f)).coerceIn(-maxPanY, maxPanY)
                )
              }
              currentOnTransformChange(nextZoom, nextPan)
              event.changes.forEach { if (it.positionChanged()) it.consume() }
            } else if (!wasMultiTouch) {
              val ch = pressed.first()
              val delta = ch.position - prevSinglePos
              movedDist += hypot(delta.x, delta.y)
              prevSinglePos = ch.position

              val pinId = targetPinId
              val livePin = currentPins.firstOrNull { it.id == pinId } ?: initialPin

              when (targetKind) {
                DragTargetKind.QUAD_CORNER -> if (pinId != null && livePin != null && livePin.geometry is PinGeometry.Quad) {
                  val pt = screenToNorm(ch.position, currentZoom, currentPan, currentRotation)
                  activeDragFocusNorm = pt
                  currentOnPinGeometryLiveEdit(pinId, livePin.geometry.withCorner(targetCornerIdx, pt))
                  ch.consume()
                }
                DragTargetKind.QUAD_BODY -> if (pinId != null && livePin != null && livePin.geometry is PinGeometry.Quad) {
                  val dxRot = (delta.x / (currentFitWidth * currentZoom).coerceAtLeast(1f)) * 1000f
                  val dyRot = (delta.y / (currentFitHeight * currentZoom).coerceAtLeast(1f)) * 1000f
                  val (dxNorm, dyNorm) = MappingTransformMath.unrotateDelta(dxRot, dyRot, currentRotation)
                  val nextQuad = livePin.geometry.translated(dxNorm, dyNorm)
                  activeDragFocusNorm = nextQuad.center()
                  currentOnPinGeometryLiveEdit(pinId, nextQuad)
                  ch.consume()
                }
                DragTargetKind.CIRCLE_CENTER -> if (pinId != null && livePin != null && livePin.geometry is PinGeometry.Circle) {
                  val dxRot = (delta.x / (currentFitWidth * currentZoom).coerceAtLeast(1f)) * 1000f
                  val dyRot = (delta.y / (currentFitHeight * currentZoom).coerceAtLeast(1f)) * 1000f
                  val (dxNorm, dyNorm) = MappingTransformMath.unrotateDelta(dxRot, dyRot, currentRotation)
                  val nextCircle = livePin.geometry.copy(
                    centerX = livePin.geometry.centerX + dxNorm,
                    centerY = livePin.geometry.centerY + dyNorm
                  ).clamped()
                  activeDragFocusNorm = NormalizedPoint(nextCircle.centerX, nextCircle.centerY)
                  currentOnPinGeometryLiveEdit(pinId, nextCircle)
                  ch.consume()
                }
                DragTargetKind.CIRCLE_RADIUS -> if (pinId != null && livePin != null && livePin.geometry is PinGeometry.Circle) {
                  val centerScreen = normToScreen(
                    NormalizedPoint(livePin.geometry.centerX, livePin.geometry.centerY),
                    currentZoom,
                    currentPan,
                    currentRotation
                  )
                  val distScreen = hypot(ch.position.x - centerScreen.x, ch.position.y - centerScreen.y)
                  val newRadius = (distScreen / (currentUnrotFitWidth * currentZoom).coerceAtLeast(1f)) * 1000f
                  val nextCircle = livePin.geometry.copy(radius = newRadius).clamped()
                  activeDragFocusNorm = screenToNorm(ch.position, currentZoom, currentPan, currentRotation)
                  currentOnPinGeometryLiveEdit(pinId, nextCircle)
                  ch.consume()
                }
                DragTargetKind.ANCHOR_CENTER -> if (pinId != null && livePin != null && livePin.geometry is PinGeometry.Anchor) {
                  val pt = screenToNorm(ch.position, currentZoom, currentPan, currentRotation)
                  activeDragFocusNorm = pt
                  currentOnPinGeometryLiveEdit(pinId, livePin.geometry.copy(centerX = pt.x, centerY = pt.y).clamped())
                  ch.consume()
                }
                DragTargetKind.PAN_CANVAS -> {
                  val maxPanX = stageSize.width * (currentZoom - 1f) * 0.55f
                  val maxPanY = stageSize.height * (currentZoom - 1f) * 0.55f
                  val nextPan = Offset(
                    x = (currentPan.x + delta.x).coerceIn(-maxPanX, maxPanX),
                    y = (currentPan.y + delta.y).coerceIn(-maxPanY, maxPanY)
                  )
                  currentOnTransformChange(currentZoom, nextPan)
                  ch.consume()
                }
                DragTargetKind.NONE -> Unit
              }
            }
          }

          if (activeDragFocusNorm != null) {
            activeDragFocusNorm = null
            currentOnPinEditCommitted()
          }

          // Tap recognition when finger didn't drag
          if (!wasMultiTouch && movedDist < 18f) {
            if (currentMode == MappingToolMode.ADD) {
              currentOnCanvasTapPlacePin(screenToNorm(startPos, currentZoom, currentPan, currentRotation))
            } else {
              val hit = findPinAtScreenPoint(
                pt = startPos,
                pins = pinsSnapshot,
                unrotFitWidth = currentUnrotFitWidth,
                zoom = currentZoom,
                anchorHitPx = anchorHitPx,
                circleMinHitPx = circleMinHitPx,
                normToScreen = { p -> normToScreen(p, currentZoom, currentPan, currentRotation) }
              )
              currentOnSelectPin(hit?.id)
            }
          }
        }
      }
  ) {
    Canvas(modifier = Modifier.fillMaxSize()) {
      if (imageBitmap != null) {
        val imgCenter = normToScreen(NormalizedPoint(500f, 500f))
        val unrotW = (if (normRotDeg == 90 || normRotDeg == 270) fitRect.height else fitRect.width) * zoom
        val unrotH = (if (normRotDeg == 90 || normRotDeg == 270) fitRect.width else fitRect.height) * zoom
        withTransform({
          translate(left = imgCenter.x, top = imgCenter.y)
          if (normRotDeg != 0) rotate(degrees = normRotDeg.toFloat(), pivot = Offset.Zero)
        }) {
          drawImage(
            image = imageBitmap,
            dstOffset = IntOffset((-unrotW * 0.5f).roundToInt(), (-unrotH * 0.5f).roundToInt()),
            dstSize = IntSize(unrotW.roundToInt().coerceAtLeast(1), unrotH.roundToInt().coerceAtLeast(1))
          )
        }
      }

      // Optional rule-of-thirds + center crosshairs
      if (showGridGuides) {
        val guideColor = Color.White.copy(alpha = 0.14f)
        for (i in 1..2) {
          val p = i * 333.33f
          val vTop = normToScreen(NormalizedPoint(p, 0f))
          val vBot = normToScreen(NormalizedPoint(p, 1000f))
          drawLine(guideColor, vTop, vBot, strokeWidth = 1.dp.toPx())
          val hL = normToScreen(NormalizedPoint(0f, p))
          val hR = normToScreen(NormalizedPoint(1000f, p))
          drawLine(guideColor, hL, hR, strokeWidth = 1.dp.toPx())
        }
      }

      // Draw each pin overlay strictly bottom-to-top (lastIndex -> 0)
      activePins.asReversed().forEach { pin ->
        if (!pin.visible) return@forEach
        if (isolatedPinId != null && pin.id != isolatedPinId) return@forEach
        if (calibration.disableRightSpeaker && pin.id == "speaker_r") return@forEach

        val isSelected = pin.id == selectedPinId
        val isPreview = previewOverlayPins != null
        val baseColor = when {
          isPreview -> BoxVisionColors.LimeAccent
          isSelected -> BoxVisionColors.CyanAccent
          pin.type == PinType.SPEAKER -> BoxVisionColors.AmberAccent
          pin.type.isMetadataPin -> Color(0xFF2DD4BF)
          pin.type.category == PinCategory.DISPLAY -> Color(0xFF38BDF8)
          else -> BoxVisionColors.VioletAccent
        }
        drawPinOverlay(
          pin = pin,
          color = baseColor,
          isSelected = isSelected,
          unrotFitWidth = unrotatedFitWidth,
          zoom = zoom,
          audioMetadata = audioMetadata,
          projectName = projectName,
          normToScreen = { pt -> normToScreen(pt) }
        )
      }

      // Draw selected pin's drag handles on top so buried layers remain editable
      val topHandlesPin = activePins.firstOrNull {
        it.id == selectedPinId &&
          it.visible &&
          (isolatedPinId == null || it.id == isolatedPinId) &&
          !(calibration.disableRightSpeaker && it.id == "speaker_r")
      }
      if (topHandlesPin != null) {
        drawPinSelectionHandles(
          pin = topHandlesPin,
          color = if (previewOverlayPins != null) BoxVisionColors.LimeAccent else BoxVisionColors.CyanAccent,
          unrotFitWidth = unrotatedFitWidth,
          zoom = zoom,
          normToScreen = { pt -> normToScreen(pt) }
        )
      }
    }

    // Non-convex quad guard warning
    val selectedPin = activePins.firstOrNull { it.id == selectedPinId }
    val selectedQuad = selectedPin?.geometry as? PinGeometry.Quad
    if (selectedQuad != null && !selectedQuad.isConvex()) {
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = BoxVisionColors.ErrorCrimson.copy(alpha = 0.92f),
        modifier = Modifier
          .align(Alignment.TopCenter)
          .padding(top = 10.dp)
      ) {
        Text(
          text = "Non-convex quad — drag corners outward until edges don't cross",
          style = MaterialTheme.typography.labelSmall,
          color = Color.White,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
      }
    }

    // Dynamic 3x Magnifier Loupe positioned away from finger in current screen orientation
    val focus = activeDragFocusNorm
    if (loupeEnabled && focus != null && imageBitmap != null) {
      val focusScreen = normToScreen(focus)
      val loupeOnRight = focusScreen.x < stageSize.width * 0.5f
      MagnifierLoupeCard(
        imageBitmap = imageBitmap,
        focusNorm = focus,
        viewRotationDeg = normRotDeg,
        modifier = Modifier
          .align(if (loupeOnRight) Alignment.TopEnd else Alignment.TopStart)
          .padding(12.dp)
      )
    }
  }
}

@Composable
private fun MagnifierLoupeCard(
  imageBitmap: ImageBitmap,
  focusNorm: NormalizedPoint,
  viewRotationDeg: Int,
  modifier: Modifier = Modifier
) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = BoxVisionColors.ObsidianBg,
    border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
    shadowElevation = 8.dp,
    modifier = modifier.size(112.dp)
  ) {
    Box(modifier = Modifier.fillMaxSize()) {
      Canvas(modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))) {
        val bw = imageBitmap.width
        val bh = imageBitmap.height
        val cx = ((focusNorm.x / 1000f) * bw).roundToInt().coerceIn(0, (bw - 1).coerceAtLeast(0))
        val cy = ((focusNorm.y / 1000f) * bh).roundToInt().coerceIn(0, (bh - 1).coerceAtLeast(0))
        val halfSize = (min(bw, bh) / 10).coerceIn(32, 160)
        val left = (cx - halfSize).coerceIn(0, (bw - halfSize * 2).coerceAtLeast(0))
        val top = (cy - halfSize).coerceIn(0, (bh - halfSize * 2).coerceAtLeast(0))
        val w = (halfSize * 2).coerceAtMost(bw - left).coerceAtLeast(1)
        val h = (halfSize * 2).coerceAtMost(bh - top).coerceAtLeast(1)
        withTransform({
          if (viewRotationDeg != 0) {
            rotate(degrees = viewRotationDeg.toFloat(), pivot = Offset(size.width * 0.5f, size.height * 0.5f))
          }
        }) {
          drawImage(
            image = imageBitmap,
            srcOffset = IntOffset(left, top),
            srcSize = IntSize(w, h),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))
          )
        }
        val c = Offset(size.width * 0.5f, size.height * 0.5f)
        drawLine(BoxVisionColors.CyanAccent, Offset(c.x - 14f, c.y), Offset(c.x + 14f, c.y), strokeWidth = 2f)
        drawLine(BoxVisionColors.CyanAccent, Offset(c.x, c.y - 14f), Offset(c.x, c.y + 14f), strokeWidth = 2f)
      }
      Text(
        text = "${focusNorm.x.roundToInt()}, ${focusNorm.y.roundToInt()}",
        style = MonoNumericStyle,
        color = Color.White,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .background(Color.Black.copy(alpha = 0.7f))
          .padding(horizontal = 6.dp, vertical = 2.dp)
      )
    }
  }
}

private fun DrawScope.drawPinOverlay(
  pin: CalibrationPin,
  color: Color,
  isSelected: Boolean,
  unrotFitWidth: Float,
  zoom: Float,
  audioMetadata: AudioMetadata,
  projectName: String,
  normToScreen: (NormalizedPoint) -> Offset
) {
  val strokeW = if (isSelected) 3.dp.toPx() else 1.8.dp.toPx()
  when (val g = pin.geometry) {
    is PinGeometry.Quad -> {
      val pts = g.corners().map(normToScreen)
      val path = Path().apply {
        moveTo(pts[0].x, pts[0].y)
        lineTo(pts[1].x, pts[1].y)
        lineTo(pts[2].x, pts[2].y)
        lineTo(pts[3].x, pts[3].y)
        close()
      }
      val quadColor = if (!g.isConvex() && isSelected) BoxVisionColors.ErrorCrimson else color
      val fillAlpha = when {
        pin.type.isMetadataPin && pin.overlayStyle.backdrop == PinOverlayBackdrop.DARK_LCD -> 0.55f
        pin.type.isMetadataPin && pin.overlayStyle.backdrop == PinOverlayBackdrop.SOFT_GLASS -> 0.28f
        isSelected -> 0.16f
        else -> 0.08f
      }
      val fillColor = if (pin.type.isMetadataPin && pin.overlayStyle.backdrop != PinOverlayBackdrop.TRANSPARENT) {
        Color(0xFF070B12).copy(alpha = fillAlpha)
      } else {
        quadColor.copy(alpha = fillAlpha)
      }
      drawPath(path, fillColor)
      drawPath(path, quadColor, style = Stroke(width = strokeW))
      if (pin.type.isMetadataPin && g.isConvex()) {
        drawMetadataQuadPreview(pts, pin, audioMetadata, projectName)
      }
    }
    is PinGeometry.Circle -> {
      val c = normToScreen(NormalizedPoint(g.centerX, g.centerY))
      val rPx = ((g.radius / 1000f) * unrotFitWidth * zoom).coerceAtLeast(8f)
      drawCircle(color.copy(alpha = if (isSelected) 0.16f else 0.08f), radius = rPx, center = c)
      drawCircle(color, radius = rPx, center = c, style = Stroke(width = strokeW))
      drawCircle(color, radius = 4.dp.toPx(), center = c)
    }
    is PinGeometry.Anchor -> {
      val c = normToScreen(NormalizedPoint(g.centerX, g.centerY))
      val rPx = if (isSelected) 13.dp.toPx() else 9.dp.toPx()
      drawCircle(color.copy(alpha = 0.22f), radius = rPx, center = c)
      drawCircle(color, radius = rPx, center = c, style = Stroke(width = strokeW))
      drawLine(color, Offset(c.x - rPx, c.y), Offset(c.x + rPx, c.y), strokeWidth = 1.5.dp.toPx())
      drawLine(color, Offset(c.x, c.y - rPx), Offset(c.x, c.y + rPx), strokeWidth = 1.5.dp.toPx())
    }
  }
}

private fun DrawScope.drawPinSelectionHandles(
  pin: CalibrationPin,
  color: Color,
  unrotFitWidth: Float,
  zoom: Float,
  normToScreen: (NormalizedPoint) -> Offset
) {
  when (val g = pin.geometry) {
    is PinGeometry.Quad -> {
      val handleColor = if (!g.isConvex()) BoxVisionColors.ErrorCrimson else color
      g.corners().map(normToScreen).forEach { p ->
        drawCircle(BoxVisionColors.ObsidianBg, radius = 9.dp.toPx(), center = p)
        drawCircle(handleColor, radius = 6.5.dp.toPx(), center = p)
      }
    }
    is PinGeometry.Circle -> {
      val c = normToScreen(NormalizedPoint(g.centerX, g.centerY))
      val rPx = ((g.radius / 1000f) * unrotFitWidth * zoom).coerceAtLeast(8f)
      val edgeHandle = Offset(c.x + rPx, c.y)
      drawCircle(BoxVisionColors.ObsidianBg, radius = 9.dp.toPx(), center = edgeHandle)
      drawCircle(BoxVisionColors.AmberAccent, radius = 6.5.dp.toPx(), center = edgeHandle)
    }
    is PinGeometry.Anchor -> Unit
  }
}

private fun DrawScope.drawMetadataQuadPreview(
  pts: List<Offset>,
  pin: CalibrationPin,
  meta: AudioMetadata,
  projectName: String
) {
  val qWidth = hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y)
  val qHeight = hypot(pts[3].x - pts[0].x, pts[3].y - pts[0].y)
  if (qWidth < 24f || qHeight < 12f) return

  val center = Offset(
    (pts[0].x + pts[1].x + pts[2].x + pts[3].x) * 0.25f,
    (pts[0].y + pts[1].y + pts[2].y + pts[3].y) * 0.25f
  )
  val angleDeg = (atan2(pts[1].y - pts[0].y, pts[1].x - pts[0].x) * 180.0 / Math.PI).toFloat()

  val titleText = meta.title.ifBlank { projectName.ifBlank { "Untitled Track" } }
  val artistLine = if (pin.overlayStyle.showAlbum && meta.album.isNotBlank()) {
    "${meta.artist.ifBlank { "Unknown Artist" }} · ${meta.album}"
  } else {
    meta.artist.ifBlank { "Unknown Artist" }
  }

  val customTint = pin.overlayStyle.customTextColorHex?.let {
    runCatching { android.graphics.Color.parseColor(it) }.getOrNull()
  }
  val primaryInt = customTint ?: android.graphics.Color.WHITE
  val secondaryInt = customTint ?: android.graphics.Color.rgb(0, 229, 255)

  val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
    typeface = android.graphics.Typeface.DEFAULT_BOLD
    textAlign = when (pin.overlayStyle.alignment) {
      MetadataAlignment.LEFT -> android.graphics.Paint.Align.LEFT
      MetadataAlignment.CENTER -> android.graphics.Paint.Align.CENTER
      MetadataAlignment.RIGHT -> android.graphics.Paint.Align.RIGHT
    }
    setShadowLayer(4f, 0f, 1.5f, android.graphics.Color.argb(200, 0, 0, 0))
  }

  val padX = (qWidth * 0.06f).coerceIn(6f, 20f)
  val availW = (qWidth - padX * 2f).coerceAtLeast(10f)
  val xLocal = when (pin.overlayStyle.alignment) {
    MetadataAlignment.LEFT -> -qWidth * 0.5f + padX
    MetadataAlignment.CENTER -> 0f
    MetadataAlignment.RIGHT -> qWidth * 0.5f - padX
  }

  withTransform({
    translate(center.x, center.y)
    rotate(angleDeg, pivot = Offset.Zero)
  }) {
    val nc = drawContext.canvas.nativeCanvas
    when (pin.type) {
      PinType.TRACK_TITLE -> {
        paint.color = primaryInt
        paint.textSize = (qHeight * 0.54f).coerceIn(11f, 36f)
        val measured = paint.measureText(titleText).coerceAtLeast(1f)
        if (measured > availW) paint.textSize *= (availW / measured)
        val fm = paint.fontMetrics
        nc.drawText(titleText, xLocal, -(fm.ascent + fm.descent) * 0.5f, paint)
      }
      PinType.ARTIST -> {
        paint.color = secondaryInt
        paint.textSize = (qHeight * 0.48f).coerceIn(10f, 30f)
        val measured = paint.measureText(artistLine).coerceAtLeast(1f)
        if (measured > availW) paint.textSize *= (availW / measured)
        val fm = paint.fontMetrics
        nc.drawText(artistLine, xLocal, -(fm.ascent + fm.descent) * 0.5f, paint)
      }
      PinType.METADATA_CARD -> {
        paint.color = primaryInt
        paint.textSize = (qHeight * 0.32f).coerceIn(10f, 28f)
        val m1 = paint.measureText(titleText).coerceAtLeast(1f)
        if (m1 > availW) paint.textSize *= (availW / m1)
        val fm1 = paint.fontMetrics
        nc.drawText(titleText, xLocal, -qHeight * 0.14f - (fm1.ascent + fm1.descent) * 0.5f, paint)

        paint.color = secondaryInt
        paint.textSize = (qHeight * 0.24f).coerceIn(9f, 22f)
        val m2 = paint.measureText(artistLine).coerceAtLeast(1f)
        if (m2 > availW) paint.textSize *= (availW / m2)
        val fm2 = paint.fontMetrics
        nc.drawText(artistLine, xLocal, qHeight * 0.22f - (fm2.ascent + fm2.descent) * 0.5f, paint)
      }
      else -> Unit
    }
  }
}

private fun isPointInsideQuadScreen(
  pt: Offset,
  quad: PinGeometry.Quad,
  normToScreen: (NormalizedPoint) -> Offset
): Boolean {
  val poly = quad.corners().map(normToScreen)
  var inside = false
  var j = poly.size - 1
  for (i in poly.indices) {
    val xi = poly[i].x
    val yi = poly[i].y
    val xj = poly[j].x
    val yj = poly[j].y
    val intersect = ((yi > pt.y) != (yj > pt.y)) &&
      (pt.x < (xj - xi) * (pt.y - yi) / ((yj - yi).takeIf { kotlin.math.abs(it) > 1e-4f } ?: 1e-4f) + xi)
    if (intersect) inside = !inside
    j = i
  }
  return inside
}

private fun findPinAtScreenPoint(
  pt: Offset,
  pins: List<CalibrationPin>,
  unrotFitWidth: Float,
  zoom: Float,
  anchorHitPx: Float,
  circleMinHitPx: Float,
  normToScreen: (NormalizedPoint) -> Offset
): CalibrationPin? {
  // Prioritize anchors/circles over large quads so small controls remain selectable
  val ordered = pins.sortedBy {
    when (it.geometry) {
      is PinGeometry.Anchor -> 0
      is PinGeometry.Circle -> 1
      is PinGeometry.Quad -> 2
    }
  }
  return ordered.firstOrNull { pin ->
    when (val g = pin.geometry) {
      is PinGeometry.Anchor -> {
        val c = normToScreen(NormalizedPoint(g.centerX, g.centerY))
        hypot(pt.x - c.x, pt.y - c.y) <= anchorHitPx
      }
      is PinGeometry.Circle -> {
        val c = normToScreen(NormalizedPoint(g.centerX, g.centerY))
        val rPx = (g.radius / 1000f) * unrotFitWidth * zoom
        hypot(pt.x - c.x, pt.y - c.y) <= max(rPx, circleMinHitPx)
      }
      is PinGeometry.Quad -> isPointInsideQuadScreen(pt, g, normToScreen)
    }
  }
}
