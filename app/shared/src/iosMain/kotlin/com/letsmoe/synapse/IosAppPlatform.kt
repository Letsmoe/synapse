package com.letsmoe.synapse

import androidx.compose.runtime.Composable
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSFileHandle
import platform.posix.memcpy
import androidx.compose.runtime.remember
import com.letsmoe.synapse.audio.TrackSource
import com.letsmoe.synapse.audio.UserDefaultsSettingsStorage
import com.letsmoe.synapse.game.SettingsStorage
import com.letsmoe.synapse.song.extractId3Cover
import com.letsmoe.synapse.song.id3TagLength
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeAudio
import platform.darwin.NSObject

private const val ID3_HEADER_SIZE = 10

class IosAppPlatform : AppPlatform {
    override val settingsStorage: SettingsStorage = UserDefaultsSettingsStorage()

    @Composable
    override fun rememberTrackPicker(onPicked: (PickedTrack) -> Unit): () -> Unit {
        // UIKit keeps only a weak reference to the delegate.
        val delegate = remember { TrackPickerDelegate() }
        delegate.onPicked = onPicked
        return { presentPicker(delegate) }
    }

    @OptIn(ExperimentalForeignApi::class)
    override suspend fun readCoverArt(source: TrackSource): ByteArray? {
        return withContext(Dispatchers.IO) { readId3Cover(source.fileUrl) }
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun readId3Cover(fileUrl: NSURL): ByteArray? {
        val handle = NSFileHandle.fileHandleForReadingFromURL(fileUrl, error = null)
        if (handle == null) {
            return null
        }
        try {
            val header = handle.readDataOfLength(ID3_HEADER_SIZE.toULong()).toByteArray()
            val tagLength = id3TagLength(header)
            if (tagLength == 0) {
                return null
            }
            val tailLength = (tagLength - ID3_HEADER_SIZE).toULong()
            return extractId3Cover(header + handle.readDataOfLength(tailLength).toByteArray())
        } finally {
            handle.closeFile()
        }
    }

    private fun presentPicker(delegate: TrackPickerDelegate) {
        // asCopy places the file in the app sandbox, so no security-scoped access is needed.
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeAudio), asCopy = true)
        picker.delegate = delegate
        val rootController = UIApplication.sharedApplication.keyWindow?.rootViewController
        rootController?.presentViewController(picker, animated = true, completion = null)
    }
}

private class TrackPickerDelegate : NSObject(), UIDocumentPickerDelegateProtocol {
    var onPicked: (PickedTrack) -> Unit = {}

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        val fileUrl = didPickDocumentsAtURLs.firstOrNull() as? NSURL
        if (fileUrl == null) {
            return
        }
        onPicked(PickedTrack(TrackSource(fileUrl), displayNameOf(fileUrl)))
    }

    private fun displayNameOf(fileUrl: NSURL): String {
        val fileName = fileUrl.lastPathComponent
        if (fileName == null) {
            return "Track"
        }
        return fileName.substringBeforeLast('.')
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val result = ByteArray(length.toInt())
    if (result.isEmpty()) {
        return result
    }
    result.usePinned { pinned -> memcpy(pinned.addressOf(0), bytes, length) }
    return result
}
