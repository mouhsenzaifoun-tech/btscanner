package com.example.btscanner

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.*
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.util.concurrent.Executors

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private lateinit var status: TextView
    private lateinit var deviceList: LinearLayout
    private lateinit var continuous: CheckBox
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    // Standard keyboard HID report descriptor, report ID 1, 8-byte reports
    private val descriptor = byteArrayOf(
        0x05, 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x01,
        0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(), 0x15, 0x00, 0x25, 0x01,
        0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x01,
        0x95.toByte(), 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05,
        0x91.toByte(), 0x02,
        0x95.toByte(), 0x01, 0x75, 0x03, 0x91.toByte(), 0x01,
        0x95.toByte(), 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07,
        0x19, 0x00, 0x29, 0x65, 0x81.toByte(), 0x00,
        0xC0.toByte()
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
        } else initBluetooth()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED) initBluetooth()
        else setStatus("Bluetooth permission denied")
    }

    private fun buildUi() {
        val pad = 32
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        status = TextView(this).apply { textSize = 16f; text = "Starting…" }
        root.addView(status)

        root.addView(Button(this).apply {
            text = "1. Make phone discoverable (pair from PC)"
            setOnClickListener {
                startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300))
            }
        })
        root.addView(Button(this).apply {
            text = "2. Refresh paired devices"
            setOnClickListener { refreshDevices() }
        })
        deviceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(deviceList)

        continuous = CheckBox(this).apply { text = "Continuous scanning"; isChecked = true }
        root.addView(continuous)

        root.addView(Button(this).apply {
            text = "SCAN BARCODE"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#714B67"))
            setOnClickListener { startScan() }
        })
        root.addView(Button(this).apply {
            text = "Send test text"
            setOnClickListener { typeText("TEST123") }
        })
        setContentView(ScrollView(this).apply {
            addView(root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
    }

    private fun setStatus(s: String) = ui.post { status.text = s }

    private fun initBluetooth() {
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) { setStatus("Turn Bluetooth on, then reopen the app"); return }
        val ok = adapter.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                hid = proxy as BluetoothHidDevice
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "Barcode Scanner", "Phone barcode scanner", "Android",
                    BluetoothHidDevice.SUBCLASS1_KEYBOARD, descriptor)
                hid?.registerApp(sdp, null, null, io, callback)
            }
            override fun onServiceDisconnected(profile: Int) { hid = null }
        }, BluetoothProfile.HID_DEVICE)
        if (!ok) setStatus("This phone does not support Bluetooth HID device mode")
        refreshDevices()
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            setStatus(if (registered) "Ready. Pair/connect to your PC." else "HID registration failed")
        }
        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> { host = device; setStatus("Connected to ${device.name}") }
                BluetoothProfile.STATE_CONNECTING -> setStatus("Connecting to ${device.name}…")
                else -> { if (host == device) host = null; setStatus("Disconnected") }
            }
        }
    }

    private fun refreshDevices() {
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter ?: return
        deviceList.removeAllViews()
        adapter.bondedDevices.forEach { d ->
            deviceList.addView(Button(this).apply {
                text = "Connect: ${d.name}"
                setOnClickListener { hid?.connect(d) }
            })
        }
    }

    private fun startScan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { b ->
                b.rawValue?.let { typeText(it) }
                if (continuous.isChecked) ui.postDelayed({ startScan() }, 700)
            }
            .addOnFailureListener { /* cancelled or failed: stop continuous mode */ }
    }

    /** Types the text on the PC as keyboard input, then presses Enter. */
    private fun typeText(text: String) {
        val dev = host
        if (dev == null) { Toast.makeText(this, "Not connected to a PC", Toast.LENGTH_SHORT).show(); return }
        io.execute {
            for (c in text + "\n") {
                val k = keyFor(c) ?: continue
                hid?.sendReport(dev, 1, byteArrayOf(k.first, 0, k.second, 0, 0, 0, 0, 0))
                Thread.sleep(6)
                hid?.sendReport(dev, 1, ByteArray(8))
                Thread.sleep(6)
            }
        }
    }

    /** ASCII -> (modifier, HID usage) for a US keyboard layout. */
    private fun keyFor(c: Char): Pair<Byte, Byte>? {
        val shift: Byte = 0x02
        return when (c) {
            in 'a'..'z' -> Pair(0, (0x04 + (c - 'a')).toByte())
            in 'A'..'Z' -> Pair(shift, (0x04 + (c - 'A')).toByte())
            in '1'..'9' -> Pair(0, (0x1E + (c - '1')).toByte())
            '0' -> Pair(0, 0x27)
            '\n' -> Pair(0, 0x28)
            ' ' -> Pair(0, 0x2C)
            '-' -> Pair(0, 0x2D); '_' -> Pair(shift, 0x2D)
            '=' -> Pair(0, 0x2E); '+' -> Pair(shift, 0x2E)
            ';' -> Pair(0, 0x33); ':' -> Pair(shift, 0x33)
            ',' -> Pair(0, 0x36); '.' -> Pair(0, 0x37)
            '/' -> Pair(0, 0x38); '?' -> Pair(shift, 0x38)
            '!' -> Pair(shift, 0x1E); '@' -> Pair(shift, 0x1F)
            '#' -> Pair(shift, 0x20); '$' -> Pair(shift, 0x21)
            '%' -> Pair(shift, 0x22); '^' -> Pair(shift, 0x23)
            '&' -> Pair(shift, 0x24); '*' -> Pair(shift, 0x25)
            '(' -> Pair(shift, 0x26); ')' -> Pair(shift, 0x27)
            else -> null
        }
    }

    override fun onDestroy() {
        hid?.unregisterApp()
        super.onDestroy()
    }
}
