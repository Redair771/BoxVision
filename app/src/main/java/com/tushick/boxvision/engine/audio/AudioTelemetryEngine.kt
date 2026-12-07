package com.tushick.boxvision.engine.audio

import com.tushick.boxvision.core.model.*
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.*

data class AudioFrameTelemetry(
  val spectrum64: FloatArray = FloatArray(64),
  val spectrumPeaks64: FloatArray = FloatArray(64),
  val wave36: FloatArray = FloatArray(36),
  val scope128: FloatArray = FloatArray(128),
  val spectrum96: FloatArray = FloatArray(96),
  val spectrumPeaks96: FloatArray = FloatArray(96),
  val spectrum128: FloatArray = FloatArray(128),
  val spectrumPeaks128: FloatArray = FloatArray(128),
  val wave128: FloatArray = FloatArray(128),
  val subBass: Float = 0f,
  val bass: Float = 0f,
  val lowMid: Float = 0f,
  val highMid: Float = 0f,
  val treble: Float = 0f,
  val transientFlux: Float = 0f,
  val isTransientHit: Boolean = false,
  val leftRms: Float = 0f,
  val rightRms: Float = 0f,
  val leftPeak: Float = 0f,
  val rightPeak: Float = 0f,
  val leftFastPeak: Float = 0f,
  val rightFastPeak: Float = 0f,
  val playbackProgress: Float = 0f,
  val timestampMs: Long = 0L
) {
  fun copyInto(dst: AudioFrameTelemetry): AudioFrameTelemetry {
    spectrum64.copyInto(dst.spectrum64)
    spectrumPeaks64.copyInto(dst.spectrumPeaks64)
    wave36.copyInto(dst.wave36)
    scope128.copyInto(dst.scope128)
    spectrum96.copyInto(dst.spectrum96)
    spectrumPeaks96.copyInto(dst.spectrumPeaks96)
    spectrum128.copyInto(dst.spectrum128)
    spectrumPeaks128.copyInto(dst.spectrumPeaks128)
    wave128.copyInto(dst.wave128)
    return dst.copy(
      subBass = subBass,
      bass = bass,
      lowMid = lowMid,
      highMid = highMid,
      treble = treble,
      transientFlux = transientFlux,
      isTransientHit = isTransientHit,
      leftRms = leftRms,
      rightRms = rightRms,
      leftPeak = leftPeak,
      rightPeak = rightPeak,
      leftFastPeak = leftFastPeak,
      rightFastPeak = rightFastPeak,
      playbackProgress = playbackProgress,
      timestampMs = timestampMs
    )
  }
}

class SpectrumDynamicsProcessor(private val bands: Int = 96) {
  val smoothed = FloatArray(bands)
  val peaks = FloatArray(bands)
  private val holdTimersMs = FloatArray(bands)

  fun process(raw: FloatArray, config: SpectrumConfig, dtMs: Float) {
    val attack = config.attack.coerceIn(0.05f, 1f)
    val decay = config.decay.coerceIn(0.05f, 1f)
    val smooth = config.smoothing.coerceIn(0f, 0.95f)
    val gain = config.gain.coerceIn(0.2f, 2.5f)
    val frameUnits = (dtMs / 16.6667f).coerceIn(0.25f, 4f)
    val fallRate = (config.peakFallSpeed * 1.4f + 0.1f) * (dtMs / 1000f)

    val baseAttack = (attack * (1f - smooth * 0.55f)).coerceIn(0.04f, 0.96f)
    val baseDecay = (1f - decay * 0.88f).coerceIn(0.04f, 0.96f)
    val attackCoeff = (1f - (1f - baseAttack).pow(frameUnits)).coerceIn(0.03f, 0.97f)
    val decayCoeff = (1f - (1f - baseDecay).pow(frameUnits)).coerceIn(0.03f, 0.97f)

    for (i in 0 until bands) {
      val target = (raw[i] * gain).coerceIn(0f, 1f)
      val cur = smoothed[i]
      val coeff = if (target > cur) attackCoeff else decayCoeff
      val next = (cur + (target - cur) * coeff).coerceIn(0f, 1f)
      smoothed[i] = next

      if (next >= peaks[i]) {
        peaks[i] = next
        holdTimersMs[i] = config.peakHoldMs.toFloat()
      } else if (holdTimersMs[i] > 0f) {
        holdTimersMs[i] = (holdTimersMs[i] - dtMs).coerceAtLeast(0f)
      } else {
        peaks[i] = (peaks[i] - fallRate).coerceAtLeast(next)
      }
    }
  }

