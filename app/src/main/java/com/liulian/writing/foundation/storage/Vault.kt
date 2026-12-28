package com.liulian.writing

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

// 不同用途的模型和扩展各自保存凭据以免相互覆盖
internal class Vault(app: android.content.Context, images: Boolean = false, extensions: Boolean = false, search: Boolean = false) {
    private val prefs =
        app.getSharedPreferences(
            when {
                search -> "search-service"
                extensions -> "extensions"
                images -> "image-model"
                else -> "models"
            },
            0,
        )
    private val alias =
        when {
            search -> "novel.search.v1"
            extensions -> "novel.extensions.v1"
            images -> "novel.image.v1"
            else -> "novel.model.v1"
        }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let {
            return it
        }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    fun save(r: ModelBook) = store(r.encode())

    fun load(): ModelBook = read()?.let { ModelBook.decode(it) } ?: ModelBook()

    fun clear() = check(prefs.edit().remove("route").commit())

    fun store(json: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = json.toByteArray()
        val encrypted = Base64.encodeToString(cipher.iv + cipher.doFinal(bytes), Base64.NO_WRAP)
        check(prefs.edit().putString("route", encrypted).commit())
    }

    fun read(): JSONObject? {
        val bytes = Base64.decode(prefs.getString("route", null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
    }
}
