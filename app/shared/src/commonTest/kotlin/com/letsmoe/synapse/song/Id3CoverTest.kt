package com.letsmoe.synapse.song

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val IMAGE = byteArrayOf(0x42, 0x13, 0x37, 0x7F, 0x01)

private fun synchsafe(value: Int): ByteArray {
    return byteArrayOf((value shr 21 and 0x7F).toByte(), (value shr 14 and 0x7F).toByte(), (value shr 7 and 0x7F).toByte(), (value and 0x7F).toByte())
}

private fun bigEndian(value: Int): ByteArray {
    return byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte())
}

private fun frame(id: String, body: ByteArray, version: Int): ByteArray {
    val size = if (version == 4) synchsafe(body.size) else bigEndian(body.size)
    return id.encodeToByteArray() + size + byteArrayOf(0, 0) + body
}

private fun pictureBody(encoding: Int, description: ByteArray, terminator: ByteArray): ByteArray {
    val mime = "image/jpeg".encodeToByteArray() + byteArrayOf(0)
    return byteArrayOf(encoding.toByte()) + mime + byteArrayOf(3) + description + terminator + IMAGE
}

private fun tag(version: Int, vararg frames: ByteArray): ByteArray {
    val body = frames.fold(ByteArray(0)) { all, next -> all + next }
    return "ID3".encodeToByteArray() + byteArrayOf(version.toByte(), 0, 0) + synchsafe(body.size) + body
}

class Id3CoverTest {
    @Test
    fun readsTheCoverOfAnId3v23Tag() {
        val bytes = tag(3, frame("APIC", pictureBody(0, ByteArray(0), byteArrayOf(0)), 3))

        assertContentEquals(IMAGE, extractId3Cover(bytes))
    }

    @Test
    fun readsTheCoverOfAnId3v24TagAfterOtherFrames() {
        val title = frame("TIT2", byteArrayOf(0, 'x'.code.toByte()), 4)
        val bytes = tag(4, title, frame("APIC", pictureBody(0, "front".encodeToByteArray(), byteArrayOf(0)), 4))

        assertContentEquals(IMAGE, extractId3Cover(bytes))
    }

    @Test
    fun skipsATwoByteTerminatedUtf16Description() {
        val description = byteArrayOf('a'.code.toByte(), 0)
        val bytes = tag(3, frame("APIC", pictureBody(1, description, byteArrayOf(0, 0)), 3))

        assertContentEquals(IMAGE, extractId3Cover(bytes))
    }

    @Test
    fun returnsNullWithoutAPictureFrame() {
        val bytes = tag(3, frame("TIT2", byteArrayOf(0, 'x'.code.toByte()), 3))

        assertNull(extractId3Cover(bytes))
    }

    @Test
    fun returnsNullForFilesWithoutAnId3Tag() {
        assertNull(extractId3Cover(ByteArray(64)))
        assertNull(extractId3Cover(ByteArray(3)))
    }

    @Test
    fun returnsNullWhenTheTagIsCutOffInsideThePicture() {
        val bytes = tag(3, frame("APIC", pictureBody(0, ByteArray(0), byteArrayOf(0)), 3))

        assertNull(extractId3Cover(bytes.copyOf(bytes.size - IMAGE.size - 3)))
    }

    @Test
    fun tagLengthCoversHeaderAndBody() {
        val bytes = tag(3, ByteArray(300))

        assertEquals(310, id3TagLength(bytes.copyOf(10)))
        assertEquals(0, id3TagLength(ByteArray(10)))
        assertEquals(0, id3TagLength(ByteArray(4)))
    }

    @Test
    fun implausiblyLargeTagsAreNotRead() {
        val header = "ID3".encodeToByteArray() + byteArrayOf(3, 0, 0) + synchsafe(100 * 1024 * 1024)

        assertEquals(0, id3TagLength(header))
    }
}
