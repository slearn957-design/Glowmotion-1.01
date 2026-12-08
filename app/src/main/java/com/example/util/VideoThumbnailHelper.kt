package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.max

object VideoThumbnailHelper {
    // In-memory LRU cache for frame thumbnails and waveforms
    private val thumbnailCache = LruCache<String, Bitmap>(300)
    private val audioWaveformCache = LruCache<String, FloatArray>(50)

    fun clearCacheForUri(uri: Uri? = null) {
        if (uri == null) {
            thumbnailCache.evictAll()
            audioWaveformCache.evictAll()
            return
        }
        val prefix = uri.toString() + "_"
        thumbnailCache.snapshot().keys.filter { it.startsWith(prefix) }.forEach {
            thumbnailCache.remove(it)
        }
        audioWaveformCache.snapshot().keys.filter { it.startsWith(prefix) }.forEach {
            audioWaveformCache.remove(it)
        }
    }

    /**
     * Finds a software decoder for the given MIME type to avoid exhausting hardware DSP/codec resources.
     */
    private fun findSoftwareAudioDecoder(mime: String): String? {
        return try {
            val codecList = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
            for (info in codecList.codecInfos) {
                if (info.isEncoder) continue
                val name = info.name
                val isSoftware = name.startsWith("c2.android.", ignoreCase = true) ||
                                 name.startsWith("OMX.google.", ignoreCase = true)
                if (isSoftware) {
                    for (type in info.supportedTypes) {
                        if (type.equals(mime, ignoreCase = true)) {
                            return name
                        }
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Extracts thumbnail bitmaps in batch using a single MediaMetadataRetriever session.
     * Dramatically reduces CCodec component queries and prevents hardware resource exhaustion.
     */
    suspend fun getFrameThumbnailsBatch(
        context: Context,
        uri: Uri,
        timeUsList: List<Long>,
        targetHeight: Int = 90,
        bucketUs: Long = 100_000L
    ): Map<Long, Bitmap> = withContext(Dispatchers.IO) {
        val safeBucket = bucketUs.coerceAtLeast(1_000L)
        val result = mutableMapOf<Long, Bitmap>()
        val missingTimes = mutableListOf<Long>()

        for (timeUs in timeUsList) {
            val cacheKey = "${uri}_${timeUs / safeBucket}_${targetHeight}"
            val cached = thumbnailCache.get(cacheKey)
            if (cached != null) {
                result[timeUs] = cached
            } else {
                missingTimes.add(timeUs)
            }
        }

        if (missingTimes.isEmpty()) {
            return@withContext result
        }

        if (uri.scheme == "file") {
            val file = java.io.File(uri.path ?: "")
            if (!file.exists() || file.length() == 0L) {
                return@withContext result
            }
        }

        val retriever = MediaMetadataRetriever()
        val maxScaledWidth = (targetHeight * 2).coerceAtLeast(120)
        try {
            var opened = false
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                try {
                    retriever.setDataSource(uri.path)
                    opened = true
                } catch (_: Exception) { }
            }
            if (!opened) {
                try {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        retriever.setDataSource(pfd.fileDescriptor)
                        opened = true
                    }
                } catch (_: Exception) { }
            }
            if (!opened) {
                retriever.setDataSource(context, uri)
            }
            for (timeUs in missingTimes) {
                val cacheKey = "${uri}_${timeUs / safeBucket}_${targetHeight}"
                val bitmap: Bitmap? = try {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST,
                            maxScaledWidth,
                            targetHeight
                        ) ?: retriever.getScaledFrameAtTime(
                            timeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            maxScaledWidth,
                            targetHeight
                        ) ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    } ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(timeUs) ?: retriever.frameAtTime
                } catch (_: Exception) {
                    null
                }

                if (bitmap != null) {
                    val scaled = if (bitmap.height <= targetHeight) {
                        bitmap
                    } else {
                        val targetWidth = (targetHeight * bitmap.width / bitmap.height.coerceAtLeast(1)).coerceIn(60, maxScaledWidth)
                        val resized = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
                        if (resized !== bitmap) {
                            bitmap.recycle()
                        }
                        resized
                    }
                    thumbnailCache.put(cacheKey, scaled)
                    result[timeUs] = scaled
                }
            }
        } catch (_: Exception) {
            // Gracefully handle any retrieval issues
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }

        result
    }

    /**
     * Extracts a thumbnail bitmap at a specific timestamp (timeUs).
     * Falls back to general frameAtTime if specific sync frame is missing.
     */
    suspend fun getFrameThumbnail(
        context: Context,
        uri: Uri,
        timeUs: Long,
        targetHeight: Int = 90
    ): Bitmap? {
        val map = getFrameThumbnailsBatch(
            context = context,
            uri = uri,
            timeUsList = listOf(timeUs),
            targetHeight = targetHeight,
            bucketUs = 16_000L
        )
        return map[timeUs]
    }

    /**
     * Extracts exact real audio sample amplitudes directly from the audio/video file.
     * Decodes actual 16-bit PCM audio samples using MediaCodec & MediaExtractor.
     * If the file has no audio track, is missing/corrupted, or is silent, returns all zeros (flatline).
     */
    suspend fun extractAudioAmplitudes(
        context: Context,
        uri: Uri,
        durationSecs: Float
    ): FloatArray = withContext(Dispatchers.IO) {
        val totalPoints = (durationSecs * 64).toInt().coerceIn(64, 16384)
        val cacheKey = "${uri}_${totalPoints}_pcm_v4"
        audioWaveformCache.get(cacheKey)?.let { return@withContext it }

        val amplitudes = FloatArray(totalPoints)
        val extractor = MediaExtractor()
        var decoder: android.media.MediaCodec? = null

        try {
            var setOk = false
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val f = java.io.File(uri.path!!)
                if (!f.exists() || f.length() == 0L) {
                    return@withContext amplitudes
                }
                extractor.setDataSource(f.absolutePath)
                setOk = true
            }
            if (!setOk) {
                try {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        extractor.setDataSource(pfd.fileDescriptor)
                        setOk = true
                    }
                } catch (_: Exception) { }
            }
            if (!setOk) {
                extractor.setDataSource(context, uri, null)
            }
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }

