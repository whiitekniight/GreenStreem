package com.example.greenstreem

import android.graphics.Bitmap
import android.graphics.Color
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal class BrandedTvPairing(private val activity: AppCompatActivity) {
    private val dashboard = "https://dashboard.greenstreemlabs.com"
    private val http = OkHttpClient.Builder().followRedirects(false).build()

    fun show(approved: (String, String, String) -> Unit) {
        val text = TextView(activity).apply { text = "Getting a pairing code…"; textSize = 18f }
        val qr = ImageView(activity).apply { contentDescription = "Scan to pair this TV" }
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            addView(qr, LinearLayout.LayoutParams(220, 220))
            addView(text)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Pair this TV")
            .setView(panel)
            .setNegativeButton("Enter login on TV", null)
            .show()
        val job = activity.lifecycleScope.launch {
            try {
                val request = post("start", JSONObject())
                val code = request.getString("code")
                val claim = request.getString("claimToken")
                val matrix = QRCodeWriter().encode("$dashboard/customer#pair=$code", BarcodeFormat.QR_CODE, 220, 220)
                val pixels = IntArray(220 * 220) { i -> if (matrix[i % 220, i / 220]) Color.BLACK else Color.WHITE }
                qr.setImageBitmap(Bitmap.createBitmap(pixels, 220, 220, Bitmap.Config.ARGB_8888))
                text.text = "Scan with your phone, then sign in and tap Connect TV.\n\nCan't scan? Open dashboard.greenstreemlabs.com/customer and enter $code."
                repeat(100) {
                    delay(3000)
                    val status = post("claim", JSONObject().put("claimToken", claim))
                    if (!status.optBoolean("pending")) {
                        approved(status.getString("username"), status.getString("password"), status.optString("restoreCode"))
                        dialog.dismiss()
                        return@launch
                    }
                }
                text.text = "Code expired. Reopen setup to get a fresh code."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                text.text = "Pairing is unavailable or the code expired. Reopen setup to try again."
            }
        }
        dialog.setOnDismissListener { job.cancel() }
    }

    private suspend fun post(action: String, payload: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$dashboard/api/tv-pair/$action")
            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(request).execute().use { response ->
            check(response.isSuccessful)
            JSONObject(response.body?.string().orEmpty())
        }
    }
}
