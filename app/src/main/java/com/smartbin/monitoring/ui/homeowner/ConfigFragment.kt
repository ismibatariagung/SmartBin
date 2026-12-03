package com.smartbin.monitoring.ui.homeowner

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.fragment.app.Fragment
import com.smartbin.monitoring.R
import com.smartbin.monitoring.model.TrashBin
import com.smartbin.monitoring.model.User
import com.smartbin.monitoring.repository.FirebaseRepository
import com.smartbin.monitoring.repository.ListenerRegistration
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ConfigFragment : Fragment() {

    companion object {
        private const val ESP32_CONFIG_URL   = "http://192.168.4.1/config"
        private const val ESP32_AP_PASSWORD  = "smartbin123"
        private const val WAIT_DEVICE_MS     = 120_000L   // tunggu alat online maks. 2 menit
    }

    private val repo    = FirebaseRepository()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var btnScan         : Button
    private lateinit var layoutEmptyHint : View
    private lateinit var layoutAddNew    : View
    private lateinit var layoutSetup     : View
    private lateinit var progressScan    : ProgressBar
    private lateinit var btnSetupSave    : Button
    private lateinit var containerDevices: ViewGroup

    private var detectedSSID = ""
    private var detectedType = "indoor"
    private var currentUser  : User? = null
    private var currentBins  : List<TrashBin> = emptyList()
    private var binsRegistration: ListenerRegistration? = null

    // State menunggu alat baru online setelah konfigurasi dikirim
    private var waitingForDevice = false
    private var expectedBinId    : String? = null
    private var knownIdsBefore   : Set<String> = emptySet()
    private var configSentAt     = 0L   // epoch detik

    private val waitTimeout = Runnable {
        if (!isAdded || !waitingForDevice) return@Runnable
        waitingForDevice = false
        Toast.makeText(requireContext(),
            "Timeout. Pastikan SSID/password WiFi benar lalu ulangi setup " +
                    "(alat akan membuka hotspot lagi dalam ±3 menit).",
            Toast.LENGTH_LONG).show()
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_config, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        initViews(view)
        loadUserAndDevices()
    }

    override fun onDestroyView() {
        binsRegistration?.remove()
        binsRegistration = null
        handler.removeCallbacksAndMessages(null)
        waitingForDevice = false
        super.onDestroyView()
    }

    private fun initViews(view: View) {
        btnScan          = view.findViewById(R.id.btnScan)
        layoutEmptyHint  = view.findViewById(R.id.layoutEmptyHint)
        layoutAddNew     = view.findViewById(R.id.layoutAddNew)
        layoutSetup      = view.findViewById(R.id.layoutSetup)
        progressScan     = view.findViewById(R.id.progressScan)
        containerDevices = view.findViewById(R.id.containerDevices)
        btnSetupSave     = view.findViewById(R.id.btnSetupSave)

        btnScan.setOnClickListener { startScan() }
        btnSetupSave.setOnClickListener { showWiFiInputDialog() }

        view.findViewById<Button>(R.id.btnSetupCancel).setOnClickListener {
            layoutSetup.visibility = View.GONE
            if (containerDevices.childCount == 0) layoutEmptyHint.visibility = View.VISIBLE
        }
    }

    private fun loadUserAndDevices() {
        val uid = repo.getCurrentUid() ?: return

        // Profil user dipakai untuk melengkapi info bin bila perlu
        repo.getUser(uid) { user -> currentUser = user }

        // Realtime: alat baru / dilepas langsung tampil tanpa reload manual
        binsRegistration?.remove()
        binsRegistration = repo.observeUserBins(uid) { bins ->
            if (view == null) return@observeUserBins
            currentBins = bins
            renderDeviceCards(bins)
            checkNewDeviceOnline(bins)
        }
    }

    private fun renderDeviceCards(bins: List<TrashBin>) {
        containerDevices.removeAllViews()
        if (bins.isEmpty()) {
            if (layoutSetup.visibility != View.VISIBLE) layoutEmptyHint.visibility = View.VISIBLE
            layoutAddNew.visibility = View.VISIBLE
            return
        }
        layoutEmptyHint.visibility = View.GONE
        bins.forEach { bin -> containerDevices.addView(createDeviceCard(bin)) }
    }

    private fun createDeviceCard(bin: TrashBin): View {
        val card = layoutInflater.inflate(R.layout.card_device_config, containerDevices, false)

        card.findViewById<TextView>(R.id.tvDeviceId).text     = "ID: ${bin.id}"
        card.findViewById<TextView>(R.id.tvDeviceStatus).text = "● ${bin.status}"

        val badge = card.findViewById<TextView>(R.id.tvDeviceTypeBadge)
        badge.text = if (bin.type == "outdoor") "OUTDOOR" else "INDOOR"

        // Tombol menu → langsung tampilkan konfirmasi Lepas Alat
        card.findViewById<View>(R.id.btnDeviceMenu).setOnClickListener {
            confirmDisconnect(bin.id)
        }

        return card
    }

    // =====================
    // SCAN HOTSPOT ESP32
    // =====================
    private fun startScan() {
        if (ActivityCompat.checkSelfPermission(
                requireContext(), Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 100)
            return
        }

        progressScan.visibility = View.VISIBLE
        btnScan.isEnabled       = false
        btnScan.text            = "Mencari..."

        val wifiManager = requireContext()
            .applicationContext
            .getSystemService(Context.WIFI_SERVICE) as WifiManager

        @Suppress("DEPRECATION")
        wifiManager.startScan()

        handler.postDelayed({
            if (!isAdded) return@postDelayed
            val results = wifiManager.scanResults
            val indoor  = results.find { it.SSID.startsWith("SmartBin-In-") }
            val outdoor = results.find { it.SSID.startsWith("SmartBin-Out-") }
            val found   = outdoor ?: indoor

            progressScan.visibility = View.GONE
            btnScan.isEnabled       = true
            btnScan.text            = "Cari Alat Smart Bin"

            if (found != null) {
                val type = if (found.SSID.startsWith("SmartBin-Out-")) "outdoor" else "indoor"
                showFoundDialog(found.SSID, type)
            } else {
                Toast.makeText(requireContext(),
                    "Tidak ditemukan alat Smart Bin.\nPastikan ESP32 sudah menyala.",
                    Toast.LENGTH_LONG).show()
            }
        }, 3000)
    }

    private fun showFoundDialog(ssid: String, type: String) {
        val typeLabel = if (type == "outdoor") "Outdoor (Gas + Volume)" else "Indoor (Gas)"
        AlertDialog.Builder(requireContext())
            .setTitle("Alat Ditemukan!")
            .setMessage(
                "Smart Bin terdeteksi:\n$ssid\nTipe: $typeLabel\n\n" +
                        "Hubungkan alat ini ke akun Anda?\n\n" +
                        "Anda akan diarahkan ke pengaturan WiFi untuk konek ke hotspot ESP32 " +
                        "(password: $ESP32_AP_PASSWORD), lalu kembali ke app."
            )
            .setPositiveButton("Hubungkan") { _, _ ->
                Toast.makeText(requireContext(),
                    "Sambungkan ke WiFi '$ssid' (password: $ESP32_AP_PASSWORD), lalu kembali ke app",
                    Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                showSetupUI(ssid, type)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showSetupUI(ssid: String, type: String) {
        layoutEmptyHint.visibility = View.GONE
        layoutSetup.visibility     = View.VISIBLE
        detectedSSID = ssid
        detectedType = type

        requireView().findViewById<TextView>(R.id.tvDetectedSSID).text = "Terdeteksi: $ssid"
        requireView().findViewById<TextView>(R.id.tvDetectedType).text =
            if (type == "outdoor") "OUTDOOR" else "INDOOR"
    }

    // Langsung minta info WiFi — profil sudah ada dari register
    private fun showWiFiInputDialog() {
        val dialogView = LayoutInflater.from(requireContext())
            .inflate(R.layout.dialog_wifi_input, null)

        AlertDialog.Builder(requireContext())
            .setTitle("Info WiFi")
            .setMessage("Masukkan nama dan password WiFi yang akan digunakan ESP32")
            .setView(dialogView)
            .setPositiveButton("Kirim ke Alat") { _, _ ->
                val ssid     = dialogView.findViewById<EditText>(R.id.etWifiSSID).text.toString().trim()
                val password = dialogView.findViewById<EditText>(R.id.etWifiPassword).text.toString()
                if (ssid.isEmpty()) {
                    Toast.makeText(requireContext(), "Nama WiFi (SSID) harus diisi", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                sendConfigToESP32(ssid, password)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // =====================
    // KIRIM KONFIGURASI KE ESP32
    // =====================
    private fun sendConfigToESP32(ssid: String, password: String) {
        val uid = repo.getCurrentUid() ?: return
        btnSetupSave.isEnabled = false
        btnSetupSave.text      = "Mengirim..."

        val json = JSONObject().apply {
            put("ssid",     ssid)
            put("password", password)
            put("uid",      uid)
            put("bin_type", detectedType)
        }.toString()

        // Hotspot ESP32 tidak punya internet, sehingga Android bisa saja memakai
        // data seluler sebagai default. Paksa request lewat jaringan WiFi.
        val cm = requireContext().getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        val wifiNetwork = cm.allNetworks.firstOrNull { network ->
            cm.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .apply { wifiNetwork?.let { socketFactory(it.socketFactory) } }
            .build()

        val body    = json.toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(ESP32_CONFIG_URL).post(body).build()

        client.newCall(request).enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                // Baca body di thread background, baru pindah ke UI thread
                val (ok, code, binId) = response.use {
                    val text = it.body?.string().orEmpty()
                    val id = runCatching { JSONObject(text).optString("bin_id") }.getOrDefault("")
                    Triple(it.isSuccessful, it.code, id)
                }
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    btnSetupSave.isEnabled = true
                    btnSetupSave.text      = "Simpan dan Hubungkan"
                    if (ok) {
                        Toast.makeText(requireContext(),
                            "Konfigurasi terkirim! ESP32 akan restart dan terhubung ke WiFi.",
                            Toast.LENGTH_LONG).show()
                        layoutSetup.visibility = View.GONE
                        startWaitingForDevice(binId)
                    } else {
                        Toast.makeText(requireContext(), "Gagal: HTTP $code", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            override fun onFailure(call: Call, e: IOException) {
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    btnSetupSave.isEnabled = true
                    btnSetupSave.text      = "Simpan dan Hubungkan"
                    Toast.makeText(requireContext(),
                        "Gagal kirim: ${e.message}\nPastikan HP terhubung ke hotspot SmartBin.",
                        Toast.LENGTH_LONG).show()
                }
            }
        })
    }

    // =====================
    // TUNGGU ALAT ONLINE
    // Firmware mendaftarkan diri ke users/{uid}/bin_ids; observeUserBins
    // akan memanggil checkNewDeviceOnline begitu node bin muncul.
    // =====================
    private fun startWaitingForDevice(binId: String) {
        waitingForDevice = true
        expectedBinId    = binId.ifEmpty { null }
        knownIdsBefore   = currentBins.map { it.id }.toSet()
        configSentAt     = System.currentTimeMillis() / 1000

        handler.removeCallbacks(waitTimeout)
        handler.postDelayed(waitTimeout, WAIT_DEVICE_MS)

        Toast.makeText(requireContext(),
            "Menunggu alat terhubung ke internet...", Toast.LENGTH_LONG).show()
        checkNewDeviceOnline(currentBins)
    }

    private fun checkNewDeviceOnline(bins: List<TrashBin>) {
        if (!waitingForDevice) return

        val newBin = bins.firstOrNull { bin ->
            val idMatches = expectedBinId?.let { bin.id == it } ?: (bin.id !in knownIdsBefore)
            // Toleransi 60 detik untuk selisih jam HP vs NTP ESP32
            idMatches && bin.lastUpdated >= configSentAt - 60
        } ?: return

        waitingForDevice = false
        handler.removeCallbacks(waitTimeout)

        // Firmware sudah menyalin profil pemilik; lengkapi bila masih kosong
        if (newBin.ownerName.isBlank() || newBin.location.isBlank()) {
            val u = currentUser
            repo.updateBin(
                newBin.id,
                u?.ownerName?.ifBlank { null } ?: u?.name ?: "",
                u?.location    ?: "",
                u?.houseNumber ?: ""
            ) { }
        }

        Toast.makeText(requireContext(), "Alat berhasil terhubung!", Toast.LENGTH_LONG).show()
    }

    // =====================
    // LEPAS ALAT
    // =====================
    private fun confirmDisconnect(binId: String) {
        AlertDialog.Builder(requireContext())
            .setTitle("Lepas Alat")
            .setMessage(
                "Yakin ingin melepas alat ini?\n\n" +
                        "Data riwayat akan terhapus dan alat akan kembali ke mode setup " +
                        "(hotspot) dalam ±30 detik."
            )
            .setPositiveButton("Lepas") { _, _ ->
                val uid = repo.getCurrentUid() ?: return@setPositiveButton
                repo.deleteBin(binId, uid) { success ->
                    if (!isAdded) return@deleteBin
                    // Daftar alat diperbarui otomatis oleh observeUserBins
                    Toast.makeText(requireContext(),
                        if (success) "Alat berhasil dilepas" else "Gagal melepas alat",
                        Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
