package dev.czcompanion.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class Transport(val label: String) { WIFI("Wi-Fi"), USB("USB"), BLUETOOTH("Bluetooth") }

const val USB_HOST = "10.55.0.1"

data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Cardputer Zero",
    val transport: Transport = Transport.WIFI,
    val host: String = "",
    val port: Int = 22,
    val bluetoothAddress: String = "",
    val user: String = "pi",
    val password: String = "",
    val privateKey: String = "",
    val passphrase: String = "",
    val sudoPassword: String = "",
    val hostKey: String = "",
)

/** Saved devices, encrypted as a whole with a key that never leaves the Android Keystore. */
class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("devices", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("devices", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder("devices", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    fun load(): List<Profile> = runCatching {
        val data = Base64.getDecoder().decode(prefs.getString("data", null) ?: return emptyList())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        val array = JSONArray(cipher.doFinal(data, 12, data.size - 12).decodeToString())
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Profile(
                o.getString("id"), o.getString("name"), Transport.valueOf(o.getString("transport")), o.optString("host"),
                o.optInt("port", 22), o.optString("bt"), o.getString("user"), o.optString("password"), o.optString("key"),
                o.optString("passphrase"), o.optString("sudo"), o.optString("hostKey"),
            )
        }
    }.getOrDefault(emptyList())

    fun save(profiles: List<Profile>) {
        val array = JSONArray()
        profiles.forEach {
            array.put(
                JSONObject().put("id", it.id).put("name", it.name).put("transport", it.transport.name).put("host", it.host)
                    .put("port", it.port).put("bt", it.bluetoothAddress).put("user", it.user).put("password", it.password)
                    .put("key", it.privateKey).put("passphrase", it.passphrase).put("sudo", it.sudoPassword).put("hostKey", it.hostKey),
            )
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(array.toString().toByteArray())
        prefs.edit().putString("data", Base64.getEncoder().encodeToString(out)).apply()
    }
}
