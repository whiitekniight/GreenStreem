package com.example.greenstreem

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.*
import android.os.*
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*

class VpnSettingsActivity : AppCompatActivity() {
    private val prefs by lazy { vpnPrefs() }
    private val provider get() = prefs.getString("provider","").orEmpty()
    private val supported get() = Build.VERSION.SDK_INT >= 24
    private val advanced get() = supported && intent.getBooleanExtra("advanced",false)
    private val active get() = supported && PlayerVpn.up
    private val palette get() = AppearanceTheme.fade(this) ?: AppearanceTheme.fades.first()
    private val blue get() = palette.start
    private val purple get() = palette.end
    private val slate = 0xff20314c.toInt()
    private val red = 0xffa52b55.toInt()
    private val mint = 0xff68efc5.toInt()
    private var busy = false
    private lateinit var status: TextView
    private lateinit var body: LinearLayout
    private var lastUp = false
    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK && advanced) change(true) else message("VPN permission was canceled.")
    }
    private val file = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri?.scheme == "content") save {
            contentResolver.openInputStream(uri)!!.use { source ->
                val bytes = ByteArray(65537)
                var n = 0
                while (n < bytes.size) {
                    val count = source.read(bytes,n,bytes.size-n)
                    if (count <= 0) break
                    n += count
                }
                bytes.copyOf(n)
            }
        }
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun message(s: String) = Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private fun LinearLayout.label(s: String, size: Int, color: Int = Color.WHITE): TextView {
        val v = TextView(this@VpnSettingsActivity).apply {
            text = s
            textSize = size.toFloat()
            setTextColor(color)
            setPadding(dp(12),dp(5),dp(12),dp(5))
        }
        addView(v, LinearLayout.LayoutParams(-1,-2))
        return v
    }
    private fun LinearLayout.action(s: String, tone: Int = slate, click: () -> Unit): TextView {
        val v = label(s,16)
        (v.layoutParams as LinearLayout.LayoutParams).topMargin = dp(7)
        val card = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(tone) }
        v.apply {
            background = card
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(43)
            isFocusable = true
            setOnFocusChangeListener { _, focus -> card.setStroke(if (focus) dp(2) else dp(1),if (focus) Color.WHITE else 0x443b95ff) }
            setOnClickListener { if (!busy) click() }
        }
        return v
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (advanced && provider != MANUAL && provider != PROTON) prefs.edit().putString("provider",MANUAL).apply()
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26),dp(16),dp(26),dp(18))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(0xff090f1c.toInt()); addView(body) })
    }
    private var poll: Job? = null
    override fun onResume() {
        super.onResume()
        render()
        poll = lifecycleScope.launch {
            while (isActive) {
                if (active != lastUp && !busy) render()
                refresh()
                delay(2500)
            }
        }
    }
    override fun onPause() { poll?.cancel(); super.onPause() }
    private suspend fun refresh() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val vpn = cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val verified = active && runCatching { PlayerVpn.verified() }.getOrDefault(false)
        val stale = active && SystemClock.elapsedRealtime() - PlayerVpn.started > 20000
        val name = if (provider == PROTON) "Proton VPN" else "WireGuard"
        status.text = when {
            busy -> "Working…"
            verified && active -> "●   CONNECTED    ·    $name    ·    GreenStreem only"
            stale -> "●   NO RECENT RESPONSE    ·    Disconnect and try another server"
            active -> "●   CONNECTING    ·    Waiting for $name"
            vpn -> "●   CONNECTED    ·    Device VPN"
            else -> "○   DISCONNECTED"
        }
        status.setTextColor(when {
            busy || active && !stale && !verified -> 0xffffcf85.toInt()
            active && verified || !active && vpn -> mint
            else -> 0xffff94ab.toInt()
        })
    }

    private fun render(focus: String = "") {
        lastUp = active
        body.removeAllViews()
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = AppearanceTheme.panel(context,1f,12)
            setPadding(dp(5),dp(5),dp(5),dp(6))
        }
        body.addView(hero)
        hero.label("GREENSTREEM    /    SETTINGS",12,0xffd9eaff.toInt())
        hero.label(if (advanced) "Advanced   ·   WireGuard" else "VPN",24)
        status = hero.label("Checking connection…",15,mint).apply { setBackgroundColor(0x99061024.toInt()) }
        if (!advanced) {
            body.label("Open your VPN, connect to a server, then return here to check the status.",15)
            val first = appShortcut(PROTON,0xff007568.toInt())
            appShortcut("NordVPN",blue)
            val last = prefs.getString("last_vpn_app",null)
            if (last != null && last in vpnApps && last != PROTON && last != "NordVPN") appShortcut(last,slate)
            body.action("Other VPN providers    ›",purple) { choose() }
            if (supported) body.action(if (active) "Advanced    ·    Manage active tunnel" else "Advanced    ›") {
                startActivity(Intent(this,VpnSettingsActivity::class.java).putExtra("advanced",true))
            }
            body.action("‹    Back to Settings") { finish() }
            first.requestFocus()
            lifecycleScope.launch { refresh() }
            return
        }
        val first = body.action("Profile    ·    " + (if (provider == PROTON) "Proton VPN" else "Custom WireGuard") + "    ›",purple) {
            if (active) message("Disconnect before switching profiles.")
            else AlertDialog.Builder(this).setTitle("WireGuard profile").setItems(arrayOf(MANUAL,PROTON)) { _,i ->
                val selected = if (i == 0) MANUAL else PROTON
                if (selected != provider) prefs.edit().putString("provider",selected).remove("auto").apply()
                render()
            }.show()
        }
        run {
            val key = profileKey(provider)
            val saved = prefs.contains(key)
            if (provider == PROTON && !saved) {
                body.label("Connect inside GreenStreem with your free Proton account. No extra VPN app needed.",16)
                body.action("1    Get a Proton WireGuard profile    ›",blue) { protonSetup() }
            }
            if (saved) {
                body.action(if (active) "Disconnect" else if (provider == PROTON) "Connect Proton VPN" else "Connect WireGuard",if (active) red else blue) {
                    if (active) change(false) else confirm("Connect GreenStreem?", "Android may replace another VPN. Only GreenStreem will use this profile.") {
                        runCatching { VpnService.prepare(this) }.onSuccess { if (it != null) permission.launch(it) else change(true) }
                            .onFailure { message("VPN access unavailable on this device.") }
                    }
                }
                toggle("Auto-connect on startup","auto",false)
                toggle("Disconnect on player exit","stop",true)
            }
            if (!active) {
                body.action(if (saved) "Replace profile" else if (provider == PROTON) "2    Import Proton profile    ›" else "Import WireGuard profile",purple) { importProfile() }
                if (saved) body.action("Remove saved profile",red) {
                    confirm("Remove profile?", "This removes the local WireGuard key and turns off auto-connect.") {
                        prefs.edit().remove(key).remove("auto").apply()
                        render()
                    }
                }
            }
            body.label(if (saved) "WireGuard   ·   Profile saved on this device. Traffic may pass outside the VPN before it connects or if it stops."
                else if (provider == PROTON) "Choose a free server when creating your profile. Import it once, then press Connect."
                else "Import a full-tunnel .conf file with DNS from your provider.",14,0xffb8caee.toInt())
        }
        body.action("‹    Back to VPN") { finish() }
        val target = (0 until body.childCount).map { body.getChildAt(it) }.filterIsInstance<TextView>()
            .firstOrNull { it.isFocusable && it.text.startsWith(focus) }
        (target ?: first).requestFocus()
        lifecycleScope.launch { refresh() }
    }

    private fun toggle(title: String, key: String, default: Boolean) {
        val on = prefs.getBoolean(key,default)
        body.action(title + if (on) "     ·     ON" else "     ·     OFF",if (on) 0xff00695c.toInt() else slate) {
            prefs.edit().putBoolean(key,!on).apply()
            render(title)
        }
    }
    private fun vpnIntent(id: String) = packageManager.getLeanbackLaunchIntentForPackage(id)
        ?: packageManager.getLaunchIntentForPackage(id)

    private fun openProvider(name: String) {
        if (active || prefs.getBoolean("auto",false)) {
            confirm("Switch to $name?", "This stops the in-player VPN and turns off its auto-connect setting.") {
                work("Could not stop the tunnel.") {
                    PlayerVpn.change(applicationContext,false)
                    prefs.edit().remove("auto").apply()
                    launchProvider(name)
                }
            }
        } else launchProvider(name)
    }

    private fun launchProvider(name: String) {
        val id = vpnApps.getValue(name)
        prefs.edit().putString("last_vpn_app",name).apply()
        val open = vpnIntent(id)
        if (open != null) launchSafe(open) else store(id)
    }

    private fun appShortcut(name: String, tone: Int): TextView {
        val verb = if (vpnIntent(vpnApps.getValue(name)) == null) "Install" else "Open"
        val title = when (name) {
            PROTON -> "Proton VPN   ·   Free"
            "Custom OpenVPN" -> "OpenVPN Connect"
            else -> name
        }
        return body.action("$verb $title    ›",tone) { openProvider(name) }
    }

    private fun choose() {
        val choices = vpnApps.keys.filter { it != PROTON && it != "NordVPN" }
        val dialog = android.app.Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff10192b.toInt())
            setPadding(dp(14),dp(8),dp(14),dp(14))
        }
        box.label("Choose a VPN provider",20)
        val cols = if (resources.configuration.screenWidthDp > 650) 3 else 1
        var target: View? = null
        choices.chunked(cols).forEach { group ->
            val row = LinearLayout(this)
            box.addView(row)
            group.forEach { name ->
                val button = row.action(if (name == "Custom OpenVPN") "OpenVPN Connect" else name,slate) {
                    dialog.dismiss()
                    openProvider(name)
                }
                button.textSize = 14f
                button.layoutParams = LinearLayout.LayoutParams(0,dp(44),1f).apply { setMargins(dp(3),dp(3),dp(3),dp(3)) }
                if (name == prefs.getString("last_vpn_app",null) || target == null) target = button
            }
        }
        dialog.setContentView(ScrollView(this).apply { addView(box) })
        dialog.show()
        dialog.window?.setLayout(minOf(dp(750),(resources.displayMetrics.widthPixels*.95).toInt()),-2)
        target?.requestFocus()
    }
    private fun launchSafe(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { message("Unavailable on this device. Use your device’s app store.") }
    }
    private fun store(id: String) {
        val amazon = Build.MANUFACTURER.equals("Amazon",true)
        val uri = if (amazon) "amzn://apps/android?p=$id" else "market://details?id=$id"
        runCatching { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(uri)).setPackage(if (amazon) "com.amazon.venezia" else "com.android.vending")) }
            .onFailure { launchSafe(Intent(Intent.ACTION_VIEW,Uri.parse("https://play.google.com/store/apps/details?id=$id"))) }
    }
    private fun confirm(title: String, text: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setNegativeButton("Cancel",null)
            .setPositiveButton("Continue") { _,_ -> yes() }.show()
    }
    private fun protonSetup() {
        val url = "https://account.protonvpn.com/"
        val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(url,com.google.zxing.BarcodeFormat.QR_CODE,360,360)
        val pixels = IntArray(360*360) { if (matrix[it%360,it/360]) Color.BLACK else Color.WHITE }
        val qr = ImageView(this).apply {
            setImageBitmap(android.graphics.Bitmap.createBitmap(pixels,360,360,android.graphics.Bitmap.Config.ARGB_8888))
            adjustViewBounds = true
            maxHeight = dp(144)
            contentDescription = url
        }
        AlertDialog.Builder(this).setTitle("Proton VPN   ·   One-time setup")
            .setMessage("Scan to sign in at account.protonvpn.com. Open Downloads → WireGuard configuration. Choose a free server, create a profile and download the .conf file. Then import it here. The QR code only opens Proton.")
            .setView(qr).setNegativeButton("Back",null)
            .setPositiveButton("Import profile") { _,_ -> importProfile() }.show()
    }

    private fun importProfile() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setSingleLine(false)
            maxLines = 3
            isSaveEnabled = false
            hint = "Paste .conf contents"
        }
        val canPick = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).resolveActivity(packageManager) != null
        val dialog = AlertDialog.Builder(this).setTitle(if (provider == PROTON) "Proton VPN   ·   WireGuard" else "WireGuard profile")
            .setMessage(if (canPick) "Choose a .conf file or paste its contents. Saved encrypted on this device."
                else "Paste the full .conf text using a paired keyboard. Do not enter your account password. Saved encrypted on this device.")
            .setView(input).setNegativeButton("Cancel",null)
            .apply { if (canPick) setNeutralButton("Choose file") { _,_ -> runCatching { file.launch("*/*") }.onFailure { message("No file picker. Paste your configuration instead.") } } }
            .setPositiveButton("Save") { _,_ -> val data = input.text.toString().toByteArray(); input.text.clear(); save { data } }.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
    }
    private fun save(read: () -> ByteArray) = work("Invalid profile. Use one server, DNS and a default IPv4 route.") {
        PlayerVpn.save(applicationContext,provider,withContext(Dispatchers.IO) { read() })
    }
    private fun change(connect: Boolean) = work("Could not change VPN. Check permission and your profile.") {
        PlayerVpn.change(applicationContext,connect)
    }
    private fun work(error: String, block: suspend () -> Unit) {
        busy = true
        status.text = "Working…"
        lifecycleScope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { message(error) }
            finally { busy = false; if (!isDestroyed && !isFinishing) render(if (active) "Disconnect" else "Connect") }
        }
    }
}