  fun reset() {
    smoothed.fill(0f)
    peaks.fill(0f)
    holdTimersMs.fill(0f)
  }
}

class StereoMeterDynamics {
  var leftRms = 0f
    private set
  var rightRms = 0f
    private set
  var leftFastPeak = 0f
    private set
  var rightFastPeak = 0f
    private set
  var leftPeak = 0f
    private set
  var rightPeak = 0f
    private set
  private var leftHoldMs = 0f
  private var rightHoldMs = 0f

  fun process(
    rawRmsL: Float,
    rawRmsR: Float,
    rawPeakL: Float = rawRmsL,
    rawPeakR: Float = rawRmsR,
    peakHoldMs: Int,
    decay: Float,
    dtMs: Float
  ) {
    val dtSec = (dtMs / 1000f).coerceIn(0.001f, 0.25f)
    val targetRmsL = linearToMeterDbNorm(rawRmsL)
    val targetRmsR = linearToMeterDbNorm(rawRmsR)
    val targetPeakL = linearToMeterDbNorm(max(rawPeakL, rawRmsL))
    val targetPeakR = linearToMeterDbNorm(max(rawPeakR, rawRmsR))

    val rmsAttack = (dtSec * 16f).coerceIn(0.18f, 0.78f)
    val rmsFall = (0.45f + (1f - decay) * 0.80f) * dtSec
    leftRms = if (targetRmsL > leftRms) {
      leftRms + (targetRmsL - leftRms) * rmsAttack
    } else {
      (leftRms - rmsFall).coerceAtLeast(targetRmsL)
    }
    rightRms = if (targetRmsR > rightRms) {
      rightRms + (targetRmsR - rightRms) * rmsAttack
    } else {
      (rightRms - rmsFall).coerceAtLeast(targetRmsR)
    }

    val fastFall = (0.85f + (1f - decay) * 1.15f) * dtSec
    leftFastPeak = if (targetPeakL >= leftFastPeak) targetPeakL else (leftFastPeak - fastFall).coerceAtLeast(targetPeakL)
    rightFastPeak = if (targetPeakR >= rightFastPeak) targetPeakR else (rightFastPeak - fastFall).coerceAtLeast(targetPeakR)

    val holdFall = (0.30f + (1f - decay) * 0.55f) * dtSec
    if (leftFastPeak >= leftPeak) {
      leftPeak = leftFastPeak
      leftHoldMs = peakHoldMs.toFloat()
    } else if (leftHoldMs > 0f) {
      leftHoldMs = (leftHoldMs - dtMs).coerceAtLeast(0f)
    } else {
      leftPeak = (leftPeak - holdFall).coerceAtLeast(leftFastPeak)
    }

    if (rightFastPeak >= rightPeak) {
      rightPeak = rightFastPeak
      rightHoldMs = peakHoldMs.toFloat()
    } else if (rightHoldMs > 0f) {
      rightHoldMs = (rightHoldMs - dtMs).coerceAtLeast(0f)
    } else {
      rightPeak = (rightPeak - holdFall).coerceAtLeast(rightFastPeak)
    }
  }

  fun reset() {
    leftRms = 0f
    rightRms = 0f
    leftFastPeak = 0f
    rightFastPeak = 0f
    leftPeak = 0f
    rightPeak = 0f
    leftHoldMs = 0f
    rightHoldMs = 0f
  }

  companion object {
    fun linearToMeterDbNorm(linear: Float, minDb: Float = -42f): Float {
      val clamped = linear.coerceIn(0f, 1f)
      if (clamped <= 1e-5f) return 0f
      val db = 20f * log10(clamped)
      return ((db - minDb) / -minDb).coerceIn(0f, 1f)
    }
  }
}

/**
 * High-resolution 60 FPS audio telemetry engine (4096-pt FFT, 96 logarithmic bands & 128 continuous bands)
 * consumed directly by the OpenGL renderer and throttled for Compose UI.
 */
class AudioTelemetryEngine {
  private val fft = FFTProcessor(4096)
  private val dynamics96 = SpectrumDynamicsProcessor(96)
  private val dynamics128 = SpectrumDynamicsProcessor(128)
  private val stereoDynamics = StereoMeterDynamics()

