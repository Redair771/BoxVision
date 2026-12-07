package com.tushick.boxvision.engine.audio

import kotlin.math.*

/**
 * Zero-allocation Radix-2 Cooley-Tukey FFT processor (default 4096-point) with Hann windowing
 * and sub-bin linear interpolation for high-resolution 96/128 logarithmic frequency bands.
 */
class FFTProcessor(val fftSize: Int = 4096) {
  init {
    require(fftSize > 0 && (fftSize and (fftSize - 1)) == 0) { "fftSize must be a power of 2" }
  }

  private val real = FloatArray(fftSize)
  private val imag = FloatArray(fftSize)
  private val hannWindow = FloatArray(fftSize) { i ->
    (0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1)))).toFloat()
  }
  private val bitReversed = IntArray(fftSize)
  private val cosTable = FloatArray(fftSize / 2)
  private val sinTable = FloatArray(fftSize / 2)
  private val magnitudes = FloatArray(fftSize / 2)
  private val prevMagnitudes = FloatArray(fftSize / 2)

  init {
    val logN = Integer.numberOfTrailingZeros(fftSize)
    for (i in 0 until fftSize) {
      var rev = 0
      var v = i
      for (b in 0 until logN) {
        rev = (rev shl 1) or (v and 1)
        v = v ushr 1
      }
      bitReversed[i] = rev
    }
    for (i in 0 until fftSize / 2) {
      val angle = -2.0 * PI * i / fftSize
      cosTable[i] = cos(angle).toFloat()
      sinTable[i] = sin(angle).toFloat()
    }
  }

  /**
   * Computes 4096-point FFT magnitudes on [monoInput] and fills [outSpectrum96] (96 bands),
   * [outSpectrum128] (128 bands), smoothed [outWave128] (128 continuous path bands), and [outEnergies6].
   */
  fun analyzeHighRes(
    monoInput: FloatArray,
    sampleRate: Int,
    lowFreqHz: Int,
    highFreqHz: Int,
    logarithmic: Boolean,
    outSpectrum96: FloatArray,
    outSpectrum128: FloatArray,
    outWave128: FloatArray,
    outEnergies6: FloatArray
  ) {
    val halfN = fftSize / 2
    val flux = runFftMagnitudes(monoInput)

    val nyquist = (sampleRate / 2f).coerceAtLeast(1000f)
    val fMin = lowFreqHz.toFloat().coerceIn(20f, nyquist * 0.2f)
    val fMax = highFreqHz.toFloat().coerceIn(fMin + 200f, nyquist)
    val logRatio = ln((fMax / fMin).toDouble())

    fillBands(outSpectrum96, fMin, fMax, logRatio, nyquist, halfN, logarithmic)
    fillBands(outSpectrum128, fMin, fMax, logRatio, nyquist, halfN, logarithmic)

    // Smooth continuous curve for ribbon / spline / laser path visualizers
    val lastIdx = (outWave128.size - 1).coerceAtLeast(0)
    for (i in outWave128.indices) {
      val prev = outSpectrum128[(i - 1).coerceAtLeast(0)]
      val cur = outSpectrum128[i]
      val next = outSpectrum128[(i + 1).coerceAtMost(lastIdx)]
      outWave128[i] = (prev * 0.20f + cur * 0.60f + next * 0.20f).coerceIn(0f, 1f)
    }

    fillEnergies6(nyquist, halfN, flux, outEnergies6)
  }

  /**
   * Legacy signature retained for callers/tests expecting 64/36 outputs alongside 4096-pt FFT.
   */
  fun analyze(
    monoInput: FloatArray,
    sampleRate: Int,
    lowFreqHz: Int,
    highFreqHz: Int,
    logarithmic: Boolean,
    outSpectrum64: FloatArray,
    outWave36: FloatArray,
    outEnergies6: FloatArray
  ) {
    val halfN = fftSize / 2
    val flux = runFftMagnitudes(monoInput)

    val nyquist = (sampleRate / 2f).coerceAtLeast(1000f)
    val fMin = lowFreqHz.toFloat().coerceIn(20f, nyquist * 0.2f)
    val fMax = highFreqHz.toFloat().coerceIn(fMin + 200f, nyquist)
    val logRatio = ln((fMax / fMin).toDouble())

    fillBands(outSpectrum64, fMin, fMax, logRatio, nyquist, halfN, logarithmic)
    for (w in outWave36.indices) {
      val idx = ((w.toFloat() / outWave36.size) * outSpectrum64.size).toInt().coerceIn(0, outSpectrum64.size - 1)
      outWave36[w] = outSpectrum64[idx]
    }
    fillEnergies6(nyquist, halfN, flux, outEnergies6)
  }

  private fun runFftMagnitudes(monoInput: FloatArray): Float {
    val n = min(monoInput.size, fftSize)
    for (i in 0 until fftSize) {
      val sample = if (i < n) monoInput[i] * hannWindow[i] else 0f
      val dst = bitReversed[i]
      real[dst] = sample
      imag[dst] = 0f
    }

    var halfSize = 1
    while (halfSize < fftSize) {
      val step = halfSize shl 1
      val tableStep = fftSize / step
      var k = 0
      var j = 0
      while (j < halfSize) {
        val c = cosTable[k]
        val s = sinTable[k]
        var i = j
        while (i < fftSize) {
          val pair = i + halfSize
          val tr = c * real[pair] - s * imag[pair]
          val ti = s * real[pair] + c * imag[pair]
          real[pair] = real[i] - tr
          imag[pair] = imag[i] - ti
          real[i] += tr
          imag[i] += ti
          i += step
        }
        j++
        k += tableStep
      }
      halfSize = step
    }

    val scale = 2.0f / fftSize
    var flux = 0f
    val halfN = fftSize / 2
    for (i in 0 until halfN) {
      val mag = sqrt(real[i] * real[i] + imag[i] * imag[i]) * scale
      val dbNorm = ((20f * log10(mag + 1e-6f) + 64f) / 64f).coerceIn(0f, 1f)
      val diff = dbNorm - prevMagnitudes[i]
      if (diff > 0f) flux += diff
      prevMagnitudes[i] = dbNorm
      magnitudes[i] = dbNorm
    }
    return flux
  }

  private fun fillBands(
    outBands: FloatArray,
    fMin: Float,
    fMax: Float,
    logRatio: Double,
    nyquist: Float,
    halfN: Int,
    logarithmic: Boolean
  ) {
    val count = outBands.size.coerceAtLeast(1)
    for (b in 0 until count) {
      val t0 = b.toFloat() / count
      val t1 = (b + 1).toFloat() / count
      val tMid = (b + 0.5f) / count
      val freq0 = if (logarithmic) (fMin * exp(logRatio * t0)).toFloat() else fMin + (fMax - fMin) * t0
      val freq1 = if (logarithmic) (fMin * exp(logRatio * t1)).toFloat() else fMin + (fMax - fMin) * t1
      val freqMid = if (logarithmic) (fMin * exp(logRatio * tMid)).toFloat() else fMin + (fMax - fMin) * tMid

      val fBin0 = (freq0 / nyquist) * (halfN - 1)
      val fBin1 = (freq1 / nyquist) * (halfN - 1)
      val fBinMid = (freqMid / nyquist) * (halfN - 1)

      val bin0 = fBin0.toInt().coerceIn(1, halfN - 1)
      val bin1 = fBin1.toInt().coerceIn(bin0, halfN - 1)

      if (bin1 == bin0) {
        // Sub-bin linear interpolation prevents staircase plateaus across low logarithmic bands
        val lo = fBinMid.toInt().coerceIn(1, (halfN - 2).coerceAtLeast(1))
        val hi = (lo + 1).coerceAtMost(halfN - 1)
        val frac = (fBinMid - lo).coerceIn(0f, 1f)
        outBands[b] = (magnitudes[lo] * (1f - frac) + magnitudes[hi] * frac).coerceIn(0f, 1f)
      } else {
        var peak = 0f
        var sum = 0f
        for (bin in bin0..bin1) {
          val v = magnitudes[bin]
          if (v > peak) peak = v
          sum += v
        }
        val avg = sum / (bin1 - bin0 + 1)
        outBands[b] = (peak * 0.62f + avg * 0.38f).coerceIn(0f, 1f)
      }
    }
  }

  private fun fillEnergies6(nyquist: Float, halfN: Int, flux: Float, outEnergies6: FloatArray) {
    // Sub (20-65), Bass (65-250), LowMid (250-1k), HighMid (1k-6k), Treble (6k-Nyquist), Flux
    outEnergies6[0] = bandMean(20f, 65f, nyquist, halfN)
    outEnergies6[1] = bandMean(65f, 250f, nyquist, halfN)
    outEnergies6[2] = bandMean(250f, 1000f, nyquist, halfN)
    outEnergies6[3] = bandMean(1000f, 6000f, nyquist, halfN)
    outEnergies6[4] = bandMean(6000f, nyquist, nyquist, halfN)
    // Scale flux by fftSize ratio so transient detection remains calibrated at 4096 bins
    outEnergies6[5] = (flux / (12f * (fftSize / 2048f))).coerceIn(0f, 1f)
  }

  private fun bandMean(f0: Float, f1: Float, nyquist: Float, halfN: Int): Float {
    val b0 = ((f0 / nyquist) * (halfN - 1)).toInt().coerceIn(1, halfN - 1)
    val b1 = ((f1 / nyquist) * (halfN - 1)).toInt().coerceIn(b0, halfN - 1)
    var sum = 0f
    for (b in b0..b1) sum += magnitudes[b]
    return (sum / (b1 - b0 + 1)).coerceIn(0f, 1f)
  }
}
