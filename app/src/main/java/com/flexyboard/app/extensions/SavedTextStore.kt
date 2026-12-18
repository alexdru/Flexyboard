package com.flexyboard.app.extensions

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** All calls run on IO. Each transaction reads the latest committed file under a process-wide lock. */
internal class SavedTextStore(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    val directory = context.noBackupFilesDir
    private val clipboard = EncryptedFile(directory, "clipboard-v1")
    private val snippets = EncryptedFile(directory, "snippets-v1")

    fun history(
        admitted: () -> Boolean = { true },
        change: (ClipHistory) -> ClipHistory = { it }
    ): ClipHistory = clipboard.edit(admitted) { stored ->
        val original = stored?.let(::decodeHistory) ?: ClipHistory()
        val time = now()
        val next = change(original.cleaned(time)).cleaned(time)
        next to if (next != original) encodeHistory(next) else null
    }

    fun snippets(change: (List<Snippet>) -> List<Snippet> = { it }): List<Snippet> = snippets.edit({ true }) { stored ->
        val original = stored?.getJSONArray("rows")?.objects()?.map {
            Snippet(it.getString("id"), it.getString("title"), it.getString("text"),
                SnippetKind.valueOf(it.getString("kind")), it.getBoolean("favorite"), it.getLong("modified"))
        }.orEmpty()
        val next = change(original)
        if (next.size > MAX_SNIPPETS || next.any { it.title.length !in 1..80 || !validSavedText(it.text) })
            throw IOException("Saved text limit exceeded")
        next to if (next == original) null else JSONObject().put("rows", JSONArray(next.map {
            JSONObject().put("id", it.id).put("title", it.title).put("text", it.text)
                .put("kind", it.kind.name).put("favorite", it.favorite).put("modified", it.modified)
        }))
    }

    private fun decodeHistory(json: JSONObject) = ClipHistory(
        json.getBoolean("enabled"), json.getInt("limit"), ClipRetention.valueOf(json.getString("retention")),
        json.optBoolean("deduplicate", true),
        json.getJSONArray("rows").objects().map {
            SavedClip(it.getString("id"), it.getString("text"), it.getLong("created"),
                it.getLong("copied"), it.getBoolean("pinned"))
        }
    )

    private fun encodeHistory(history: ClipHistory) = JSONObject()
        .put("enabled", history.enabled).put("limit", history.limit).put("retention", history.retention.name)
        .put("deduplicate", history.deduplicate)
        .put("rows", JSONArray(history.clips.map {
            JSONObject().put("id", it.id).put("text", it.text).put("created", it.created)
                .put("copied", it.copied).put("pinned", it.pinned)
        }))

    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

    private class EncryptedFile(directory: File, name: String) {
        private val alias = "com.flexyboard.app.$name"
        private val file = AtomicFile(File(directory, "$name.enc"))
        private val lock = File(directory, "$name.lock")

        fun <T> edit(admitted: () -> Boolean, change: (JSONObject?) -> Pair<T, JSONObject?>): T =
            synchronized(processLock) {
                try {
                    RandomAccessFile(lock, "rw").use { handle ->
                        handle.channel.lock().use {
                            val (result, update) = change(read())
                            if (update != null && admitted()) write(update, admitted)
                            result
                        }
                    }
                } catch (_: GeneralSecurityException) {
                    throw IOException("Saved text encryption failed")
                } catch (_: JSONException) {
                    throw IOException("Saved text file is invalid")
                } catch (_: IllegalArgumentException) {
                    throw IOException("Saved text file is invalid")
                } catch (_: java.security.ProviderException) {
                    throw IOException("Saved text key is unavailable")
                }
            }

        private fun read(): JSONObject? {
            val bytes = try {
                file.openRead().use { input ->
                    val size = input.channel.size()
                    if (size > MAX_FILE_BYTES) throw IOException("Invalid saved text size")
                    input.readBytes()
                }
            } catch (missing: FileNotFoundException) {
                if (file.baseFile.exists()) throw missing
                return null
            }
            if (bytes.size !in (IV_BYTES + 16)..MAX_FILE_BYTES) throw IOException("Invalid saved text size")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            cipher.updateAAD(alias.encodeToByteArray())
            val plaintext = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
            return try { JSONObject(plaintext.decodeToString()) } finally { plaintext.fill(0) }
        }

        private fun write(json: JSONObject, admitted: () -> Boolean) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
            cipher.updateAAD(alias.encodeToByteArray())
            val plaintext = json.toString().encodeToByteArray()
            val cipherText = try { cipher.doFinal(plaintext) } finally { plaintext.fill(0) }
            if (cipher.iv.size != IV_BYTES || cipherText.size + IV_BYTES > MAX_FILE_BYTES)
                throw IOException("Invalid saved text size")
            val output = file.startWrite()
            try {
                output.write(cipher.iv)
                output.write(cipherText)
                if (admitted()) file.finishWrite(output) else file.failWrite(output)
            } catch (failure: IOException) {
                file.failWrite(output)
                throw failure
            }
        }

        private fun key(create: Boolean): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(alias, null) as? SecretKey)?.let { return it }
            if (!create) throw IOException("Saved text key is unavailable")
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
                generateKey()
            }
        }
    }

    companion object {
        private val processLock = Any()
        private const val IV_BYTES = 12
        private const val MAX_FILE_BYTES = 4 * 1024 * 1024
    }
}