  private val rawSpectrum96 = FloatArray(96)
  private val rawSpectrum128 = FloatArray(128)
  private val rawWave128 = FloatArray(128)
  private val rawEnergies = FloatArray(6)
  private val monoScratch = FloatArray(4096)
  private val scopeScratch = FloatArray(128)
  private val waveDynamics = FloatArray(128)
  private var prevFlux = 0f

  private val latestTelemetry = AtomicReference(AudioFrameTelemetry())

  fun currentSnapshot(): AudioFrameTelemetry = latestTelemetry.get()

  fun reset() {
    dynamics96.reset()
    dynamics128.reset()
    stereoDynamics.reset()
    waveDynamics.fill(0f)
    prevFlux = 0f
    latestTelemetry.set(AudioFrameTelemetry())
  }

  fun processPcmFrame(
    leftSamples: FloatArray,
    rightSamples: FloatArray,
    sampleRate: Int,
    config: SpectrumConfig,
    timestampMs: Long,
    progressNormalized: Float,
    dtMs: Float = 16.67f
  ): AudioFrameTelemetry {
    val n = min(leftSamples.size, min(rightSamples.size, 4096))
    // Use tight recent ~768 samples for RMS/peak punchiness while feeding full 4096-pt FFT window for bass resolution
    val meterSpan = min(n, 1024).coerceAtLeast(1)
    var sumSqL = 0f
    var sumSqR = 0f
    var peakL = 0f
    var peakR = 0f
    for (i in 0 until n) {
      val l = leftSamples[i]
      val r = rightSamples[i]
      if (i < meterSpan) {
        sumSqL += l * l
        sumSqR += r * r
        val absL = abs(l)
        val absR = abs(r)
        if (absL > peakL) peakL = absL
        if (absR > peakR) peakR = absR
      }
      monoScratch[i] = 0.5f * (l + r)
    }
    for (i in n until 4096) monoScratch[i] = 0f

    val rmsL = sqrt((sumSqL / meterSpan)).coerceIn(0f, 1f)
    val rmsR = sqrt((sumSqR / meterSpan)).coerceIn(0f, 1f)

    // Smooth interpolated 128-point time-domain oscilloscope waveform across active ~1024-sample window
    val scopeSpan = min(n, 1024)
    if (scopeSpan > 1) {
      for (i in 0 until 128) {
        val fIdx = (i / 127f) * (scopeSpan - 1)
        val i0 = fIdx.toInt().coerceIn(0, scopeSpan - 1)
        val i1 = (i0 + 1).coerceAtMost(scopeSpan - 1)
        val frac = fIdx - i0
        val sample = monoScratch[i0] * (1f - frac) + monoScratch[i1] * frac
        scopeScratch[i] = sample.coerceIn(-1f, 1f)
      }
    } else {
      scopeScratch.fill(0f)
    }

    fft.analyzeHighRes(
      monoInput = monoScratch,
      sampleRate = sampleRate,
      lowFreqHz = config.lowFreqHz,
      highFreqHz = config.highFreqHz,
      logarithmic = config.frequencyScale == FrequencyScale.LOGARITHMIC,
      outSpectrum96 = rawSpectrum96,
      outSpectrum128 = rawSpectrum128,
      outWave128 = rawWave128,
      outEnergies6 = rawEnergies
    )

    dynamics96.process(rawSpectrum96, config, dtMs)
    dynamics128.process(rawSpectrum128, config, dtMs)
    stereoDynamics.process(rmsL, rmsR, peakL.coerceIn(0f, 1f), peakR.coerceIn(0f, 1f), config.peakHoldMs, config.decay, dtMs)

    // Build smooth 128-band continuous wave envelope from smoothed 128-band spectrum
    val gain = config.gain.coerceIn(0.2f, 2.5f)
    val frameUnits = (dtMs / 16.6667f).coerceIn(0.25f, 4f)
    val waveCoeff = (1f - (1f - 0.52f).pow(frameUnits)).coerceIn(0.12f, 0.90f)
    for (i in 0 until 128) {
      val target = (rawWave128[i] * gain).coerceIn(0f, 1f)
      waveDynamics[i] = (waveDynamics[i] + (target - waveDynamics[i]) * waveCoeff).coerceIn(0f, 1f)
    }

    val spec96Copy = dynamics96.smoothed.copyOf()
    val peaks96Copy = dynamics96.peaks.copyOf()
    val spec128Copy = dynamics128.smoothed.copyOf()
    val peaks128Copy = dynamics128.peaks.copyOf()
    val wave128Copy = waveDynamics.copyOf()

    // Populate legacy 64/36 views cleanly from high-res telemetry
    val spec64 = FloatArray(64) { i ->
      val idx = ((i + 0.5f) / 64f * 96f).toInt().coerceIn(0, 95)
      spec96Copy[idx]
    }
    val peaks64 = FloatArray(64) { i ->
      val idx = ((i + 0.5f) / 64f * 96f).toInt().coerceIn(0, 95)
      peaks96Copy[idx]
    }
    val wave36 = FloatArray(36) { i ->
      val idx = ((i + 0.5f) / 36f * 128f).toInt().coerceIn(0, 127)
      wave128Copy[idx]
    }

    val flux = rawEnergies[5]
    val transientHit = flux > 0.22f && flux > prevFlux * 1.16f
    prevFlux = prevFlux * 0.72f + flux * 0.28f

    val snapshot = AudioFrameTelemetry(
      spectrum64 = spec64,
      spectrumPeaks64 = peaks64,
      wave36 = wave36,
      scope128 = scopeScratch.copyOf(),
      spectrum96 = spec96Copy,
      spectrumPeaks96 = peaks96Copy,
      spectrum128 = spec128Copy,
      spectrumPeaks128 = peaks128Copy,
      wave128 = wave128Copy,
      subBass = rawEnergies[0],
      bass = rawEnergies[1],
      lowMid = rawEnergies[2],
      highMid = rawEnergies[3],
      treble = rawEnergies[4],
      transientFlux = flux,
      isTransientHit = transientHit,
      leftRms = stereoDynamics.leftRms,
      rightRms = stereoDynamics.rightRms,
      leftPeak = stereoDynamics.leftPeak,
      rightPeak = stereoDynamics.rightPeak,
      leftFastPeak = stereoDynamics.leftFastPeak,
      rightFastPeak = stereoDynamics.rightFastPeak,
      playbackProgress = progressNormalized.coerceIn(0f, 1f),
      timestampMs = timestampMs
    )
    latestTelemetry.set(snapshot)
    return snapshot
  }

