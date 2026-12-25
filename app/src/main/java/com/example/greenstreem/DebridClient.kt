package com.example.greenstreem

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class DebridClient(context: Context) {
    private val saved = File(context.noBackupFilesDir, "real-debrid-session")
    private val http = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    val connected: Boolean get() = saved.exists()

    suspend fun json(url: String, token: String? = null, form: Map<String, String>? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url)
            if (token != null) request.header("Authorization", "Bearer $token")
            if (form != null) {
                val body = FormBody.Builder()
                form.forEach { (name, value) -> body.add(name, value) }
                request.post(body.build())
            }
            http.newCall(request.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw ApiError(response.code)
                if (body.isBlank()) JSONObject() else JSONObject(body)
            }
        }

    suspend fun startPairing() = json("$OAUTH/device/code?client_id=$PUBLIC_ID&new_credentials=yes")

    suspend fun completePairing(pairing: JSONObject) {
        val interval = pairing.getLong("interval").coerceAtLeast(5) * 1000
        val expires = android.os.SystemClock.elapsedRealtime() + pairing.getLong("expires_in") * 1000
        val code = pairing.getString("device_code")
        while (android.os.SystemClock.elapsedRealtime() < expires) {
            delay(interval)
            if (android.os.SystemClock.elapsedRealtime() >= expires) break
            val credentials = try {
                json("$OAUTH/device/credentials?client_id=$PUBLIC_ID&code=${android.net.Uri.encode(code)}")
            } catch (e: ApiError) {
                if (e.status == 403) continue
                throw e
            }
            credentials.getString("client_id")
            credentials.getString("client_secret")
            val token = exchange(credentials, code)
            credentials.put("refresh_token", token.getString("refresh_token"))
            withContext(Dispatchers.IO) { store(credentials) }
            return
        }
        throw IllegalStateException("Pairing code expired. Start again.")
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        if (saved.exists() && !saved.delete()) error("Could not remove the saved pairing.")
    }

    private suspend fun exchange(credentials: JSONObject, code: String) = json(
        "$OAUTH/token",
        form = mapOf(
            "client_id" to credentials.getString("client_id"),
            "client_secret" to credentials.getString("client_secret"),
            "code" to code,
            "grant_type" to "http://oauth.net/grant_type/device/1.0"
        )
    )

    suspend fun playSource(hash: String, fileIndex: Int, progress: (Int) -> Unit): String {
        require(hash.matches(Regex("[0-9a-fA-F]{40}"))) { "This source has an invalid torrent ID." }
        val credentials = withContext(Dispatchers.IO) { read() }
        val refreshed = exchange(credentials, credentials.getString("refresh_token"))
        val access = refreshed.getString("access_token")
        refreshed.optString("refresh_token").takeIf { it.isNotBlank() }?.let {
            credentials.put("refresh_token", it)
            withContext(Dispatchers.IO) { store(credentials) }
        }
        val added = json("$REST/torrents/addMagnet", access, mapOf("magnet" to "magnet:?xt=urn:btih:$hash"))
        val id = android.net.Uri.encode(added.getString("id"))
        val deadline = android.os.SystemClock.elapsedRealtime() + 180_000
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val info = json("$REST/torrents/info/$id", access)
            progress(info.optInt("progress"))
            when (info.getString("status")) {
                "waiting_files_selection" -> {
                    val files = info.getJSONArray("files")
                    val picked = if (fileIndex >= 0) files.optJSONObject(fileIndex)
                    else if (files.length() == 1) files.optJSONObject(0) else null
                    check(picked != null) { "Choose a source that identifies the exact video file." }
                    json("$REST/torrents/selectFiles/$id", access, mapOf("files" to picked.getInt("id").toString()))
                }
                "downloaded" -> {
                    val files = info.getJSONArray("files")
                    val selected = (0 until files.length()).filter { files.getJSONObject(it).optInt("selected") == 1 }
                    val wanted = if (fileIndex >= 0) fileIndex else if (files.length() == 1) 0 else -1
                    val link = info.getJSONArray("links").optString(selected.indexOf(wanted))
                    check(link.isNotBlank()) { "This source did not return the selected video file." }
                    val url = json("$REST/unrestrict/link", access, mapOf("link" to link)).getString("download")
                    check(android.net.Uri.parse(url).scheme == "https") { "Real-Debrid did not return an HTTPS stream." }
                    return url
                }
                "magnet_error", "error", "virus", "dead" -> error("Real-Debrid could not fetch this source. Pick another link.")
            }
            delay(2500)
        }
        error("Real-Debrid is still fetching this file. Try again later or choose another source.")
    }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keys.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    private fun store(value: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.doFinal(value.toString().toByteArray(Charsets.UTF_8))
        val output = android.util.AtomicFile(saved)
        val stream = output.startWrite()
        try {
            stream.write(Base64.encode(cipher.iv + encrypted, Base64.NO_WRAP))
            output.finishWrite(stream)
        } catch (e: Exception) {
            output.failWrite(stream)
            throw e
        }
    }

    private fun read(): JSONObject {
        val data = Base64.decode(android.util.AtomicFile(saved).readFully(), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        }
        return JSONObject(cipher.doFinal(data.copyOfRange(12, data.size)).toString(Charsets.UTF_8))
    }

    class ApiError(val status: Int) : java.io.IOException("Service returned HTTP $status.")

    private companion object {
        const val OAUTH = "https://api.real-debrid.com/oauth/v2"
        const val REST = "https://api.real-debrid.com/rest/1.0"
        const val PUBLIC_ID = "X245A4XAIBGVM"
        const val KEY_ALIAS = "greenstreem-real-debrid"
    }
}
