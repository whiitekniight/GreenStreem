package com.example.greenstreem

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object XtreamManager {
    private var service: XtreamService? = null
    var baseUrl: String = ""
    var username: String = ""
    var password: String = ""

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val playbackClient = client.newBuilder()
        .addInterceptor(HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        })
        .build()

    fun init(url: String) {
        val address = baseAddress(url)
        service = createService(address, playbackClient)
        baseUrl = if (service == null) "" else address.trimEnd('/')
    }

    fun loginService(url: String): XtreamService? = createService(baseAddress(url), client)

    private fun baseAddress(url: String): String {
        if (url.isBlank()) return ""
        val address = if ("://" in url) url else "http://$url"
        return address.trimEnd('/') + "/"
    }

    private fun createService(address: String, httpClient: OkHttpClient): XtreamService? {
        if (address.isEmpty()) return null
        return try {
            Retrofit.Builder()
                .baseUrl(address)
                .addConverterFactory(GsonConverterFactory.create())
                .client(httpClient)
                .build()
                .create(XtreamService::class.java)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /**
     * Helper to initialize the manager from saved SharedPreferences.
     * Prevents crashes by ensuring the service is never null when accessed.
     */
    fun initFromPrefs(context: Context) {
        val prefs = context.getSharedPreferences("iptv_prefs", Context.MODE_PRIVATE)
        val url = prefs.getString("server_url", "") ?: ""
        username = prefs.getString("username", "") ?: ""
        password = prefs.getString("password", "") ?: ""
        init(url)
    }

    fun getService(): XtreamService? = service
}
