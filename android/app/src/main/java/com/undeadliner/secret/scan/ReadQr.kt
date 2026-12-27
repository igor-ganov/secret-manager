package com.undeadliner.secret.scan

import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

private fun read(source: LuminanceSource): String? = try {
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
} catch (_: ReaderException) {
    null
}

/** The text of the QR code in a grey picture, or `null`. A terminal may draw it light on dark, so both are tried. */
fun readQr(grey: ByteArray, stride: Int, width: Int, height: Int): String? {
    val source = PlanarYUVLuminanceSource(grey, stride, height, 0, 0, width, height, false)
    return read(source) ?: read(source.invert())
}
