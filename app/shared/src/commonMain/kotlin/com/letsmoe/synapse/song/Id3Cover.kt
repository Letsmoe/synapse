package com.letsmoe.synapse.song

private const val ID3_HEADER_SIZE = 10
private const val FRAME_HEADER_SIZE = 10
private const val SYNCHSAFE_MASK = 0x7F
private const val BYTE_MASK = 0xFF
private const val ID3_VERSION_4 = 4

/** Tags larger than this are treated as damaged rather than read into memory. */
private const val MAX_TAG_BYTES = 16 * 1024 * 1024

private const val UTF16_ENCODING = 1
private const val UTF16_BE_ENCODING = 2

/** Bytes to read from the start of a file to get its whole ID3v2 tag, or 0 when [header] does not start one. */
fun id3TagLength(header: ByteArray): Int {
    if (!startsWithId3(header)) {
        return 0
    }
    val length = ID3_HEADER_SIZE + synchsafeInt(header, 6)
    if (length > MAX_TAG_BYTES) {
        return 0
    }
    return length
}

/**
 * Extracts the front cover image bytes from an ID3v2.3/2.4 tag. [tag] starts at
 * the file's first byte and holds at least the whole tag.
 */
fun extractId3Cover(tag: ByteArray): ByteArray? {
    if (!startsWithId3(tag)) {
        return null
    }
    val version = tag[3].toInt()
    val tagSize = synchsafeInt(tag, 6)
    val tagEnd = minOf(ID3_HEADER_SIZE + tagSize, tag.size)
    var framePosition = ID3_HEADER_SIZE

    while (framePosition + FRAME_HEADER_SIZE < tagEnd) {
        val frameSize = frameSizeAt(tag, framePosition, version)
        if (frameSize <= 0 || frameSize > tagSize) {
            return null
        }
        if (isPictureFrame(tag, framePosition)) {
            return pictureBytes(tag, framePosition, minOf(framePosition + FRAME_HEADER_SIZE + frameSize, tagEnd))
        }
        framePosition += FRAME_HEADER_SIZE + frameSize
    }
    return null
}

private fun startsWithId3(bytes: ByteArray): Boolean {
    if (bytes.size < ID3_HEADER_SIZE) {
        return false
    }
    return bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()
}

private fun synchsafeInt(bytes: ByteArray, start: Int): Int {
    var value = 0
    for (offset in 0 until 4) {
        value = (value shl 7) or (bytes[start + offset].toInt() and SYNCHSAFE_MASK)
    }
    return value
}

private fun bigEndianInt(bytes: ByteArray, start: Int): Int {
    var value = 0
    for (offset in 0 until 4) {
        value = (value shl 8) or (bytes[start + offset].toInt() and BYTE_MASK)
    }
    return value
}

private fun frameSizeAt(tag: ByteArray, framePosition: Int, version: Int): Int {
    if (version == ID3_VERSION_4) {
        return synchsafeInt(tag, framePosition + 4)
    }
    return bigEndianInt(tag, framePosition + 4)
}

private fun isPictureFrame(tag: ByteArray, framePosition: Int): Boolean {
    val frameId = tag.decodeToString(framePosition, framePosition + 4)
    return frameId == "APIC"
}

/** APIC layout: encoding, MIME (null-terminated), picture type, description (null-terminated), image data. */
private fun pictureBytes(tag: ByteArray, framePosition: Int, frameEnd: Int): ByteArray? {
    val encoding = tag[framePosition + FRAME_HEADER_SIZE].toInt()
    val pictureTypeIndex = skipTerminated(tag, framePosition + FRAME_HEADER_SIZE + 1, frameEnd, terminatorWidth = 1)
    val descriptionStart = pictureTypeIndex + 1
    val imageStart = skipTerminated(tag, descriptionStart, frameEnd, terminatorWidthFor(encoding))
    if (imageStart >= frameEnd) {
        return null
    }
    return tag.copyOfRange(imageStart, frameEnd)
}

/** Index just past the terminator that ends the string starting at [start]. */
private fun skipTerminated(bytes: ByteArray, start: Int, end: Int, terminatorWidth: Int): Int {
    var position = start
    while (position + terminatorWidth <= end) {
        if (isTerminatorAt(bytes, position, terminatorWidth)) {
            return position + terminatorWidth
        }
        position += terminatorWidth
    }
    return end
}

private fun isTerminatorAt(bytes: ByteArray, position: Int, terminatorWidth: Int): Boolean {
    for (offset in 0 until terminatorWidth) {
        if (bytes[position + offset].toInt() != 0) {
            return false
        }
    }
    return true
}

private fun terminatorWidthFor(encoding: Int): Int {
    if (encoding == UTF16_ENCODING || encoding == UTF16_BE_ENCODING) {
        return 2
    }
    return 1
}
