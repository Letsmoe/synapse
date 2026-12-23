@file:OptIn(ExperimentalForeignApi::class)

package com.letsmoe.synapse.audio

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioFile
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPCMFormatFloat32
import platform.Foundation.NSError
import platform.Foundation.NSURL

private const val READ_CHUNK_FRAMES = 1 shl 16

actual suspend fun decodeTrack(source: TrackSource): DecodedTrack {
    return withContext(Dispatchers.IO) {
        decodeWithScopedAccess(source.fileUrl, this)
    }
}

private fun decodeWithScopedAccess(fileUrl: NSURL, scope: CoroutineScope): DecodedTrack {
    val hasScopedAccess = fileUrl.startAccessingSecurityScopedResource()
    try {
        return readAllFrames(openAudioFile(fileUrl), scope)
    } finally {
        if (hasScopedAccess) {
            fileUrl.stopAccessingSecurityScopedResource()
        }
    }
}

private fun openAudioFile(fileUrl: NSURL): AVAudioFile {
    return memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val file = AVAudioFile(
            forReading = fileUrl,
            commonFormat = AVAudioPCMFormatFloat32,
            interleaved = false,
            error = error.ptr,
        )
        throwIfFailed(error.value)
        file
    }
}

/** Reads in chunks so the decoded audio exists once, as the interleaved result. */
private fun readAllFrames(file: AVAudioFile, scope: CoroutineScope): DecodedTrack {
    val format = file.processingFormat
    val channelCount = format.channelCount.toInt()
    val totalFrames = file.length.toInt()
    val samples = FloatArray(totalFrames * channelCount)
    val chunk = AVAudioPCMBuffer(pCMFormat = format, frameCapacity = READ_CHUNK_FRAMES.toUInt())

    var decodedFrames = 0
    while (decodedFrames < totalFrames) {
        scope.ensureActive()
        val chunkFrames = readChunk(file, chunk)
        if (chunkFrames == 0) {
            break
        }
        copyChunkInterleaved(chunk, chunkFrames, channelCount, samples, decodedFrames)
        decodedFrames += chunkFrames
    }

    return DecodedTrack(samples, channelCount, format.sampleRate.toInt(), decodedFrames)
}

private fun readChunk(file: AVAudioFile, chunk: AVAudioPCMBuffer): Int {
    memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        file.readIntoBuffer(chunk, frameCount = READ_CHUNK_FRAMES.toUInt(), error = error.ptr)
        throwIfFailed(error.value)
    }
    return chunk.frameLength.toInt()
}

private fun copyChunkInterleaved(
    chunk: AVAudioPCMBuffer,
    chunkFrames: Int,
    channelCount: Int,
    destination: FloatArray,
    firstFrame: Int,
) {
    val channelPointers = chunk.floatChannelData!!

    for (channelIndex in 0 until channelCount) {
        val channelSamples = channelPointers[channelIndex]!!
        for (frameIndex in 0 until chunkFrames) {
            destination[(firstFrame + frameIndex) * channelCount + channelIndex] = channelSamples[frameIndex]
        }
    }
}

private fun throwIfFailed(error: NSError?) {
    if (error != null) {
        throw IllegalStateException(error.localizedDescription)
    }
}
