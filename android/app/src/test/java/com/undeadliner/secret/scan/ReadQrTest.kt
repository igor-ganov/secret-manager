package com.undeadliner.secret.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.undeadliner.secret.Vectors
import com.undeadliner.secret.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadQrTest {
    private val text = Vectors.pairing.text("text")
    private val size = 400
    private val stride = 416

    private fun picture(dark: Byte, light: Byte): ByteArray {
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        return ByteArray(stride * size) { at -> if (at % stride < size && code[at % stride, at / stride]) dark else light }
    }

    @Test
    fun `reads a code from a picture, also one drawn light on dark as terminals do`() {
        assertEquals(text, readQr(picture(dark = 20, light = -30), stride, size, size))
        assertEquals(text, readQr(picture(dark = -30, light = 20), stride, size, size))
    }

    @Test
    fun `finds nothing in an empty picture`() {
        assertNull(readQr(ByteArray(stride * size) { 90 }, stride, size, size))
    }
}
