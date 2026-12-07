package com.tushick.boxvision

import com.tushick.boxvision.core.model.NormalizedPoint
import com.tushick.boxvision.core.model.PinGeometry
import com.tushick.boxvision.core.model.SpectrumConfig
import com.tushick.boxvision.engine.audio.AudioTelemetryEngine
import com.tushick.boxvision.engine.audio.FFTProcessor
import com.tushick.boxvision.engine.graphics.HomographyCalculator
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class FFTAndHomographyTest {

  @Test
  fun `fft detects 120Hz bass energy over treble for pure bass sine`() {
    val fft = FFTProcessor(2048)
    val sr = 44100
    val samples = FloatArray(2048) { i ->
      (0.8 * sin(2.0 * PI * 120.0 * i / sr)).toFloat()
    }
    val spec = FloatArray(64)
    val wave = FloatArray(36)
    val energies = FloatArray(6)

    fft.analyze(samples, sr, 24, 18000, true, spec, wave, energies)
    assertTrue("Expected noticeable bass energy (${energies[1]})", energies[1] > 0.35f)
    assertTrue("Expected bass > treble (${energies[1]} vs ${energies[4]})", energies[1] > energies[4] + 0.15f)
  }

  @Test
  fun `4096-pt fft resolves 96 log bands and 128 continuous bands with sub-bin bass interpolation`() {
    val fft = FFTProcessor(4096)
    val sr = 44100
    // Pure 48 Hz sub-bass + 2400 Hz harmonic
    val samples = FloatArray(4096) { i ->
      (0.75 * sin(2.0 * PI * 48.0 * i / sr) + 0.35 * sin(2.0 * PI * 2400.0 * i / sr)).toFloat()
    }
    val spec96 = FloatArray(96)
    val spec128 = FloatArray(128)
    val wave128 = FloatArray(128)
    val energies = FloatArray(6)

    fft.analyzeHighRes(samples, sr, 24, 18000, true, spec96, spec128, wave128, energies)

    // 48 Hz is ~10.4% along log axis 24..18000 Hz -> around band ~10 in 96 bands
    val lowPeakIdx = (0 until 24).maxByOrNull { spec96[it] }!!
    assertTrue("Expected low bass peak around 48 Hz (idx=$lowPeakIdx)", lowPeakIdx in 6..15)
    assertTrue("Expected distinct sub-bin variation in low bands", spec96[lowPeakIdx] > spec96[0] + 0.05f)
    assertTrue("Expected continuous 128-band curve peak near 48 Hz", spec128.maxOrNull()!! > 0.55f)
    assertTrue("Expected smoothed wave128 populated", wave128.maxOrNull()!! > 0.45f)
  }

  @Test
  fun `telemetry engine produces deterministic 60fps 96-band and 128-band snapshot and stereo levels`() {
    val engine = AudioTelemetryEngine()
    val sr = 44100
    val left = FloatArray(4096) { i -> (0.7 * sin(2.0 * PI * 55.0 * i / sr)).toFloat() }
    val right = FloatArray(4096) { i -> (0.3 * sin(2.0 * PI * 55.0 * i / sr)).toFloat() }
    val snap = engine.processPcmFrame(left, right, sr, SpectrumConfig(), 1000L, 0.5f, 16.67f)

    assertTrue(snap.leftRms > snap.rightRms)
    assertEquals(0.5f, snap.playbackProgress, 1e-4f)
    assertEquals(96, snap.spectrum96.size)
    assertEquals(96, snap.spectrumPeaks96.size)
    assertEquals(128, snap.spectrum128.size)
    assertEquals(128, snap.spectrumPeaks128.size)
    assertEquals(128, snap.wave128.size)
    assertEquals(128, snap.scope128.size)
    assertEquals(64, snap.spectrum64.size)
    assertEquals(36, snap.wave36.size)
    assertTrue(snap.spectrum96.maxOrNull()!! > 0.25f)
    assertTrue(snap.wave128.maxOrNull()!! > 0.20f)
  }

  @Test
  fun `homography maps unit square corners to perspective quad and inverts cleanly`() {
    val quad = PinGeometry.Quad(
      topLeft = NormalizedPoint(280f, 320f),
      topRight = NormalizedPoint(720f, 340f),
      bottomRight = NormalizedPoint(760f, 510f),
      bottomLeft = NormalizedPoint(240f, 490f)
    )
    assertTrue(HomographyCalculator.validateQuad(quad))
    val forward = HomographyCalculator.solveUnitSquareToQuad(quad)
    val inverse = HomographyCalculator.invert3x3(forward)

    val p0 = HomographyCalculator.transformPoint(forward, 0f, 0f)
    assertEquals(0.28f, p0.x, 1e-3f)
    assertEquals(0.32f, p0.y, 1e-3f)

    val p2 = HomographyCalculator.transformPoint(forward, 1f, 1f)
    assertEquals(0.76f, p2.x, 1e-3f)
    assertEquals(0.51f, p2.y, 1e-3f)

    val roundTrip = HomographyCalculator.transformPoint(inverse, p2.x, p2.y)
    assertTrue(abs(roundTrip.x - 1f) < 1e-2f)
    assertTrue(abs(roundTrip.y - 1f) < 1e-2f)
  }
}
