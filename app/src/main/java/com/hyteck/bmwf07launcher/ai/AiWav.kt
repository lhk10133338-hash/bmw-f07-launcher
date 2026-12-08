package com.hyteck.bmwf07launcher.ai

/**
 * v5.29 (2026-12-08) — the WAV container Gemini's `inline_data` wants.
 *
 * The recorder hands over raw 16-bit little-endian mono PCM; Gemini accepts `audio/wav` (and
 * `audio/l16`), and a 44-byte RIFF header is all that stands between the two. Building it here as a
 * pure function means the header can be checked byte by byte in a test instead of by sending audio
 * to Google and wondering why it answered with a silence complaint.
 */
object AiWav {

    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val BITS = 16

    /** Bytes of the fixed header this writer produces. */
    const val HEADER_BYTES = 44

    /**
     * A complete `audio/wav` file: RIFF/WAVE, PCM (format 1), one channel, 16 kHz, 16 bit.
     *
     * `dataSize` is the length of the PCM payload, so chunk sizes follow from it; odd payload
     * lengths are legal in RIFF and are left as they are (no pad byte), because the encoder writes
     * whole 16-bit samples and Gemini reads the declared size.
     */
    fun wrap(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val header = header(pcm.size, sampleRate)
        val out = ByteArray(header.size + pcm.size)
        System.arraycopy(header, 0, out, 0, header.size)
        System.arraycopy(pcm, 0, out, header.size, pcm.size)
        return out
    }

    /** The 44-byte canonical PCM header for a payload of [dataSize] bytes. */
    fun header(dataSize: Int, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val blockAlign = CHANNELS * BITS / 8
        val byteRate = sampleRate * blockAlign
        val out = ByteArray(HEADER_BYTES)
        putAscii(out, 0, "RIFF")
        putInt(out, 4, 36 + dataSize)          // RIFF chunk size = 36 + data
        putAscii(out, 8, "WAVE")
        putAscii(out, 12, "fmt ")
        putInt(out, 16, 16)                     // fmt chunk size
        putShort(out, 20, 1)                    // PCM
        putShort(out, 22, CHANNELS)
        putInt(out, 24, sampleRate)
        putInt(out, 28, byteRate)
        putShort(out, 32, blockAlign)
        putShort(out, 34, BITS)
        putAscii(out, 36, "data")
        putInt(out, 40, dataSize)
        return out
    }

    /**
     * 16-bit little-endian PCM from the `ShortArray` an `AudioRecord.read` fills.
     *
     * Written straight into the destination at [offset] so a frame read in the recording loop does
     * not allocate a second array per 20 ms.
     */
    fun toPcm16le(samples: ShortArray, count: Int, out: ByteArray, offset: Int): Int {
        var at = offset
        val n = count.coerceAtMost(samples.size).coerceAtMost((out.size - offset) / 2)
        for (i in 0 until n) {
            val v = samples[i].toInt()
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = ((v shr 8) and 0xFF).toByte()
            at += 2
        }
        return at - offset
    }

    /** Root-mean-square of the first [count] samples, as the VAD's one input. */
    fun rms(samples: ShortArray, count: Int): Double {
        val n = count.coerceAtMost(samples.size)
        if (n <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until n) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return kotlin.math.sqrt(sum / n)
    }

    /** Milliseconds of audio in a PCM16 mono payload. */
    fun durationMs(pcmBytes: Int, sampleRate: Int = SAMPLE_RATE): Int =
        pcmBytes / (CHANNELS * BITS / 8) * 1000 / sampleRate

    private fun putAscii(out: ByteArray, at: Int, text: String) {
        for (i in text.indices) out[at + i] = text[i].code.toByte()
    }

    private fun putInt(out: ByteArray, at: Int, value: Int) {
        out[at] = (value and 0xFF).toByte()
        out[at + 1] = ((value shr 8) and 0xFF).toByte()
        out[at + 2] = ((value shr 16) and 0xFF).toByte()
        out[at + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun putShort(out: ByteArray, at: Int, value: Int) {
        out[at] = (value and 0xFF).toByte()
        out[at + 1] = ((value shr 8) and 0xFF).toByte()
    }
}