            if (audioTrackIndex != -1 && audioFormat != null) {
                extractor.selectTrack(audioTrackIndex)
                val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: "audio/raw"
                val swCodecName = findSoftwareAudioDecoder(mime)
                decoder = if (swCodecName != null) {
                    try {
                        android.media.MediaCodec.createByCodecName(swCodecName)
                    } catch (_: Exception) {
                        android.media.MediaCodec.createDecoderByType(mime)
                    }
                } else {
                    android.media.MediaCodec.createDecoderByType(mime)
                }
                decoder.configure(audioFormat, null, null, 0)
                decoder.start()

                val info = android.media.MediaCodec.BufferInfo()
                var isEOS = false
                val totalDurationUs = (durationSecs * 1_000_000L).toLong().coerceAtLeast(1L)

                val pointSums = DoubleArray(totalPoints)
                val pointCounts = IntArray(totalPoints)

                var loops = 0
                val maxLoops = (durationSecs * 600f).toInt().coerceIn(4000, 60000)

                while (!isEOS && loops < maxLoops) {
                    loops++
                    val inIndex = decoder.dequeueInputBuffer(5_000L)
                    if (inIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inIndex)
                        if (inputBuffer != null) {
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIndex, 0, 0, 0L, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                isEOS = true
                            } else {
                                decoder.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    var outIndex = decoder.dequeueOutputBuffer(info, 5_000L)
                    while (outIndex >= 0) {
                        val outBuffer = decoder.getOutputBuffer(outIndex)
                        if (outBuffer != null && info.size > 0) {
                            val timeUs = info.presentationTimeUs
                            val pointIdx = ((timeUs.toFloat() / totalDurationUs.toFloat()) * totalPoints).toInt()
                            if (pointIdx in 0 until totalPoints) {
                                outBuffer.position(info.offset)
                                outBuffer.order(java.nio.ByteOrder.LITTLE_ENDIAN)
                                val shortBuffer = outBuffer.asShortBuffer()
                                while (shortBuffer.hasRemaining()) {
                                    val sample = shortBuffer.get().toDouble()
                                    pointSums[pointIdx] += sample * sample
                                    pointCounts[pointIdx]++
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        outIndex = decoder.dequeueOutputBuffer(info, 0L)
                    }
                }

                // Compute true RMS per point against 16-bit PCM max (32767.0)
                for (p in 0 until totalPoints) {
                    if (pointCounts[p] > 0) {
                        val rms = Math.sqrt(pointSums[p] / pointCounts[p]) / 32767.0
                        // Silence gate: anything below -46dB (0.005 RMS) is genuine silence -> 0f
                        if (rms < 0.006) {
                            amplitudes[p] = 0f
                        } else {
                            // Perceptual dynamic curve (maps speech/music naturally to [0.05, 1.0])
                            amplitudes[p] = ((rms * 3.2f).toFloat()).coerceIn(0f, 1f)
                        }
                    } else {
                        amplitudes[p] = 0f
                    }
                }
            } else {
                // No audio track found in this video/media -> genuine 0 volume (flatline)
                for (p in 0 until totalPoints) {
                    amplitudes[p] = 0f
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            // On failure, keep zeros (flatline)
            for (p in 0 until totalPoints) {
                amplitudes[p] = 0f
            }
        } finally {
            try { decoder?.stop(); decoder?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }

        audioWaveformCache.put(cacheKey, amplitudes)
        amplitudes
    }
}
