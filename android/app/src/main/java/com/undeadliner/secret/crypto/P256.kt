package com.undeadliner.secret.crypto

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec

const val CURVE: String = "secp256r1"
const val PUBLIC_KEY_BYTES: Int = 65
private const val COORDINATE_BYTES = 32
private const val UNCOMPRESSED: Byte = 4

private val curve: ECParameterSpec =
    AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec(CURVE)) }.getParameterSpec(ECParameterSpec::class.java)

private val prime: BigInteger = (curve.curve.field as ECFieldFp).p

/** Checked here, because not every provider does, and a point off the curve gives the private key away bit by bit. */
private fun isOnCurve(x: BigInteger, y: BigInteger): Boolean =
    x < prime && y < prime &&
        (y * y - (x * x * x + curve.curve.a * x + curve.curve.b)).mod(prime) == BigInteger.ZERO

private fun coordinate(raw: ByteArray, from: Int): BigInteger = BigInteger(1, raw.copyOfRange(from, from + COORDINATE_BYTES))

private fun fixed(number: BigInteger): ByteArray =
    number.toByteArray().let { ByteArray(maxOf(0, COORDINATE_BYTES - it.size)) + it.takeLast(COORDINATE_BYTES) }

/** `null` when the bytes are not an uncompressed point of the curve. */
fun publicKeyOf(raw: ByteArray): PublicKey? {
    if (raw.size != PUBLIC_KEY_BYTES || raw[0] != UNCOMPRESSED) {
        return null
    }
    val x = coordinate(raw, 1)
    val y = coordinate(raw, 1 + COORDINATE_BYTES)
    return if (isOnCurve(x, y)) KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve)) else null
}

fun pointOf(key: PublicKey): ByteArray =
    (key as ECPublicKey).w.let { byteArrayOf(UNCOMPRESSED) + fixed(it.affineX) + fixed(it.affineY) }

fun oneTimePair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(CURVE)) }.generateKeyPair()
