package com.mobilefhotos.app

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.compose.runtime.mutableStateOf

class WifiDirectHelper(private val context: Context) {
    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel = manager?.initialize(context, Looper.getMainLooper(), null)

    val peers = mutableStateOf<List<WifiP2pDevice>>(emptyList())
    val statusText = mutableStateOf("TV શોધવા માટે Scan દબાવો")
    val isConnected = mutableStateOf(false)

    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    try {
                        manager?.requestPeers(channel) { list ->
                            val devList = list?.deviceList?.toList() ?: emptyList()
                            peers.value = devList
                            if (devList.isEmpty() && !isConnected.value) {
                                statusText.value = "કોઈ TV મળ્યું નથી • TV માં એપ અને Wi-Fi ચાલુ રાખો"
                            } else if (!isConnected.value) {
                                statusText.value = "${devList.size} ડિવાઇસ મળ્યા • TV પર ટેપ કરો"
                            }
                        }
                    } catch (_: Exception) {}
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    try {
                        manager?.requestConnectionInfo(channel) { info ->
                            if (info != null && info.groupFormed) {
                                isConnected.value = true
                                val host = info.groupOwnerAddress?.hostAddress ?: "192.168.49.1"
                                statusText.value = "✅ Wi-Fi Direct Connected ($host)"
                            } else {
                                isConnected.value = false
                            }
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            registered = true
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    fun startDiscovery() {
        if (manager == null || channel == null) {
            statusText.value = "Wi-Fi Direct સપોર્ટ નથી"
            return
        }
        statusText.value = "TV શોધી રહ્યું છે (Scanning)..."
        try {
            manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    statusText.value = "Scanning ચાલુ છે... (TV માં Wi-Fi ચાલુ રાખો)"
                }
                override fun onFailure(reason: Int) {
                    statusText.value = "Scan ફેલ (Code $reason) • ફોનમાં Wi-Fi ચાલુ કરો"
                }
            })
        } catch (_: SecurityException) {
            statusText.value = "Nearby/Location પરમિશન આપો"
        }
    }

    @SuppressLint("MissingPermission")
    fun connectTo(device: WifiP2pDevice) {
        if (manager == null || channel == null) return
        val config = WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
            groupOwnerIntent = 15
        }
        statusText.value = "${device.deviceName} સાથે કનેક્ટ થઈ રહ્યું છે... TV પર Accept દબાવો"
        try {
            manager.connect(channel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    statusText.value = "રિક્વેસ્ટ મોકલી છે • TV સ્ક્રીન પર Accept દબાવો"
                }
                override fun onFailure(reason: Int) {
                    statusText.value = "કનેક્ટ ફેલ (Code $reason) • ફરી પ્રયાસ કરો"
                }
            })
        } catch (_: SecurityException) {
            statusText.value = "Nearby/Location પરમિશન આપો"
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        try {
            manager?.removeGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    isConnected.value = false
                    statusText.value = "Wi-Fi Direct ડિસ્કનેક્ટ થયું"
                }
                override fun onFailure(reason: Int) {
                    isConnected.value = false
                }
            })
        } catch (_: Exception) {}
    }

    fun release() {
        if (registered) {
            try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
            registered = false
        }
    }
}
