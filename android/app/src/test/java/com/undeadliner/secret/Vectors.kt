package com.undeadliner.secret

import com.undeadliner.secret.crypto.DevicePair
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.vault.RemoteVault
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.KeyAgreement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** What the TypeScript made; see scripts/android/build-vectors.ts. */
object Vectors {
    val all: JsonObject = Json.parseToJsonElement(
        checkNotNull(javaClass.getResource("/vectors.json")).readText(),
    ).jsonObject

    val vaultId: String = all.text("vaultId")
    val vaultKeyBytes: ByteArray = all.bytes("vaultKey")
    val before: RemoteVault = Json.decodeFromJsonElement(all.part("before"))
    val remote: RemoteVault = Json.decodeFromJsonElement(all.part("remote"))
    val device: JsonObject = all.part("device")
    val pairing: JsonObject = all.part("pairing")
    val recovery: JsonObject = all.part("recovery")
    val approval: JsonObject = all.part("approval")

    fun vaultKey(): VaultKey = VaultKey(vaultKeyBytes)
}

val EMPTY: JsonPrimitive = JsonPrimitive("")

fun JsonObject.part(name: String): JsonObject = getValue(name).jsonObject
fun JsonObject.list(name: String): JsonArray = getValue(name).jsonArray
fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content
fun JsonObject.number(name: String): Long = getValue(name).jsonPrimitive.long
fun JsonObject.bytes(name: String): ByteArray = checkNotNull(fromBase64url(text(name)))
fun JsonElement.bytes(name: String): ByteArray = jsonObject.bytes(name)

/** The phone's key without a Keystore. */
class SoftwarePair(override val publicKey: ByteArray, private val privateKey: PrivateKey) : DevicePair {
    override fun agree(theirs: PublicKey): ByteArray = KeyAgreement.getInstance("ECDH").run {
        init(privateKey)
        doPhase(theirs, true)
        generateSecret()
    }
}

fun vectorPair(): SoftwarePair = SoftwarePair(
    Vectors.device.bytes("publicKey"),
    KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Vectors.device.bytes("privateKey"))),
)

fun ByteArray.withFlippedBit(at: Int): ByteArray = copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
