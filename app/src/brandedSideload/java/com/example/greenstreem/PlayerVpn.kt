package com.example.greenstreem

import android.app.Activity
import android.content.Context
import android.net.VpnService
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.widget.Toast
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.config.Interface
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val PROTON = "Proton VPN"
internal fun profileKey(name: String) = when (name) {
    PROTON -> "proton_profile"
    MANUAL -> "profile"
    else -> error("Select a WireGuard provider first")
}
internal fun recentHandshake(now: Long, last: Long) = last > 0 && now - last in 0L..180_000L
internal const val MANUAL = "Custom WireGuard"
internal const val EXTERNAL = "External VPN"
internal fun Context.vpnPrefs() = getSharedPreferences("local_vpn", Context.MODE_PRIVATE)

internal object PlayerVpn : Tunnel {
    private const val alias = "gs_local_wireguard"
    private val lock = Mutex()
    private var backend: GoBackend? = null
    @Volatile var started = 0L
        private set
    @Volatile var up = false
        private set
    override fun getName() = "GreenStreem"
    override fun onStateChange(state: Tunnel.State) {
        started = android.os.SystemClock.elapsedRealtime()
        up = state == Tunnel.State.UP
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
            generateKey()
        }
    }

    internal fun parse(packageId: String, bytes: ByteArray): Config {
        val config = Config.parse(bytes.inputStream())
        val source = config.`interface`
        require(source.addresses.isNotEmpty() && source.dnsServers.isNotEmpty())
        val peer = config.peers.single()
        require(peer.endpoint.isPresent && peer.allowedIps.any { it.toString() == "0.0.0.0/0" })
        val local = Interface.Builder().addAddresses(source.addresses).addDnsServers(source.dnsServers)
            .setKeyPair(source.keyPair).includeApplication(packageId)
        source.mtu.ifPresent { local.setMtu(it) }
        // Trigger a handshake even while the user is still on the VPN screen.
        val remote = com.wireguard.config.Peer.Builder().setPublicKey(peer.publicKey)
            .setEndpoint(peer.endpoint.get()).addAllowedIps(peer.allowedIps)
            .setPersistentKeepalive(peer.persistentKeepalive.orElse(25).coerceIn(1,25))
        peer.preSharedKey.ifPresent { remote.setPreSharedKey(it) }
        return Config.Builder().setInterface(local.build()).addPeer(remote.build()).build()
    }

    suspend fun save(context: Context, name: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        lock.withLock {
            require(!up && bytes.size in 1..65536)
            parse(context.packageName, bytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val blob = Base64.encodeToString(cipher.iv + cipher.doFinal(bytes), Base64.NO_WRAP)
            check(context.vpnPrefs().edit().putString(profileKey(name), blob).putBoolean("auto",false).commit())
        }
    }

    suspend fun change(context: Context, connect: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (connect == up) return@withLock
            val engine = backend ?: GoBackend(context.applicationContext).also { backend = it }
            if (!connect) {
                engine.setState(this@PlayerVpn, Tunnel.State.DOWN, null)
                return@withLock
            }
            check(VpnService.prepare(context) == null)
            val prefs = context.vpnPrefs()
            val name = prefs.getString("provider","").orEmpty()
            val blob = Base64.decode(prefs.getString(profileKey(name), ""), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, 12))
            val profile = parse(context.packageName, cipher.doFinal(blob, 12, blob.size - 12))
            check(prefs.getString("provider","") == name)
            engine.setState(this@PlayerVpn, Tunnel.State.UP, profile)
        }
    }

    suspend fun verified() = withContext(Dispatchers.IO) {
        lock.withLock {
            val stats = backend?.getStatistics(this@PlayerVpn) ?: return@withLock false
            up && stats.peers().any { key ->
                val peer = stats.peer(key) ?: return@any false
                recentHandshake(System.currentTimeMillis(),peer.latestHandshakeEpochMillis())
            }
        }
    }
}

class BrandedApplication : GreenStreemApplication() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    override fun onCreate() {
        super.onCreate()
        if (android.os.Build.VERSION.SDK_INT < 24) return
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) {
                if (activity !is SplashActivity || !vpnPrefs().getBoolean("auto",false) || PlayerVpn.up) return
                scope.launch {
                    runCatching { PlayerVpn.change(this@BrandedApplication,true) }.onFailure {
                        Toast.makeText(this@BrandedApplication,"VPN did not start. Check Settings → VPN.",Toast.LENGTH_LONG).show()
                    }
                }
            }
            override fun onActivityDestroyed(activity: Activity) {
                if (activity is MainActivity && activity.isFinishing && vpnPrefs().getBoolean("stop",true)) {
                    scope.launch { runCatching { PlayerVpn.change(this@BrandedApplication,false) } }
                }
            }
            override fun onActivityResumed(a: Activity) = Unit
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityStopped(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, state: Bundle) = Unit
        })
    }
}
