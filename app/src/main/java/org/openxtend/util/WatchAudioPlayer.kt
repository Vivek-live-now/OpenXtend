package org.openxtend.util

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.openxtend.model.AudioDecodeMode

/**
 * Plays incoming watch microphone audio either live (as BLE packets arrive)
 * or by replaying a captured buffer with configurable decode format and sample rate.
 */
class WatchAudioPlayer {

    companion object {
        private const val TAG = "WatchAudioPlayer"
        private const val LIVE_MONITOR_GAIN = 4.0f
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lock = Any()

    private var liveTrack: AudioTrack? = null
    private var liveSampleRate: Int = 16000
    private val liveAdpcmDecoder = AudioUtils.ImaAdpcmDecoder()
    private val liveMsbcDecoder = MsbcDecoder()

    private var replayJob: Job? = null
    private var replayTrack: AudioTrack? = null

    fun startLiveStream(sampleRate: Int = 16000) {
        synchronized(lock) {
            stopLiveStreamLocked()
            liveAdpcmDecoder.reset()
            liveMsbcDecoder.reset()
            liveSampleRate = sampleRate
            try {
                val track = buildAudioTrack(sampleRate)
                track.play()
                liveTrack = track
                Log.i(TAG, "Live watch audio monitor started at ${sampleRate}Hz")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start live AudioTrack", e)
            }
        }
    }

    fun writeLiveChunk(
        rawChunk: ByteArray,
        sampleRate: Int,
        mode: AudioDecodeMode,
        headerSkipBytes: Int
    ) {
        val payload = if (rawChunk.size > headerSkipBytes && headerSkipBytes > 0) {
            rawChunk.copyOfRange(headerSkipBytes, rawChunk.size)
        } else if (headerSkipBytes > 0) {
            return
        } else {
            rawChunk
        }
        if (payload.isEmpty()) return

        synchronized(lock) {
            if (liveTrack == null || liveSampleRate != sampleRate) {
                startLiveStream(sampleRate)
            }
            val track = liveTrack ?: return
            try {
                val rawPcm = AudioUtils.decodeToPcm16Le(payload, mode, liveAdpcmDecoder, liveMsbcDecoder)
                val pcm = AudioUtils.applyGainPcm16Le(rawPcm, LIVE_MONITOR_GAIN)
                if (pcm.isNotEmpty() && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    val written = track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
                    if (written < 0) {
                        Log.w(TAG, "AudioTrack non-blocking write error: $written")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error writing live audio chunk", e)
            }
            Unit
        }
    }

    fun stopLiveStream() {
        synchronized(lock) {
            stopLiveStreamLocked()
        }
    }

    private fun stopLiveStreamLocked() {
        val track = liveTrack ?: return
        liveTrack = null
        try {
            track.pause()
            track.flush()
            track.stop()
            track.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing live AudioTrack", e)
        }
    }

    fun playPcm(
        pcm16Le: ByteArray,
        sampleRate: Int,
        onStateChanged: (isPlaying: Boolean) -> Unit
    ) {
        stopPlayback()
        if (pcm16Le.isEmpty()) {
            onStateChanged(false)
            return
        }

        replayJob = scope.launch {
            var track: AudioTrack? = null
            try {
                track = buildAudioTrack(sampleRate)
                synchronized(lock) {
                    replayTrack = track
                }
                onStateChanged(true)
                track.play()

                val chunkSize = 1024
                var offset = 0
                while (isActive && offset < pcm16Le.size) {
                    val toWrite = (pcm16Le.size - offset).coerceAtMost(chunkSize)
                    val written = track.write(pcm16Le, offset, toWrite, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) break
                    offset += written
                }

                // Wait briefly for trailing buffer to finish draining
                if (isActive) {
                    val tailMs = ((track.bufferSizeInFrames.toLong() * 1000L) / sampleRate).coerceIn(50L, 400L)
                    kotlinx.coroutines.delay(tailMs)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error during watch audio replay", e)
            } finally {
                synchronized(lock) {
                    if (replayTrack === track) {
                        replayTrack = null
                    }
                }
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {
                }
                onStateChanged(false)
            }
        }
    }

    fun stopPlayback() {
        replayJob?.cancel()
        replayJob = null
        synchronized(lock) {
            val track = replayTrack ?: return
            replayTrack = null
            try {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            } catch (_: Exception) {
            }
        }
    }

    fun release() {
        stopLiveStream()
        stopPlayback()
    }

    private fun buildAudioTrack(sampleRate: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(sampleRate / 5 * 2) // ~200ms minimum safety buffer

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }
}