  companion object {
    fun evaluateReactivityMapping(
      mapping: ReactivityMapping,
      telemetry: AudioFrameTelemetry
    ): Float {
      val raw = when (mapping.source) {
        AudioSignalSource.SUB_BASS -> telemetry.subBass
        AudioSignalSource.BASS -> telemetry.bass
        AudioSignalSource.LOW_MID -> telemetry.lowMid
        AudioSignalSource.HIGH_MID -> telemetry.highMid
        AudioSignalSource.TREBLE -> telemetry.treble
        AudioSignalSource.FULL_SPECTRUM ->
          (telemetry.subBass + telemetry.bass + telemetry.lowMid + telemetry.highMid + telemetry.treble) / 5f
        AudioSignalSource.LEFT_RMS -> telemetry.leftRms
        AudioSignalSource.RIGHT_RMS -> telemetry.rightRms
        AudioSignalSource.PEAK_LEVEL -> max(telemetry.leftPeak, telemetry.rightPeak)
        AudioSignalSource.TRANSIENT_FLUX -> telemetry.transientFlux
        AudioSignalSource.PLAYBACK_PROGRESS -> telemetry.playbackProgress
      }
      val gained = (raw * mapping.sensitivity).coerceIn(0f, 1f)
      val shaped = when (mapping.curve) {
        ReactivityCurve.LINEAR -> gained
        ReactivityCurve.SOFT -> sqrt(gained)
        ReactivityCurve.HARD -> if (gained > 0.45f) ((gained - 0.45f) / 0.55f) else 0f
        ReactivityCurve.EXPONENTIAL -> gained * gained
        ReactivityCurve.LOGARITHMIC -> (ln(1f + gained * 9f) / ln(10f))
      }
      val oriented = if (mapping.inverted) 1f - shaped else shaped
      val lo = min(mapping.minOutput, mapping.maxOutput)
      val hi = max(mapping.minOutput, mapping.maxOutput)
      return lo + oriented * (hi - lo)
    }
  }
}
