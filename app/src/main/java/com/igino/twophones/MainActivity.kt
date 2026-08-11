package com.igino.twophones

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sin
import kotlin.system.exitProcess

class MainActivity : AppCompatActivity(), SensorEventListener {

    private val MY_UUID: UUID = UUID.fromString("8ce255c0-200a-11e0-ac64-0800200c9a66")
    private val NAME = "TwoPhones"

    private lateinit var bluetoothAdapter: BluetoothAdapter
    private lateinit var wifiP2pManager: WifiP2pManager
    private lateinit var wifiChannel: WifiP2pManager.Channel
    private var isWifiMode = false
    private var isHotspotMode = false
    private var wifiServerThread: WifiServerThread? = null
    private val wifiIntentFilter = android.content.IntentFilter().apply {
        addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
    }

    private val wifiReceiver = object : android.content.BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: android.content.Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    if (state == WifiP2pManager.WIFI_P2P_STATE_DISABLED) {
                        Toast.makeText(this@MainActivity, "WiFi P2P Disabilitato! Attiva il WiFi.", Toast.LENGTH_LONG).show()
                    }
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val networkInfo = intent.getParcelableExtra<android.net.NetworkInfo>(WifiP2pManager.EXTRA_NETWORK_INFO)
                    if (networkInfo?.isConnected == true) {
                        wifiP2pManager.requestConnectionInfo(wifiChannel) { info ->
                            if (info.groupFormed) {
                                if (info.isGroupOwner) {
                                    if (wifiServerThread == null) {
                                        wifiServerThread = WifiServerThread()
                                        wifiServerThread?.start()
                                    }
                                } else if (info.groupOwnerAddress != null) {
                                    WifiConnectThread(info.groupOwnerAddress.hostAddress).start()
                                }
                            }
                        }
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    if (isWifiMode) {
                        wifiP2pManager.requestPeers(wifiChannel) { peers ->
                            val deviceNames = mutableListOf<String>()
                            val devices = mutableListOf<WifiP2pDevice>()
                            peers.deviceList.forEach { device ->
                                val status = when(device.status) {
                                    WifiP2pDevice.AVAILABLE -> "Disponibile"
                                    WifiP2pDevice.INVITED -> "Invitato"
                                    WifiP2pDevice.CONNECTED -> "Connesso"
                                    WifiP2pDevice.FAILED -> "Fallito"
                                    WifiP2pDevice.UNAVAILABLE -> "Non disp."
                                    else -> "?"
                                }
                                deviceNames.add("${device.deviceName} ($status)")
                                devices.add(device)
                            }
                            val adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_1, deviceNames)
                            deviceList.adapter = adapter
                            deviceList.setOnItemClickListener { _, _, position, _ ->
                                val device = devices[position]
                                if (device.status == WifiP2pDevice.CONNECTED) {
                                    Toast.makeText(this@MainActivity, "Già connesso, provo a stabilire il socket...", Toast.LENGTH_SHORT).show()
                                    wifiP2pManager.requestConnectionInfo(wifiChannel) { info ->
                                        if (info.groupFormed && info.groupOwnerAddress != null) {
                                            if (info.isGroupOwner) {
                                                if (wifiServerThread == null) { wifiServerThread = WifiServerThread(); wifiServerThread?.start() }
                                            } else {
                                                WifiConnectThread(info.groupOwnerAddress.hostAddress).start()
                                            }
                                        }
                                    }
                                    return@setOnItemClickListener
                                }
                                val config = WifiP2pConfig().apply { 
                                    deviceAddress = device.deviceAddress
                                    groupOwnerIntent = 15 // Proviamo a forzare questo come server se possibile
                                }
                                wifiP2pManager.connect(wifiChannel, config, object : WifiP2pManager.ActionListener {
                                    override fun onSuccess() { Toast.makeText(this@MainActivity, "Richiesta connessione inviata", Toast.LENGTH_SHORT).show() }
                                    override fun onFailure(reason: Int) { Toast.makeText(this@MainActivity, "Errore connessione: $reason", Toast.LENGTH_SHORT).show() }
                                })
                            }
                        }
                    }
                }
            }
        }
    }

    private lateinit var deviceList: ListView
    private lateinit var selectionLayout: LinearLayout
    private lateinit var redBall: View
    private var greenBall: View? = null
    private lateinit var mainLayout: ConstraintLayout
    private lateinit var bottomBar: View
    private val connectedThreads = java.util.Collections.synchronizedList(mutableListOf<ThreadInterface>())
    private var serverThread: AcceptThread? = null

    private interface ThreadInterface {
        fun write(b: ByteArray)
        fun cancel()
        fun start()
    }

    private var screenWidth = 0
    private var screenHeight = 0

    private var currentGame: String? = null
    private val localSnake = mutableListOf<View>()
    private val remoteSnake = mutableListOf<View>()
    private val gridLines = mutableListOf<View>()
    private val drawViews = mutableListOf<View>()
    private val snakeSize = 60
    private val snakeLength = 8 

    private var localPaddle: View? = null
    private var remotePaddle: View? = null
    private var ball: View? = null
    private var ballSpeedX = 15f
    private var ballSpeedY = 15f
    private val paddleWidth = 40
    private val paddleHeight = 250

    private var localPongScore = 0
    private var remotePongScore = 0
    private var pongScoreView: TextView? = null

    // Battleship Game State
    private var naviView: NaviView? = null
    private var myShips = Array(10) { IntArray(10) } // Contiene l'ID della nave (1, 2, 3...)
    private var shipIdToSize = mutableMapOf<Int, Int>()
    private var myShots = Array(10) { IntArray(10) }
    private var opponentShots = Array(10) { IntArray(10) }
    private var computerShips = Array(10) { IntArray(10) } // For single player
    private var computerShipIdToSize = mutableMapOf<Int, Int>()
    private var opponentSunkShips = mutableListOf<Int>() // Taglie delle navi affondate dall'avversario
    private var sunkShipsRects = mutableListOf<Rect>() // Coordinate delle navi affondate sul tabellone grande
    private var isNaviPlacing = true
    private val shipSizes = intArrayOf(4, 3, 3, 2, 2, 2, 1, 1, 1, 1)
    private var currentShipIndex = 0
    private var isHorizontal = true
    private var totalSegments = 20
    private var isNaviMyTurn = false
    private var naviStatusTextView: TextView? = null
    private var btnRotate: Button? = null

    // Chess Game State
    private var chessView: ChessView? = null
    private var playerColor: String = "WHITE" // Default
    private var chessBoard = Array(8) { arrayOfNulls<String>(8) }
    private var currentTurnColor: String = "WHITE"
    private var selectedRow: Int = -1
    private var selectedCol: Int = -1
    private var chessCursorRow: Int = 0
    private var chessCursorCol: Int = 0
    private var chessStatusTextView: TextView? = null
    private val whiteCaptured = mutableListOf<String>()
    private val blackCaptured = mutableListOf<String>()
    private var isChessGameOver = false
    private var serverWasWhiteLastTime = false
    private var chessDifficulty = 1 // 0: Facile, 1: Medio, 2: Difficile, 3: Avanzato (Minimax)
    private val chessMoves = mutableListOf<String>()
    private var chessControlLayout: LinearLayout? = null
    private var chessLeftControlLayout: LinearLayout? = null
    private var chessRightControlLayout: LinearLayout? = null
    private var chessCursorOnLeft = false
    private var chessCursorOnRight = false
    private var chessSideButtonIndex = 0 // 0, 1, or 2 in landscape
    private var isChessReplaying = false

    // Special moves state
    private var whiteKingMoved = false
    private var whiteRookA1Moved = false
    private var whiteRookH1Moved = false
    private var blackKingMoved = false
    private var blackRookA8Moved = false
    private var blackRookH8Moved = false
    private var enPassantSquare: Pair<Int, Int>? = null

    // Drag & Animation state
    private var isDragging = false
    private var dragX = 0f
    private var dragY = 0f
    private var animatingPiece: String? = null
    private var animStartRow = -1
    private var animStartCol = -1
    private var animEndRow = -1
    private var animEndCol = -1
    private var animProgress = 1f 
    
    private var animatingCapturedPiece: String? = null
    private var animCapturedStartX = 0f
    private var animCapturedStartY = 0f
    private var animCapturedTargetX = 0f
    private var animCapturedTargetY = 0f
    private var animCapturedProgress = 1f

    private val animDuration = 600L 
    private val slowAnimDuration = 1500L
    private var animStartTime = 0L
    private var capturedAnimStartTime = 0L

    private lateinit var sensorManager: SensorManager
    private var gyroscope: Sensor? = null

    private var assignedSide: String? = null 
    private var lastPaddleUpdate = 0L
    private var smoothedTiltY = 0f
    private val filterAlpha = 0.2f

    private var isServer = false
    private var isSinglePlayer = false

    private enum class Direction { STILL, UP, DOWN, LEFT, RIGHT }
    private var localDirection = Direction.STILL
    private val gameHandler = Handler(Looper.getMainLooper())
    private var gameRunnable: Runnable? = null
    private val moveSpeed = 20f

    private var downX = 0f
    private var downY = 0f

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.all { it.value }) {
            setupBluetooth()
        } else {
            Toast.makeText(this, "Permissions required", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        setContentView(R.layout.activity_main)

        mainLayout = findViewById(R.id.gameArea)
        bottomBar = findViewById(R.id.bottomBar)
        deviceList = findViewById(R.id.deviceList)
        redBall = findViewById(R.id.redBall)
        
        setupSelectionUI()
        
        findViewById<Button>(R.id.btnExit).setOnClickListener {
            finishAndRemoveTask()
            exitProcess(0)
        }

        setupGameButtons()

        mainLayout.post {
            screenWidth = mainLayout.width
            screenHeight = mainLayout.height
        }

        mainLayout.setOnTouchListener { _, event ->
            handleTouch(event)
            true
        }

        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter != null) {
            bluetoothAdapter = adapter
        }

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        wifiP2pManager = getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
        wifiChannel = wifiP2pManager.initialize(this, mainLooper, null)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentGame == "Scacchi" && screenWidth > screenHeight) {
                    // Toggle Sidebar su Android TV
                    chessLeftControlLayout?.let {
                        if (it.visibility == View.VISIBLE) {
                            it.visibility = View.GONE
                            chessCursorOnLeft = false
                            chessView?.invalidate()
                        } else {
                            it.visibility = View.VISIBLE
                            chessCursorOnLeft = true
                            chessSideButtonIndex = 0
                            updateButtonFocus()
                            chessView?.invalidate()
                        }
                    }
                } else if (currentGame != null) {
                    if (bottomBar.visibility == View.VISIBLE) {
                        returnToMainMenu()
                    } else {
                        bottomBar.visibility = View.VISIBLE
                        findViewById<Button>(R.id.btnExit).requestFocus()
                    }
                } else {
                    Toast.makeText(this@MainActivity, "Usa il tasto ESCI per chiudere l'app", Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun returnToMainMenu() {
        runOnUiThread {
            currentGame = null
            clearAllGameViews()
            if (selectionLayout.parent == null) {
                mainLayout.addView(selectionLayout)
            }
            selectionLayout.visibility = View.VISIBLE
            bottomBar.visibility = View.VISIBLE
            deviceList.visibility = View.GONE
        }
    }

    private fun showShareGameDialog() {
        AlertDialog.Builder(this)
            .setTitle("Condividi Partita")
            .setMessage("Vuoi condividere la cronologia delle mosse di questa partita?")
            .setPositiveButton("Sì") { _, _ -> shareChessGame() }
            .setNegativeButton("No") { _, _ -> clearAllGameViews(); currentGame = null }
            .show()
    }

    private fun shareChessGame() {
        val timestamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
        val content = "Partita Scacchi - $timestamp\n\n" + chessMoves.joinToString("\n")
        
        val sendIntent = android.content.Intent().apply {
            action = android.content.Intent.ACTION_SEND
            putExtra(android.content.Intent.EXTRA_TEXT, content)
            type = "text/plain"
        }

        val shareIntent = android.content.Intent.createChooser(sendIntent, "Condividi partita tramite...")
        startActivity(shareIntent)

        clearAllGameViews()
        currentGame = null
    }

    private fun saveChessGameToDownloads() {
        val timestamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
        val fileName = "scacchi_$timestamp.txt"
        val content = "Partita Scacchi - $timestamp\n\n" + chessMoves.joinToString("\n")
        
        try {
            val downloadDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            if (!downloadDir.exists()) downloadDir.mkdirs()
            val file = java.io.File(downloadDir, fileName)
            file.writeText(content)
            android.media.MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), null, null)
            Toast.makeText(this, "Partita salvata in Download", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            // Backup in app-specific directory if public downloads fails
            try {
                val backupFile = java.io.File(getExternalFilesDir(null), fileName)
                backupFile.writeText(content)
            } catch (e2: Exception) {}
        }
    }

    private fun setupSelectionUI() {
        selectionLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.WHITE)
        }

        val btnSingle = Button(this).apply {
            text = "Giocatore Singolo"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 20, 0, 20) }
            setOnClickListener {
                isSinglePlayer = true
                isServer = true // In single player agisce come server per la logica
                playerColor = "WHITE"
                mainLayout.removeView(selectionLayout)
                deviceList.visibility = View.GONE
                updateUIForRole()
            }
        }

        val btnMulti = Button(this).apply {
            text = "2 Giocatori (Bluetooth)"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                isSinglePlayer = false
                isWifiMode = false
                mainLayout.removeView(selectionLayout)
                deviceList.visibility = View.VISIBLE
                val permissions = mutableListOf<String>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    permissions.add(Manifest.permission.BLUETOOTH_SCAN)
                    permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
                } else {
                    permissions.add(Manifest.permission.BLUETOOTH)
                    permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
                }
                requestPermissionLauncher.launch(permissions.toTypedArray())
            }
        }

        val btnWifi = Button(this).apply {
            text = "2 Giocatori (WiFi P2P)"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 20, 0, 20) }
            setOnClickListener {
                isSinglePlayer = false
                isWifiMode = true
                isHotspotMode = false
                mainLayout.removeView(selectionLayout)
                deviceList.visibility = View.VISIBLE
                val permissions = mutableListOf<String>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permissions.add(Manifest.permission.NEARBY_WIFI_DEVICES)
                }
                permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
                requestPermissionLauncher.launch(permissions.toTypedArray())
                setupWifiP2p()
            }
        }

        val btnHotspot = Button(this).apply {
            text = "2 Giocatori (Hotspot / LAN)"
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 20, 0, 20) }
            setOnClickListener {
                showHotspotChoiceDialog()
            }
        }

        selectionLayout.addView(btnSingle)
        selectionLayout.addView(btnMulti)
        selectionLayout.addView(btnWifi)
        selectionLayout.addView(btnHotspot)
        mainLayout.addView(selectionLayout)
        deviceList.visibility = View.GONE
    }

    private fun showHotspotChoiceDialog() {
        val options = arrayOf("Sono l'Hotspot (Server)", "Sono il Client (Connesso al WiFi)")
        AlertDialog.Builder(this)
            .setTitle("Modalità Hotspot / LAN")
            .setItems(options) { _, which ->
                isSinglePlayer = false
                isWifiMode = true
                isHotspotMode = true
                mainLayout.removeView(selectionLayout)
                deviceList.visibility = View.GONE
                
                if (which == 0) {
                    // Server
                    isServer = true
                    if (wifiServerThread == null) {
                        wifiServerThread = WifiServerThread()
                        wifiServerThread?.start()
                        Toast.makeText(this, "Server avviato, in attesa del client...", Toast.LENGTH_LONG).show()
                    }
                    updateUIForRole()
                } else {
                    // Client
                    isServer = false
                    val gateway = getGatewayIp()
                    Toast.makeText(this, "Connessione a $gateway...", Toast.LENGTH_SHORT).show()
                    WifiConnectThread(gateway).start()
                }
            }
            .show()
    }

    private fun getGatewayIp(): String {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        val dhcp = wm.dhcpInfo
        val ip = dhcp.gateway
        if (ip == 0) return "192.168.43.1" // Fallback classico hotspot Android
        return String.format(
            "%d.%d.%d.%d",
            ip and 0xff,
            ip shr 8 and 0xff,
            ip shr 16 and 0xff,
            ip shr 24 and 0xff
        )
    }

    private fun setupGameButtons() {
        val gameButtons = listOf(
            R.id.btnGame1 to "Pallina",
            R.id.btnGame2 to "Snake",
            R.id.btnGame3 to "Navi",
            R.id.btnGame4 to "Pong",
            R.id.btnGame5 to "Scacchi"
        )

        gameButtons.forEach { (id, name) ->
            findViewById<Button>(id).setOnClickListener {
                if (isSinglePlayer) {
                    when (name) {
                        "Pallina" -> startRedBallGame()
                        "Snake" -> startSnakeGame()
                        "Navi" -> startNaviGame()
                        "Pong" -> startPongGame()
                        "Scacchi" -> startChessGame()
                    }
                } else {
                    Toast.makeText(this, "Invio richiesta: $name...", Toast.LENGTH_SHORT).show()
                    broadcast("GAME_REQ:$name;")
                }
            }
        }
    }

    private fun updateUIForRole() {
        runOnUiThread {
            val gameButtonIds = listOf(R.id.btnGame1, R.id.btnGame2, R.id.btnGame3, R.id.btnGame4, R.id.btnGame5)
            gameButtonIds.forEach { id -> findViewById<Button>(id).visibility = View.VISIBLE }
        }
    }


    @SuppressLint("MissingPermission")
    private fun setupBluetooth() {
        if (isSinglePlayer) return
        runOnUiThread { deviceList.adapter = null }
        if (isWifiMode) {
            setupWifiP2p()
            return
        }
        val pairedDevices: Set<BluetoothDevice>? = bluetoothAdapter.bondedDevices
        val deviceNames = mutableListOf<String>()
        val devices = mutableListOf<BluetoothDevice>()
        pairedDevices?.forEach { device -> deviceNames.add(device.name ?: "Unknown"); devices.add(device) }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, deviceNames)
        deviceList.adapter = adapter
        deviceList.setOnItemClickListener { _, _, position, _ -> connectToDevice(devices[position]) }
        serverThread = AcceptThread()
        serverThread?.start()
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice) { ConnectThread(device).start() }

    @SuppressLint("MissingPermission")
    private fun setupWifiP2p() {
        runOnUiThread { deviceList.adapter = null }
        wifiP2pManager.discoverPeers(wifiChannel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { Toast.makeText(this@MainActivity, "Ricerca WiFi avviata", Toast.LENGTH_SHORT).show() }
            override fun onFailure(reasonCode: Int) { Toast.makeText(this@MainActivity, "Errore ricerca WiFi: $reasonCode", Toast.LENGTH_SHORT).show() }
        })
    }

    private inner class WifiServerThread : Thread() {
        override fun run() {
            var serverSocket: ServerSocket? = null
            try {
                serverSocket = ServerSocket(8888)
                serverSocket.reuseAddress = true
                while (!isInterrupted) {
                    val socket = serverSocket.accept()
                    manageWifiSocket(socket, true)
                }
            } catch (e: IOException) {
                runOnUiThread { Toast.makeText(this@MainActivity, "Server WiFi: ${e.message}", Toast.LENGTH_SHORT).show() }
            } finally {
                try { serverSocket?.close() } catch (e: Exception) {}
            }
        }
    }

    private inner class WifiConnectThread(val host: String) : Thread() {
        override fun run() {
            val socket = Socket()
            try {
                socket.reuseAddress = true
                socket.connect(InetSocketAddress(host, 8888), 5000)
                manageWifiSocket(socket, false)
            } catch (e: IOException) {
                runOnUiThread { 
                    Toast.makeText(this@MainActivity, "Errore connessione a $host. Riprova.", Toast.LENGTH_LONG).show() 
                    isWifiMode = false // Reset per permettere riprova
                }
                try { socket.close() } catch (e2: IOException) {}
            }
        }
    }

    private fun manageWifiSocket(socket: Socket, accepted: Boolean) {
        isServer = accepted
        if (accepted) {
            assignedSide = "RIGHT"
        }
        runOnUiThread { deviceList.visibility = View.GONE; Toast.makeText(this, "WiFi Connesso!", Toast.LENGTH_SHORT).show(); updateUIForRole() }
        val thread = WifiConnectedThread(socket)
        if (isServer) {
            val side = if (connectedThreads.isEmpty()) "LEFT" else "RIGHT"
            thread.assignedSide = side
            thread.write("ASSIGN_SIDE:$side;".toByteArray())
        }
        connectedThreads.add(thread); thread.start()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (currentGame != null && bottomBar.visibility == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                bottomBar.visibility = View.GONE
                return true
            }
            return super.onKeyDown(keyCode, event)
        }
        if (currentGame == "Snake") {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> { if (localDirection != Direction.DOWN) localDirection = Direction.UP; return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (localDirection != Direction.UP) localDirection = Direction.DOWN; return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (localDirection != Direction.RIGHT) localDirection = Direction.LEFT; return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (localDirection != Direction.LEFT) localDirection = Direction.RIGHT; return true }
            }
        } else if (currentGame == "Pong") {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    localPaddle?.let { it.y = (it.y - 50f).coerceAtLeast(0f); broadcast("PONG_PADDLE:${it.y / screenHeight};") }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    localPaddle?.let { it.y = (it.y + 50f).coerceAtMost((screenHeight - paddleHeight).toFloat()); broadcast("PONG_PADDLE:${it.y / screenHeight};") }
                    return true
                }
            }
        } else if (currentGame == "Scacchi") {
            if (chessCursorOnLeft) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        chessSideButtonIndex = (chessSideButtonIndex - 1 + 5) % 5
                        updateButtonFocus()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        chessSideButtonIndex = (chessSideButtonIndex + 1) % 5
                        updateButtonFocus()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        chessLeftControlLayout?.visibility = View.GONE
                        chessCursorOnLeft = false
                        chessCursorCol = if (playerColor == "BLACK") 7 else 0
                        updateButtonFocus()
                        chessView?.invalidate()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        clickSelectedSideButton()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> return true
                }
            } else if (chessCursorOnRight) {
                // Not used anymore in the new layout but kept for safety
                chessCursorOnRight = false
                chessView?.invalidate()
            }

            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (playerColor == "WHITE") chessCursorRow = (chessCursorRow - 1 + 8) % 8
                    else chessCursorRow = (chessCursorRow + 1) % 8
                    chessView?.invalidate()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (playerColor == "WHITE") chessCursorRow = (chessCursorRow + 1) % 8
                    else chessCursorRow = (chessCursorRow - 1 + 8) % 8
                    chessView?.invalidate()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (playerColor == "WHITE") chessCursorCol = (chessCursorCol - 1 + 8) % 8
                    else chessCursorCol = (chessCursorCol + 1) % 8
                    chessView?.invalidate()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (playerColor == "WHITE") chessCursorCol = (chessCursorCol + 1) % 8
                    else chessCursorCol = (chessCursorCol - 1 + 8) % 8
                    chessView?.invalidate()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    handleChessSelection(chessCursorRow, chessCursorCol)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleChessSelection(row: Int, col: Int) {
        if (isChessGameOver || isChessReplaying || playerColor != currentTurnColor || animProgress < 1f) return

        if (selectedRow == -1) {
            val piece = chessBoard[row][col]
            if (piece != null && piece.startsWith(if (playerColor == "WHITE") "W" else "B")) {
                selectedRow = row
                selectedCol = col
                chessView?.invalidate()
            }
        } else {
            if (row == selectedRow && col == selectedCol) {
                selectedRow = -1
                selectedCol = -1
            } else {
                if (isValidChessMove(selectedRow, selectedCol, row, col, chessBoard)) {
                    broadcast("CHESS_MOVE:$selectedRow,$selectedCol,$row,$col;")
                    moveChessPiece(selectedRow, selectedCol, row, col, animate = true)
                    selectedRow = -1
                    selectedCol = -1
                } else {
                    val piece = chessBoard[row][col]
                    if (piece != null && piece.startsWith(if (playerColor == "WHITE") "W" else "B")) {
                        selectedRow = row
                        selectedCol = col
                    } else {
                        selectedRow = -1
                        selectedCol = -1
                    }
                }
            }
            chessView?.invalidate()
        }
    }

    private fun handleTouch(event: MotionEvent) {
        if (currentGame != null && bottomBar.visibility == View.VISIBLE) {
            bottomBar.visibility = View.GONE
        }
        if (currentGame == null || currentGame == "Pallina") {
            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                val myColor = if (isServer) Color.RED else Color.BLUE
                createDot(event.x, event.y, myColor)
                broadcast("DRAW:${event.x / screenWidth},${event.y / screenHeight};")
            }
        } else if (currentGame == "Scacchi") {
            handleChessTouch(event)
        } else if (currentGame == "Navi") {
            handleNaviTouch(event)
        } else if (currentGame == "Snake") {
            handleSnakeSwipe(event)
        }
    }

    private fun handleChessTouch(event: MotionEvent) {
        if (isChessGameOver || isChessReplaying || playerColor != currentTurnColor || animProgress < 1f) return

        val w = chessView?.width?.toFloat() ?: 0f
        val h = chessView?.height?.toFloat() ?: 0f
        val boardSize = if (w < h) w else h
        val cellSize = boardSize / 8
        val offsetX = (w - boardSize) / 2
        val offsetY = (h - boardSize) / 2

        val col = ((event.x - offsetX) / cellSize).toInt()
        val row = ((event.y - offsetY) / cellSize).toInt()

        val actualRow = if (playerColor == "BLACK") 7 - row else row
        val actualCol = if (playerColor == "BLACK") 7 - col else col

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (col in 0..7 && row in 0..7) {
                    val piece = chessBoard[actualRow][actualCol]
                    if (piece != null && piece.startsWith(if (playerColor == "WHITE") "W" else "B")) {
                        selectedRow = actualRow
                        selectedCol = actualCol
                        isDragging = true
                        dragX = event.x
                        dragY = event.y
                        chessView?.invalidate()
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    dragX = event.x
                    dragY = event.y
                    chessView?.invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    isDragging = false
                    if (col in 0..7 && row in 0..7 && (actualRow != selectedRow || actualCol != selectedCol)) {
                        if (isValidChessMove(selectedRow, selectedCol, actualRow, actualCol, chessBoard)) {
                            broadcast("CHESS_MOVE:$selectedRow,$selectedCol,$actualRow,$actualCol;")
                            moveChessPiece(selectedRow, selectedCol, actualRow, actualCol, animate = false)
                        }
                    }
                    selectedRow = -1
                    selectedRow = -1
                    selectedCol = -1
                    chessView?.invalidate()
                }
            }
        }
    }

    private fun updateChessStatus() {
        val statusView = chessStatusTextView ?: return
        runOnUiThread {
            try {
                if (currentGame != "Scacchi") return@runOnUiThread
                
                val isCheck = isKingInCheck(currentTurnColor, chessBoard)
                val hasMoves = getAllLegalMoves(currentTurnColor, chessBoard).isNotEmpty()
                val isMate = isCheck && !hasMoves
                val isStalemate = !isCheck && !hasMoves
                val isInsufficientMaterial = checkInsufficientMaterial()
                val isDraw = isStalemate || isInsufficientMaterial
                
                if (isMate || isDraw) isChessGameOver = true
                
                val status = if (isMate) {
                    "SCACCO MATTO!\nVince il ${if (currentTurnColor == "WHITE") "Nero" else "Bianco"}"
                } else if (isStalemate) {
                    "STALLO!\nLa partita è PATTA"
                } else if (isInsufficientMaterial) {
                    "PATTA!\nMateriale insufficiente"
                } else if (isCheck) {
                    "SCACCO! Tocca al ${if (currentTurnColor == "WHITE") "Bianco" else "Nero"}"
                } else if (playerColor == currentTurnColor) {
                    "Tocca a te"
                } else {
                    ""
                }
                statusView.text = status

                statusView.setTextColor(if (isMate || isCheck || isDraw) Color.RED else Color.WHITE)
                if (isMate || isCheck || isDraw) {
                    statusView.textSize = 28f
                    statusView.setTypeface(null, android.graphics.Typeface.BOLD)
                } else {
                    statusView.textSize = 20f
                    statusView.setTypeface(null, android.graphics.Typeface.NORMAL)
                }
            } catch (e: Exception) {}
        }
    }

    private fun checkInsufficientMaterial(): Boolean {
        val pieces = mutableListOf<String>()
        for (r in 0..7) for (c in 0..7) {
            chessBoard[r][c]?.let { pieces.add(it) }
        }
        
        if (pieces.size <= 2) return true // Solo i due Re
        
        if (pieces.size == 3) {
            val other = pieces.find { !it.endsWith("KING") }
            if (other?.endsWith("KNIGHT") == true || other?.endsWith("BISHOP") == true) return true
        }
        
        return false
    }

    private fun isKingInCheck(color: String, board: Array<Array<String?>>): Boolean {
        var kingR = -1; var kingC = -1
        val kingName = if (color == "WHITE") "W_KING" else "B_KING"
        for (r in 0..7) for (c in 0..7) if (board[r][c] == kingName) { kingR = r; kingC = c }
        if (kingR == -1) return false
        
        val opponentColor = if (color == "WHITE") "BLACK" else "WHITE"
        return isSquareUnderAttack(kingR, kingC, opponentColor, board)
    }

    private fun isSquareUnderAttack(row: Int, col: Int, attackerColor: String, board: Array<Array<String?>>): Boolean {
        val attackerPrefix = if (attackerColor == "WHITE") "W" else "B"
        for (r in 0..7) for (c in 0..7) {
            val piece = board[r][c]
            if (piece != null && piece.startsWith(attackerPrefix)) {
                if (piece.endsWith("PAWN")) {
                    val dir = if (piece.startsWith("W")) -1 else 1
                    if (abs(col - c) == 1 && row - r == dir) return true
                } else if (piece.endsWith("KING")) {
                    if (abs(row - r) <= 1 && abs(col - c) <= 1) return true
                } else {
                    if (isValidBasicMove(r, c, row, col, board, ignoreCheck = true)) return true
                }
            }
        }
        return false
    }

    private fun isCheckmate(color: String): Boolean {
        if (!isKingInCheck(color, chessBoard)) return false
        for (r in 0..7) for (c in 0..7) {
            val piece = chessBoard[r][c]
            if (piece != null && piece.startsWith(if (color == "WHITE") "W" else "B")) {
                for (tr in 0..7) for (tc in 0..7) {
                    if (isValidChessMove(r, c, tr, tc, chessBoard)) return false
                }
            }
        }
        return true
    }

    private fun isValidChessMove(fromR: Int, fromC: Int, toR: Int, toC: Int, board: Array<Array<String?>>): Boolean {
        if (!isValidBasicMove(fromR, fromC, toR, toC, board)) return false
        
        val piece = board[fromR][fromC] ?: return false
        val target = board[toR][toC]
        val color = if (piece.startsWith("W")) "WHITE" else "BLACK"
        
        var epCaptured: String? = null
        var epR = -1
        if (piece.endsWith("PAWN") && target == null && fromC != toC) {
            epR = if (piece.startsWith("W")) 3 else 4
            epCaptured = board[epR][toC]
            board[epR][toC] = null
        }

        board[toR][toC] = piece; board[fromR][fromC] = null
        val inCheck = isKingInCheck(color, board)
        
        board[fromR][fromC] = piece; board[toR][toC] = target
        if (epCaptured != null) board[epR][toC] = epCaptured
        
        return !inCheck
    }

    private fun isValidBasicMove(fromR: Int, fromC: Int, toR: Int, toC: Int, board: Array<Array<String?>>, ignoreCheck: Boolean = false): Boolean {
        val piece = board[fromR][fromC] ?: return false
        val targetPiece = board[toR][toC]
        if (targetPiece != null && targetPiece.startsWith(piece.take(1))) return false

        val dr = toR - fromR; val dc = toC - fromC
        val absDr = abs(dr); val absDc = abs(dc)

        return when (piece.substring(2)) {
            "PAWN" -> {
                val dir = if (piece.startsWith("W")) -1 else 1
                if (dc == 0) {
                    if (dr == dir && targetPiece == null) true
                    else if (dr == 2 * dir && fromR == (if (dir == -1) 6 else 1) && targetPiece == null && board[fromR + dir][fromC] == null) true
                    else false
                } else if (absDc == 1 && dr == dir) {
                    if (targetPiece != null) true
                    else enPassantSquare?.let { it.first == toR && it.second == toC } ?: false
                } else false
            }
            "ROOK" -> (dr == 0 || dc == 0) && isPathClear(fromR, fromC, toR, toC, board)
            "KNIGHT" -> (absDr == 2 && absDc == 1) || (absDr == 1 && absDc == 2)
            "BISHOP" -> absDr == absDc && isPathClear(fromR, fromC, toR, toC, board)
            "QUEEN" -> (dr == 0 || dc == 0 || absDr == absDc) && isPathClear(fromR, fromC, toR, toC, board)
            "KING" -> {
                if (absDr <= 1 && absDc <= 1) true
                else if (!ignoreCheck && dr == 0 && absDc == 2) {
                    val color = if (piece.startsWith("W")) "WHITE" else "BLACK"
                    val opponentColor = if (color == "WHITE") "BLACK" else "WHITE"
                    if (isKingInCheck(color, board)) return false
                    if (dc == 2) {
                        val rookMoved = if (color == "WHITE") whiteRookH1Moved else blackRookH8Moved
                        val kingMoved = if (color == "WHITE") whiteKingMoved else blackKingMoved
                        !kingMoved && !rookMoved && isPathClear(fromR, fromC, fromR, 7, board) &&
                        !isSquareUnderAttack(fromR, fromC + 1, opponentColor, board)
                    } else {
                        val rookMoved = if (color == "WHITE") whiteRookA1Moved else blackRookA8Moved
                        val kingMoved = if (color == "WHITE") whiteKingMoved else blackKingMoved
                        !kingMoved && !rookMoved && isPathClear(fromR, fromC, fromR, 0, board) &&
                        !isSquareUnderAttack(fromR, fromC - 1, opponentColor, board)
                    }
                } else false
            }
            else -> false
        }
    }

    private fun isPathClear(fromR: Int, fromC: Int, toR: Int, toC: Int, board: Array<Array<String?>>): Boolean {
        val stepR = if (toR > fromR) 1 else if (toR < fromR) -1 else 0
        val stepC = if (toC > fromC) 1 else if (toC < fromC) -1 else 0
        var r = fromR + stepR; var c = fromC + stepC
        while (r != toR || c != toC) {
            if (board[r][c] != null) return false
            r += stepR; c += stepC
        }
        return true
    }

    private fun moveChessPiece(fromR: Int, fromC: Int, toR: Int, toC: Int, animate: Boolean) {
        val piece = chessBoard[fromR][fromC] ?: return
        val target = chessBoard[toR][toC] ?: (if (piece.endsWith("PAWN") && Pair(toR, toC) == enPassantSquare) chessBoard[if (piece.startsWith("W")) 3 else 4][toC] else null)

        if (target != null) {
            animatingCapturedPiece = target
            val w = chessView?.width?.toFloat() ?: 0f; val h = chessView?.height?.toFloat() ?: 0f
            val bSize = if (w < h) w else h; val cSize = bSize / 8
            val offX = (w - bSize) / 2; val offY = (h - bSize) / 2
            
            val tRow = if (piece.endsWith("PAWN") && Pair(toR, toC) == enPassantSquare) (if (piece.startsWith("W")) 3 else 4) else toR
            
            animCapturedStartX = (if (playerColor == "BLACK") 7 - toC else toC) * cSize + offX
            animCapturedStartY = (if (playerColor == "BLACK") 7 - tRow else tRow) * cSize + offY
            
            val capList = if (target.startsWith("W")) whiteCaptured else blackCaptured
            val capSize = cSize * 0.6f
            
            if (screenWidth > screenHeight) {
                val capX = offX + bSize + 20f
                animCapturedTargetX = capX + (capList.size % 3) * capSize
                val startY = if (target.startsWith("W")) offY else offY + bSize / 2f
                animCapturedTargetY = startY + (capList.size / 3) * capSize
            } else {
                animCapturedTargetX = offX + (capList.size % 8) * capSize
                animCapturedTargetY = offY + bSize + 50f + (if (target.startsWith("W")) 0 else 1) * capSize * 2.5f + (capList.size / 8) * capSize
            }
            
            animCapturedProgress = 0f
            capturedAnimStartTime = System.currentTimeMillis()
            
            if (piece.endsWith("PAWN") && Pair(toR, toC) == enPassantSquare) chessBoard[tRow][toC] = null
            else chessBoard[toR][toC] = null
        }

        if (animate) {
            animatingPiece = piece; animStartRow = fromR; animStartCol = fromC; animEndRow = toR; animEndCol = toC
            animStartTime = System.currentTimeMillis(); animProgress = 0f; chessBoard[fromR][fromC] = null
            
            val animator = Handler(Looper.getMainLooper())
            animator.post(object : Runnable {
                override fun run() {
                    val now = System.currentTimeMillis()
                    val elapsed = now - animStartTime
                    animProgress = (elapsed.toFloat() / animDuration).coerceAtMost(1f)
                    
                    val capPiece = animatingCapturedPiece
                    if (capPiece != null) {
                        val capElapsed = now - capturedAnimStartTime
                        animCapturedProgress = (capElapsed.toFloat() / slowAnimDuration).coerceAtMost(1f)
                        if (animCapturedProgress >= 1f) {
                            if (capPiece.startsWith("W")) whiteCaptured.add(capPiece)
                            else blackCaptured.add(capPiece)
                            animatingCapturedPiece = null
                        }
                    }
                    
                    chessView?.invalidate()
                    if (animProgress < 1f || (animatingCapturedPiece != null && animCapturedProgress < 1f)) {
                        animator.postDelayed(this, 16)
                    }
                    if (animProgress >= 1f && animatingPiece != null) {
                        finalizeMove(animatingPiece!!, animStartRow, animStartCol, animEndRow, animEndCol)
                        animatingPiece = null
                    }
                }
            })
        } else {
            chessBoard[fromR][fromC] = null
            if (target != null) {
                if (target.startsWith("W")) whiteCaptured.add(target)
                else blackCaptured.add(target)
                animatingCapturedPiece = null
            }
            finalizeMove(piece, fromR, fromC, toR, toC)
            chessView?.invalidate()
        }
    }

    private fun finalizeMove(piece: String, fromR: Int, fromC: Int, toR: Int, toC: Int) {
        if (piece.endsWith("KING") && abs(toC - fromC) == 2) {
            val rRow = if (piece.startsWith("W")) 7 else 0
            if (toC == 6) { chessBoard[rRow][5] = chessBoard[rRow][7]; chessBoard[rRow][7] = null }
            else { chessBoard[rRow][3] = chessBoard[rRow][0]; chessBoard[rRow][0] = null }
        }

        // Promozione Pedone
        var finalPiece = piece
        if (piece.endsWith("PAWN")) {
            if ((piece.startsWith("W") && toR == 0) || (piece.startsWith("B") && toR == 7)) {
                finalPiece = if (piece.startsWith("W")) "W_QUEEN" else "B_QUEEN"
            }
        }

        chessBoard[toR][toC] = finalPiece
        
        if (!isChessReplaying) {
            val moveNotation = "${'a' + fromC}${8 - fromR} -> ${'a' + toC}${8 - toR} ($piece)"
            chessMoves.add(moveNotation)
        }

        enPassantSquare = if (finalPiece.endsWith("PAWN") && abs(toR - fromR) == 2) Pair((fromR + toR) / 2, fromC) else null
        
        if (finalPiece == "W_KING") whiteKingMoved = true
        else if (finalPiece == "B_KING") blackKingMoved = true
        else if (finalPiece == "W_ROOK") { if (fromC == 0) whiteRookA1Moved = true else if (fromC == 7) whiteRookH1Moved = true }
        else if (finalPiece == "B_ROOK") { if (fromC == 0) blackRookA8Moved = true else if (fromC == 7) blackRookH8Moved = true }

        currentTurnColor = if (currentTurnColor == "WHITE") "BLACK" else "WHITE"
        updateChessStatus(); chessView?.invalidate()

        if (isSinglePlayer && currentTurnColor == "BLACK" && !isChessGameOver && !isChessReplaying) {
            makeAiMove()
        }
    }

    private fun getBestMoveMinimax(depth: Int): Pair<Pair<Int, Int>, Pair<Int, Int>> {
        val boardCopy = deepCopyBoard(chessBoard)
        val moves = getAllLegalMoves("BLACK", boardCopy).shuffled()
        var bestMove: Pair<Pair<Int, Int>, Pair<Int, Int>>? = null
        var bestValue = Double.NEGATIVE_INFINITY

        for (move in moves) {
            val fromP = boardCopy[move.first.first][move.first.second]
            val toP = boardCopy[move.second.first][move.second.second]
            
            boardCopy[move.second.first][move.second.second] = fromP
            boardCopy[move.first.first][move.first.second] = null
            
            val boardValue = minimax(depth - 1, boardCopy, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, false)
            
            boardCopy[move.first.first][move.first.second] = fromP
            boardCopy[move.second.first][move.second.second] = toP
            
            if (boardValue > bestValue) {
                bestValue = boardValue
                bestMove = move
            }
        }
        return bestMove ?: moves.random()
    }

    private fun deepCopyBoard(original: Array<Array<String?>>): Array<Array<String?>> {
        return Array(8) { r -> Array(8) { c -> original[r][c] } }
    }

    private fun minimax(depth: Int, board: Array<Array<String?>>, alpha: Double, beta: Double, isMaximizing: Boolean): Double {
        if (depth == 0) return -evaluateBoard(board) // Negate because evaluating for Black
        
        var currentAlpha = alpha
        var currentBeta = beta
        
        if (isMaximizing) {
            var bestVal = Double.NEGATIVE_INFINITY
            for (move in getAllLegalMoves("BLACK", board)) {
                val fromP = board[move.first.first][move.first.second]
                val toP = board[move.second.first][move.second.second]
                board[move.second.first][move.second.second] = fromP
                board[move.first.first][move.first.second] = null
                
                val value = minimax(depth - 1, board, currentAlpha, currentBeta, false)
                
                board[move.first.first][move.first.second] = fromP
                board[move.second.first][move.second.second] = toP
                
                bestVal = maxOf(bestVal, value)
                currentAlpha = maxOf(currentAlpha, bestVal)
                if (currentBeta <= currentAlpha) break
            }
            return bestVal
        } else {
            var bestVal = Double.POSITIVE_INFINITY
            for (move in getAllLegalMoves("WHITE", board)) {
                val fromP = board[move.first.first][move.first.second]
                val toP = board[move.second.first][move.second.second]
                board[move.second.first][move.second.second] = fromP
                board[move.first.first][move.first.second] = null
                
                val value = minimax(depth - 1, board, currentAlpha, currentBeta, true)
                
                board[move.first.first][move.first.second] = fromP
                board[move.second.first][move.second.second] = toP
                
                bestVal = minOf(bestVal, value)
                currentBeta = minOf(currentBeta, bestVal)
                if (currentBeta <= currentAlpha) break
            }
            return bestVal
        }
    }

    private fun evaluateBoard(board: Array<Array<String?>>): Double {
        var total = 0.0
        
        // Piece-Square Tables (Basic)
        val pawnPST = arrayOf(
            intArrayOf(0,  0,  0,  0,  0,  0,  0,  0),
            intArrayOf(50, 50, 50, 50, 50, 50, 50, 50),
            intArrayOf(10, 10, 20, 30, 30, 20, 10, 10),
            intArrayOf(5,  5, 10, 25, 25, 10,  5,  5),
            intArrayOf(0,  0,  0, 20, 20,  0,  0,  0),
            intArrayOf(5, -5,-10,  0,  0,-10, -5,  5),
            intArrayOf(5, 10, 10,-20,-20, 10, 10,  5),
            intArrayOf(0,  0,  0,  0,  0,  0,  0,  0)
        )
        
        val knightPST = arrayOf(
            intArrayOf(-50,-40,-30,-30,-30,-30,-40,-50),
            intArrayOf(-40,-20,  0,  0,  0,  0,-20,-40),
            intArrayOf(-30,  0, 10, 15, 15, 10,  0,-30),
            intArrayOf(-30,  5, 15, 20, 20, 15,  5,-30),
            intArrayOf(-30,  0, 15, 20, 20, 15,  0,-30),
            intArrayOf(-30,  5, 10, 15, 15, 10,  5,-30),
            intArrayOf(-40,-20,  0,  5,  5,  0,-20,-40),
            intArrayOf(-50,-40,-30,-30,-30,-30,-40,-50)
        )

        for (r in 0..7) {
            for (c in 0..7) {
                val p = board[r][c] ?: continue
                val type = p.substring(2)
                val isWhite = p.startsWith("W")
                
                var value = when (type) {
                    "PAWN" -> 100.0 + (if (isWhite) pawnPST[r][c] else pawnPST[7-r][c])
                    "KNIGHT" -> 320.0 + (if (isWhite) knightPST[r][c] else knightPST[7-r][c])
                    "BISHOP" -> 330.0
                    "ROOK" -> 500.0
                    "QUEEN" -> 900.0
                    "KING" -> 20000.0
                    else -> 0.0
                }
                
                if (isWhite) total += value else total -= value
            }
        }
        return total
    }

    private fun getAllLegalMoves(color: String, board: Array<Array<String?>>): List<Pair<Pair<Int, Int>, Pair<Int, Int>>> {
        val legalMoves = mutableListOf<Pair<Pair<Int, Int>, Pair<Int, Int>>>()
        for (r in 0..7) {
            for (c in 0..7) {
                val p = board[r][c]
                if (p != null && p.startsWith(if (color == "WHITE") "W" else "B")) {
                    for (tr in 0..7) {
                        for (tc in 0..7) {
                            if (isValidChessMove(r, c, tr, tc, board)) legalMoves.add(Pair(Pair(r, c), Pair(tr, tc)))
                        }
                    }
                }
            }
        }
        return legalMoves
    }

    private fun makeAiMove() {
        Thread {
            val boardSnap = deepCopyBoard(chessBoard)
            val moves = getAllLegalMoves("BLACK", boardSnap)
            if (moves.isEmpty()) return@Thread

            val finalMove = when (chessDifficulty) {
                0 -> moves.random()
                3 -> getBestMoveMinimax(3)
                else -> {
                    val scoredMoves = moves.map { move ->
                        val from = move.first; val to = move.second
                        var score = 0
                        val target = boardSnap[to.first][to.second]
                        if (target != null) {
                            score += when (target.substring(2)) {
                                "PAWN" -> 10; "KNIGHT" -> 30; "BISHOP" -> 30; "ROOK" -> 50; "QUEEN" -> 90; "KING" -> 900; else -> 0
                            }
                        }
                        if (chessDifficulty == 2) {
                            score += to.first
                            val tempP = boardSnap[from.first][from.second]; val oldT = boardSnap[to.first][to.second]
                            boardSnap[to.first][to.second] = tempP; boardSnap[from.first][from.second] = null
                            if (isKingInCheck("WHITE", boardSnap)) score += 15
                            boardSnap[from.first][from.second] = tempP; boardSnap[to.first][to.second] = oldT
                        }
                        move to score
                    }
                    val maxS = scoredMoves.maxOf { it.second }
                    scoredMoves.filter { it.second == maxS }.map { it.first }.random()
                }
            }

            runOnUiThread {
                Handler(Looper.getMainLooper()).postDelayed({
                    if (currentGame == "Scacchi" && isSinglePlayer && currentTurnColor == "BLACK") {
                        moveChessPiece(finalMove.first.first, finalMove.first.second, finalMove.second.first, finalMove.second.second, animate = true)
                    }
                }, 500)
            }
        }.start()
    }

    private fun createDot(x: Float, y: Float, color: Int) {
        val dot = View(this).apply {
            val size = 20; layoutParams = ViewGroup.LayoutParams(size, size)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
            this.x = x - size / 2; this.y = y - size / 2
        }
        mainLayout.addView(dot); drawViews.add(dot)
    }

    private fun handleSnakeSwipe(event: MotionEvent) {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
            MotionEvent.ACTION_UP -> {
                val deltaX = event.x - downX; val deltaY = event.y - downY
                if (abs(deltaX) > abs(deltaY)) {
                    if (abs(deltaX) > 100) localDirection = if (deltaX > 0) Direction.RIGHT else Direction.LEFT
                } else {
                    if (abs(deltaY) > 100) localDirection = if (deltaY > 0) Direction.DOWN else Direction.UP
                }
            }
        }
    }

    private fun updateSnakePosition(snake: List<View>, x: Float, y: Float) {
        if (snake.isEmpty()) return
        for (i in snake.size - 1 downTo 1) { snake[i].x = snake[i - 1].x; snake[i].y = snake[i - 1].y; snake[i].visibility = View.VISIBLE }
        snake[0].x = x; snake[0].y = y; snake[0].visibility = View.VISIBLE
    }

    private fun createGrid(color: Int) {
        val rows = 10; val cols = 10
        val cellWidth = screenWidth.toFloat() / cols; val cellHeight = screenHeight.toFloat() / rows
        for (i in 0..cols) {
            val line = View(this).apply { layoutParams = ViewGroup.LayoutParams(2, screenHeight); setBackgroundColor(color); x = i * cellWidth; y = 0f }
            mainLayout.addView(line, 0); gridLines.add(line)
        }
        for (i in 0..rows) {
            val line = View(this).apply { layoutParams = ViewGroup.LayoutParams(screenWidth, 2); setBackgroundColor(color); x = 0f; y = i * cellHeight }
            mainLayout.addView(line, 0); gridLines.add(line)
        }
    }

    private fun clearAllGameViews() {
        stopGameLoop()
        mainLayout.setBackgroundColor(Color.WHITE)
        isChessReplaying = false
        localSnake.forEach { mainLayout.removeView(it) }; localSnake.clear()
        remoteSnake.forEach { mainLayout.removeView(it) }; remoteSnake.clear()
        gridLines.forEach { mainLayout.removeView(it) }; gridLines.clear()
        drawViews.forEach { mainLayout.removeView(it) }; drawViews.clear()
        greenBall?.let { mainLayout.removeView(it) }; greenBall = null
        localPaddle?.let { mainLayout.removeView(it) }; localPaddle = null
        remotePaddle?.let { mainLayout.removeView(it) }; remotePaddle = null
        ball?.let { mainLayout.removeView(it) }; ball = null
        pongScoreView?.let { mainLayout.removeView(it) }; pongScoreView = null
        chessView?.let { mainLayout.removeView(it) }; chessView = null
        chessStatusTextView?.let { mainLayout.removeView(it) }; chessStatusTextView = null
        chessControlLayout?.let { mainLayout.removeView(it) }; chessControlLayout = null
        chessLeftControlLayout?.let { mainLayout.removeView(it) }; chessLeftControlLayout = null
        chessRightControlLayout?.let { mainLayout.removeView(it) }; chessRightControlLayout = null
        naviView?.let { mainLayout.removeView(it) }; naviView = null
        naviStatusTextView?.let { mainLayout.removeView(it) }; naviStatusTextView = null
        btnRotate?.let { mainLayout.removeView(it) }; btnRotate = null
        sunkShipsRects.clear()
        redBall.visibility = View.GONE
        sensorManager.unregisterListener(this)
        
        if (currentGame == null) {
            bottomBar.visibility = View.VISIBLE
            if (selectionLayout.parent == null) mainLayout.addView(selectionLayout)
            selectionLayout.visibility = View.VISIBLE
        }
        
        mainLayout.post {
            screenWidth = mainLayout.width
            screenHeight = mainLayout.height
        }
    }

    private fun startSnakeGame() {
        runOnUiThread {
            stopGameLoop(); currentGame = "Snake"; clearAllGameViews()
            mainLayout.post {
                screenWidth = mainLayout.width
                screenHeight = mainLayout.height
                mainLayout.setBackgroundColor(if (isServer) Color.WHITE else Color.BLACK)
                createGrid(Color.argb(80, 200, 200, 200))
                val centerX = screenWidth / 2f; val centerY = screenHeight / 2f
                
                localDirection = Direction.STILL
                
                // Server controlla Verde, Client controlla Blu
                val myColor = if (isServer) Color.GREEN else Color.BLUE
                val otherColor = if (isServer) Color.BLUE else Color.GREEN
                
                for (i in 0 until snakeLength) { val circle = createSnakeCircle(myColor); localSnake.add(circle); mainLayout.addView(circle) }
                localSnake[0].x = if (isServer) centerX - 200f else centerX + 200f
                localSnake[0].y = centerY
                
                for (i in 0 until snakeLength) { val circle = createSnakeCircle(otherColor); remoteSnake.add(circle); mainLayout.addView(circle) }
                remoteSnake[0].x = if (isServer) centerX + 200f else centerX - 200f
                remoteSnake[0].y = centerY
                
                bottomBar.visibility = View.GONE
                startGameLoop()
            }
        }
    }

    private fun createSnakeCircle(color: Int): View {
        return View(this).apply {
            layoutParams = ViewGroup.LayoutParams(snakeSize, snakeSize)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
            visibility = View.GONE
        }
    }

    private fun startPongGame() {
        runOnUiThread {
            stopGameLoop(); currentGame = "Pong"; clearAllGameViews()
            mainLayout.post {
                screenWidth = mainLayout.width
                screenHeight = mainLayout.height
                mainLayout.setBackgroundColor(Color.BLACK) 
                localPongScore = 0; remotePongScore = 0
                pongScoreView = TextView(this).apply {
                    setTextColor(Color.WHITE); textSize = 40f; gravity = Gravity.CENTER_HORIZONTAL
                    val lp = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                    lp.topMargin = 50
                    layoutParams = lp
                    text = "0 - 0"
                }
                mainLayout.addView(pongScoreView)
                ballSpeedX = 15f; ballSpeedY = 15f
                localPaddle = View(this).apply {
                    layoutParams = ViewGroup.LayoutParams(paddleWidth, paddleHeight)
                    background = GradientDrawable().apply {
                        setColor(Color.GREEN)
                        cornerRadius = 20f
                    }
                    x = 50f; y = (screenHeight / 2f) - (paddleHeight / 2f)
                    visibility = View.VISIBLE
                }
                mainLayout.addView(localPaddle)
                remotePaddle = View(this).apply {
                    layoutParams = ViewGroup.LayoutParams(paddleWidth, paddleHeight)
                    background = GradientDrawable().apply {
                        setColor(Color.RED)
                        cornerRadius = 20f
                    }
                    x = screenWidth - 50f - paddleWidth; y = (screenHeight / 2f) - (paddleHeight / 2f)
                    visibility = View.VISIBLE
                }
                mainLayout.addView(remotePaddle)
                ball = View(this).apply {
                    val size = 40; layoutParams = ViewGroup.LayoutParams(size, size)
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
                    x = screenWidth / 2f; y = screenHeight / 2f
                    visibility = View.VISIBLE
                }
                mainLayout.addView(ball)
                gyroscope?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
                bottomBar.visibility = View.GONE
                startGameLoop()
            }
        }
    }

    private fun startChessGame() {
        if (isSinglePlayer) {
            showDifficultyDialog()
        } else {
            proceedWithStartChessGame()
        }
    }

    private fun showDifficultyDialog() {
        val levels = arrayOf("Facile", "Medio", "Difficile", "Avanzato (Minimax)")
        AlertDialog.Builder(this)
            .setTitle("Seleziona Difficoltà")
            .setItems(levels) { _, which ->
                chessDifficulty = which
                proceedWithStartChessGame()
            }
            .setCancelable(false)
            .show()
    }

    private fun proceedWithStartChessGame() {
        runOnUiThread {
            try {
                clearAllGameViews()
                currentGame = "Scacchi"
                mainLayout.removeView(selectionLayout)
                mainLayout.setBackgroundResource(R.drawable.legno)
                initChessBoard()
                chessMoves.clear()
                currentTurnColor = "WHITE"
                chessCursorRow = if (playerColor == "WHITE") 6 else 1
                chessCursorCol = 4
                whiteCaptured.clear()
                blackCaptured.clear()
                whiteKingMoved = false; whiteRookA1Moved = false; whiteRookH1Moved = false
                blackKingMoved = false; blackRookA8Moved = false; blackRookH8Moved = false
                enPassantSquare = null
                selectedRow = -1; selectedCol = -1
                isDragging = false; animProgress = 1f; animCapturedProgress = 1f
                isChessGameOver = false
                
                mainLayout.post {
                    try {
                        screenWidth = mainLayout.width
                        screenHeight = mainLayout.height
                        
                        val isLandscape = screenWidth > screenHeight
                        val boardSize = if (isLandscape) screenHeight.toFloat() else screenWidth.toFloat()
                        val offsetX = (screenWidth - boardSize) / 2
                        
                        chessStatusTextView = TextView(this).apply {
                            setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER
                            val lp = ConstraintLayout.LayoutParams(
                                if (isLandscape) offsetX.toInt().coerceAtLeast(200) else ViewGroup.LayoutParams.MATCH_PARENT, 
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            )
                            lp.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                            lp.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                            if (isLandscape) {
                                lp.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                            } else {
                                lp.topMargin = 20
                            }
                            layoutParams = lp
                            setPadding(20, 10, 20, 10)
                        }
                        mainLayout.addView(chessStatusTextView)
                        updateChessStatus()

                        chessView = ChessView(this).apply {
                            val lp = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            layoutParams = lp
                        }
                        mainLayout.addView(chessView)
                        
                        setupChessControls()
                        
                        bottomBar.visibility = View.GONE
                        startGameLoop()
                    } catch (e: Exception) {
                        returnToMainMenu()
                    }
                }
            } catch (e: Exception) {
                returnToMainMenu()
            }
        }
    }

    private fun updateButtonFocus() {
        runOnUiThread {
            // Reset tutti
            val allLayouts = listOf(chessControlLayout, chessLeftControlLayout, chessRightControlLayout)
            allLayouts.forEach { layout ->
                layout?.let {
                    for (i in 0 until it.childCount) {
                        val btn = it.getChildAt(i) as? Button
                        btn?.setBackgroundColor(Color.TRANSPARENT)
                        btn?.setTextColor(Color.WHITE)
                    }
                }
            }

            if (chessCursorOnLeft) {
                val btn = chessLeftControlLayout?.getChildAt(chessSideButtonIndex) as? Button
                btn?.setBackgroundColor(Color.CYAN)
                btn?.setTextColor(Color.BLACK)
            } else if (chessCursorOnRight) {
                val btn = chessRightControlLayout?.getChildAt(chessSideButtonIndex) as? Button
                btn?.setBackgroundColor(Color.CYAN)
                btn?.setTextColor(Color.BLACK)
            }
        }
    }

    private fun clickSelectedSideButton() {
        runOnUiThread {
            if (chessCursorOnLeft) {
                when (chessSideButtonIndex) {
                    0 -> handleChessButtonClick("ESCI")
                    1 -> handleChessButtonClick("RICOMINCIA")
                    2 -> handleChessButtonClick("REPLAY")
                    3 -> handleChessButtonClick("CARICA")
                    4 -> handleChessButtonClick("SALVA")
                }
            }
        }
    }

    private fun handleChessButtonClick(name: String) {
        when (name) {
            "ESCI" -> {
                if (chessMoves.isNotEmpty()) {
                    AlertDialog.Builder(this)
                        .setTitle("Esci")
                        .setMessage("Vuoi salvare prima di uscire?")
                        .setPositiveButton("Salva e Esci") { _, _ -> saveChessGameToDownloads(); returnToMainMenu() }
                        .setNegativeButton("Esci senza salvare") { _, _ -> returnToMainMenu() }
                        .setNeutralButton("Annulla", null)
                        .show()
                } else {
                    returnToMainMenu()
                }
            }
            "CARICA" -> showLoadGameDialog()
            "SALVA" -> { saveChessGameToDownloads(); showShareGameDialog() }
            "RICOMINCIA" -> proceedWithStartChessGame()
            "REPLAY" -> startChessReplay()
        }
    }

    private fun setupChessControls() {
        val isLandscape = screenWidth > screenHeight
        
        if (isLandscape) {
            val boardSize = screenHeight.toFloat()
            val offsetX = (screenWidth - boardSize) / 2

            chessLeftControlLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                val lp = ConstraintLayout.LayoutParams(offsetX.toInt(), ViewGroup.LayoutParams.MATCH_PARENT)
                lp.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                lp.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                lp.startToStart = ConstraintLayout.LayoutParams.PARENT_ID
                layoutParams = lp
                setBackgroundColor(Color.argb(180, 20, 20, 20))
                setPadding(30, 0, 30, 0)
            }

            val buttons = listOf("ESCI", "RICOMINCIA", "REPLAY", "CARICA", "SALVA")
            buttons.forEach { name -> 
                val btn = createChessButton(name).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        setMargins(0, 15, 0, 15)
                    }
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    setPadding(20, 20, 20, 20)
                }
                chessLeftControlLayout?.addView(btn)
            }

            mainLayout.addView(chessLeftControlLayout)
            chessLeftControlLayout?.visibility = View.GONE
            
            chessCursorOnLeft = false
            chessCursorOnRight = false
        } else {
            chessControlLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                val lp = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID
                layoutParams = lp
                setBackgroundColor(Color.argb(150, 0, 0, 0))
                setPadding(5, 5, 5, 5)
            }

            val buttons = listOf("ESCI", "CARICA", "SALVA", "RICOMINCIA", "REPLAY")
            buttons.forEach { name ->
                chessControlLayout?.addView(createChessButton(name).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(2, 0, 2, 0) }
                    textSize = 12f
                })
            }
            mainLayout.addView(chessControlLayout)
        }
    }

    private fun createChessButton(name: String): Button {
        return Button(this).apply {
            text = name
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            transformationMethod = null // Disable all-caps transformation
            setOnClickListener { handleChessButtonClick(name) }
        }
    }

    private fun startChessReplay() {
        if (chessMoves.isEmpty() || isChessReplaying) {
            if (chessMoves.isEmpty()) Toast.makeText(this, "Nessuna mossa da riprodurre", Toast.LENGTH_SHORT).show()
            return
        }
        
        Toast.makeText(this, "Avvio Replay...", Toast.LENGTH_SHORT).show()
        isChessReplaying = true
        val movesToReplay = chessMoves.toList()
        
        initChessBoard()
        whiteCaptured.clear()
        blackCaptured.clear()
        currentTurnColor = "WHITE"
        whiteKingMoved = false; whiteRookA1Moved = false; whiteRookH1Moved = false
        blackKingMoved = false; blackRookA8Moved = false; blackRookH8Moved = false
        enPassantSquare = null
        isChessGameOver = false
        chessView?.invalidate()
        
        val handler = Handler(Looper.getMainLooper())
        var moveIdx = 0
        
        val replayRunnable = object : Runnable {
            override fun run() {
                if (moveIdx < movesToReplay.size && currentGame == "Scacchi") {
                    val line = movesToReplay[moveIdx]
                    if (line.contains(" -> ")) {
                        val parts = line.split(" -> ", " (")
                        if (parts.size >= 2) {
                            val fromStr = parts[0].trim()
                            val toStr = parts[1].trim()
                            val fromC = fromStr[0] - 'a'
                            val fromR = 8 - (fromStr[1] - '0')
                            val toC = toStr[0] - 'a'
                            val toR = 8 - (toStr[1] - '0')
                            moveChessPiece(fromR, fromC, toR, toC, animate = true)
                        }
                    }
                    moveIdx++
                    handler.postDelayed(this, animDuration + 400L)
                } else {
                    isChessReplaying = false
                    Toast.makeText(this@MainActivity, "Replay terminato", Toast.LENGTH_SHORT).show()
                }
            }
        }
        handler.postDelayed(replayRunnable, 500)
    }

    private fun showLoadGameDialog() {
        val files = mutableListOf<java.io.File>()
        val fileNames = mutableListOf<String>()
        
        // Cerca in Download e cartella interna
        val dirs = listOf(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
            getExternalFilesDir(null)
        )
        
        dirs.forEach { dir ->
            dir?.listFiles { _, name -> name.startsWith("scacchi_") && name.endsWith(".txt") }?.forEach {
                files.add(it)
                fileNames.add(it.name)
            }
        }

        if (files.isEmpty()) {
            Toast.makeText(this, "Nessun salvataggio trovato", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Carica Partita")
            .setItems(fileNames.toTypedArray()) { _, which ->
                loadChessGameFromFile(files[which])
            }
            .show()
    }

    private fun loadChessGameFromFile(file: java.io.File) {
        try {
            val lines = file.readLines()
            initChessBoard()
            chessMoves.clear()
            whiteCaptured.clear()
            blackCaptured.clear()
            currentTurnColor = "WHITE"
            whiteKingMoved = false; whiteRookA1Moved = false; whiteRookH1Moved = false
            blackKingMoved = false; blackRookA8Moved = false; blackRookH8Moved = false
            enPassantSquare = null
            isChessGameOver = false

            broadcast("CHESS_RESET;")

            lines.forEach { line ->
                if (line.contains("->")) {
                    val parts = line.split(" -> ", " (")
                    if (parts.size >= 2) {
                        val fromStr = parts[0].trim()
                        val toStr = parts[1].trim()
                        
                        val fromC = fromStr[0] - 'a'
                        val fromR = 8 - (fromStr[1] - '0')
                        val toC = toStr[0] - 'a'
                        val toR = 8 - (toStr[1] - '0')
                        
                        if (fromR in 0..7 && fromC in 0..7 && toR in 0..7 && toC in 0..7) {
                            moveChessPiece(fromR, fromC, toR, toC, animate = false)
                            broadcast("CHESS_LOAD_MOVE:$fromR,$fromC,$toR,$toC;")
                        }
                    }
                }
            }
            Toast.makeText(this, "Partita caricata e sincronizzata!", Toast.LENGTH_SHORT).show()
            chessView?.invalidate()
            updateChessStatus()
        } catch (e: Exception) {
            Toast.makeText(this, "Errore caricamento: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }


    private fun initChessBoard() {
        // Clear board
        for (i in 0..7) for (j in 0..7) chessBoard[i][j] = null

        // Pawns
        for (i in 0..7) {
            chessBoard[1][i] = "B_PAWN"
            chessBoard[6][i] = "W_PAWN"
        }

        val pieces = arrayOf("ROOK", "KNIGHT", "BISHOP", "QUEEN", "KING", "BISHOP", "KNIGHT", "ROOK")
        for (i in 0..7) {
            chessBoard[0][i] = "B_${pieces[i]}"
            chessBoard[7][i] = "W_${pieces[i]}"
        }
    }


    private fun updatePongAi() {
        remotePaddle?.let { rp ->
            ball?.let { b ->
                val targetY = b.y + b.height / 2 - paddleHeight / 2
                val speed = 12f
                if (rp.y < targetY - 10) rp.y += speed
                else if (rp.y > targetY + 10) rp.y -= speed
                rp.y = rp.y.coerceIn(0f, screenHeight.toFloat() - paddleHeight.toFloat())
            }
        }
    }

    private fun updatePongBallServer() {
        ball?.let { b ->
            b.x += ballSpeedX; b.y += ballSpeedY
            if (b.y < 0 || b.y > screenHeight - b.height) ballSpeedY *= -1
            val ballRect = Rect(b.x.toInt(), b.y.toInt(), (b.x + b.width).toInt(), (b.y + b.height).toInt())
            localPaddle?.let { lp ->
                val lpRect = Rect(lp.x.toInt(), lp.y.toInt(), (lp.x + lp.width).toInt(), (lp.y + lp.height).toInt())
                if (Rect.intersects(ballRect, lpRect)) { ballSpeedX = abs(ballSpeedX) * 1.05f; b.x = lp.x + lp.width + 5 }
            }
            remotePaddle?.let { rp ->
                val rpRect = Rect(rp.x.toInt(), rp.y.toInt(), (rp.x + rp.width).toInt(), (rp.y + rp.height).toInt())
                if (Rect.intersects(ballRect, rpRect)) { ballSpeedX = -abs(ballSpeedX) * 1.05f; b.x = rp.x - b.width - 5 }
            }
            if (b.x < -50) { remotePongScore++; resetPongBall(); broadcast("PONG_SCORE:$localPongScore,$remotePongScore;"); updatePongScoreUI() }
            else if (b.x > screenWidth + 50) { localPongScore++; resetPongBall(); broadcast("PONG_SCORE:$localPongScore,$remotePongScore;"); updatePongScoreUI() }
            else { broadcast("PONG_BALL:${b.x / screenWidth},${b.y / screenHeight};") }
        }
    }

    private fun resetPongBall() {
        ball?.let { b -> b.x = screenWidth / 2f; b.y = screenHeight / 2f; ballSpeedX = 15f * (if (Math.random() > 0.5) 1 else -1); ballSpeedY = 15f * (if (Math.random() > 0.5) 1 else -1) }
    }

    private fun updatePongScoreUI() { runOnUiThread { pongScoreView?.text = "$localPongScore - $remotePongScore" } }

    private fun startGameLoop() {
        gameRunnable = object : Runnable {
            override fun run() {
                if (currentGame == "Snake") {
                    if (localDirection == Direction.STILL) {
                        gameHandler.postDelayed(this, 30)
                        return
                    }
                    var newX = localSnake[0].x; var newY = localSnake[0].y
                    when (localDirection) {
                        Direction.UP -> newY -= moveSpeed; Direction.DOWN -> newY += moveSpeed
                        Direction.LEFT -> newX -= moveSpeed; Direction.RIGHT -> newX += moveSpeed
                        else -> {}
                    }
                    if (newX < 0 || newX > screenWidth - snakeSize || newY < 0 || newY > screenHeight - snakeSize) {
                        currentGame = null; broadcast("SNAKE_WIN;"); showGameOverSnake(false, "Fuori campo!"); return
                    }
                    val headRect = Rect(newX.toInt(), newY.toInt(), (newX + snakeSize).toInt(), (newY + snakeSize).toInt())
                    for (part in remoteSnake) {
                        if (part.visibility == View.VISIBLE) {
                            val partRect = Rect(part.x.toInt(), part.y.toInt(), (part.x + snakeSize).toInt(), (part.y + snakeSize).toInt())
                            if (Rect.intersects(headRect, partRect)) { currentGame = null; broadcast("SNAKE_WIN;"); showGameOverSnake(false, "Scontro!"); return }
                        }
                    }
                    updateSnakePosition(localSnake, newX, newY); broadcast("G2_MOVE:${newX / screenWidth},${newY / screenHeight};")
                } else if (currentGame == "Pong" && isServer) {
                    updatePongBallServer()
                    if (isSinglePlayer) updatePongAi()
                }
                if (currentGame != null) gameHandler.postDelayed(this, 30)
            }
        }
        gameHandler.post(gameRunnable!!)
    }

    private fun stopGameLoop() { gameRunnable?.let { gameHandler.removeCallbacks(it) }; gameRunnable = null }

    private fun startNaviGame() {
        runOnUiThread {
            stopGameLoop(); currentGame = "Navi"; clearAllGameViews()
            myShips = Array(10) { IntArray(10) }
            shipIdToSize.clear()
            myShots = Array(10) { IntArray(10) }
            opponentShots = Array(10) { IntArray(10) }
            computerShips = Array(10) { IntArray(10) }
            computerShipIdToSize.clear()
            opponentSunkShips.clear()
            sunkShipsRects.clear()
            isNaviPlacing = true
            currentShipIndex = 0
            isHorizontal = true
            isNaviMyTurn = isServer

            if (isSinglePlayer) {
                placeComputerShips()
            }
            
            mainLayout.post {
                screenWidth = mainLayout.width
                screenHeight = mainLayout.height
                
                naviStatusTextView = TextView(this).apply {
                    setTextColor(Color.BLACK); textSize = 20f; gravity = Gravity.CENTER
                    val lp = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp.topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                    lp.topMargin = 10
                    layoutParams = lp
                    setPadding(20, 10, 20, 10)
                }
                mainLayout.addView(naviStatusTextView)

                btnRotate = Button(this).apply {
                    text = "Ruota: Orizzontale"
                    setOnClickListener {
                        isHorizontal = !isHorizontal
                        text = if (isHorizontal) "Ruota: Orizzontale" else "Ruota: Verticale"
                    }
                    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    layoutParams = lp
                    x = (screenWidth / 2f) - 150f
                    y = 120f
                }
                mainLayout.addView(btnRotate)

                updateNaviStatus()

                naviView = NaviView(this).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                mainLayout.addView(naviView)
                bottomBar.visibility = View.GONE
            }
        }
    }

    private fun updateNaviStatus() {
        runOnUiThread {
            val status = if (isNaviPlacing) {
                val size = if (currentShipIndex < shipSizes.size) shipSizes[currentShipIndex] else 0
                "Piazza nave lunga $size (${currentShipIndex + 1}/${shipSizes.size})"
            } else if (isNaviMyTurn) {
                "Tocca a te! Attacca l'avversario"
            } else {
                "Attendi il turno dell'avversario..."
            }
            naviStatusTextView?.text = status
            if (!isNaviPlacing) {
                btnRotate?.let { mainLayout.removeView(it) }
                btnRotate = null
            }
        }
    }

    private fun handleNaviTouch(event: MotionEvent) {
        if (event.action != MotionEvent.ACTION_UP) return
        val w = naviView?.width?.toFloat() ?: 0f
        val h = naviView?.height?.toFloat() ?: 0f
        val boardSize = (if (w < h) w else h) * 0.85f
        val cellSize = boardSize / 10
        val offsetX = (w - boardSize) / 2
        val offsetY = (h - boardSize) / 2 + 100f

        val col = ((event.x - offsetX) / cellSize).toInt()
        val row = ((event.y - offsetY) / cellSize).toInt()

        if (row in 0..9 && col in 0..9) {
            if (isNaviPlacing) {
                if (currentShipIndex < shipSizes.size) {
                    val size = shipSizes[currentShipIndex]
                    if (canPlaceShip(row, col, size, isHorizontal, myShips)) {
                        placeShip(row, col, size, isHorizontal, myShips, shipIdToSize, currentShipIndex)
                        currentShipIndex++
                        if (currentShipIndex >= shipSizes.size) {
                            isNaviPlacing = false
                            Toast.makeText(this, "Navi piazzate! Inizio battaglia.", Toast.LENGTH_SHORT).show()
                            if (isSinglePlayer && !isNaviMyTurn) {
                                Handler(Looper.getMainLooper()).postDelayed({ makeNaviAiMove() }, 1000)
                            }
                        }
                        updateNaviStatus()
                        naviView?.invalidate()
                    } else {
                        Toast.makeText(this, "Non puoi piazzare la nave qui!", Toast.LENGTH_SHORT).show()
                    }
                }
            } else if (isNaviMyTurn) {
                if (myShots[row][col] == 0) {
                    if (isSinglePlayer) {
                        val shipId = computerShips[row][col]
                        val hit = shipId > 0
                        myShots[row][col] = if (hit) 1 else 2
                        
                        if (hit) {
                            if (isShipSunk(shipId, computerShips, myShots)) {
                                val sunkSize = computerShipIdToSize[shipId] ?: 0
                                opponentSunkShips.add(sunkSize)
                                getShipRect(shipId, computerShips)?.let { sunkShipsRects.add(it) }
                                Toast.makeText(this, "AFFONDATA! Nave da $sunkSize", Toast.LENGTH_SHORT).show()
                            }
                        }
                        
                        isNaviMyTurn = false
                        updateNaviStatus()
                        naviView?.invalidate()
                        
                        if (hit && checkNaviGameOver(computerShips, myShots)) {
                            showGameOverNavi(true)
                        } else {
                            Handler(Looper.getMainLooper()).postDelayed({ makeNaviAiMove() }, 1000)
                        }
                    } else {
                        broadcast("NAVI_ATTACK:$row,$col;")
                    }
                }
            }
        }
    }

    private fun placeComputerShips() {
        var shipIdx = 0
        while (shipIdx < shipSizes.size) {
            val size = shipSizes[shipIdx]
            val r = (0..9).random()
            val c = (0..9).random()
            val horiz = (0..1).random() == 0
            if (canPlaceShip(r, c, size, horiz, computerShips)) {
                placeShip(r, c, size, horiz, computerShips, computerShipIdToSize, shipIdx)
                shipIdx++
            }
        }
    }

    private fun makeNaviAiMove() {
        if (currentGame != "Navi" || !isSinglePlayer) return
        
        var r: Int
        var c: Int
        do {
            r = (0..9).random()
            c = (0..9).random()
        } while (opponentShots[r][c] != 0)

        val shipId = myShips[r][c]
        val hit = shipId > 0
        opponentShots[r][c] = if (hit) 1 else 2
        
        isNaviMyTurn = true
        updateNaviStatus()
        naviView?.invalidate()
        
        if (hit && checkNaviGameOver(myShips, opponentShots)) {
            showGameOverNavi(false)
        }
    }

    private fun canPlaceShip(r: Int, c: Int, size: Int, horizontal: Boolean, board: Array<IntArray>): Boolean {
        if (horizontal) {
            if (c + size > 10) return false
            for (i in 0 until size) if (board[r][c + i] > 0) return false
        } else {
            if (r + size > 10) return false
            for (i in 0 until size) if (board[r + i][c] > 0) return false
        }
        return true
    }

    private fun placeShip(r: Int, c: Int, size: Int, horizontal: Boolean, board: Array<IntArray>, idMap: MutableMap<Int, Int>, shipIdx: Int) {
        val shipId = shipIdx + 1
        idMap[shipId] = size
        if (horizontal) {
            for (i in 0 until size) board[r][c + i] = shipId
        } else {
            for (i in 0 until size) board[r + i][c] = shipId
        }
    }

    private fun isShipSunk(shipId: Int, board: Array<IntArray>, shots: Array<IntArray>): Boolean {
        for (r in 0..9) {
            for (c in 0..9) {
                if (board[r][c] == shipId && shots[r][c] != 1) return false
            }
        }
        return true
    }

    private fun isShipSunk(shipId: Int): Boolean {
        return isShipSunk(shipId, myShips, opponentShots)
    }

    private fun getShipRect(shipId: Int, board: Array<IntArray>): Rect? {
        var minR = 10; var maxR = -1; var minC = 10; var maxC = -1
        var found = false
        for (r in 0..9) {
            for (c in 0..9) {
                if (board[r][c] == shipId) {
                    if (r < minR) minR = r
                    if (r > maxR) maxR = r
                    if (c < minC) minC = c
                    if (c > maxC) maxC = c
                    found = true
                }
            }
        }
        return if (found) Rect(minC, minR, maxC, maxR) else null
    }

    private fun getShipRect(shipId: Int): Rect? {
        return getShipRect(shipId, myShips)
    }

    private fun checkNaviGameOver(ships: Array<IntArray>, shots: Array<IntArray>): Boolean {
        var hits = 0
        for (r in 0..9) for (c in 0..9) if (ships[r][c] > 0 && shots[r][c] == 1) hits++
        return hits >= totalSegments
    }

    private fun showGameOverNavi(won: Boolean) {
        runOnUiThread {
            val msg = if (won) "HAI VINTO! Tutte le navi nemiche affondate." else "HAI PERSO! Tutte le tue navi sono affondate."
            AlertDialog.Builder(this).setTitle("Battaglia Navale").setMessage(msg).setPositiveButton("OK") { _, _ -> clearAllGameViews(); currentGame = null }.setCancelable(false).show()
        }
    }

    private fun startRedBallGame() {
        runOnUiThread {
            stopGameLoop(); currentGame = "Pallina"; clearAllGameViews()
            mainLayout.post {
                screenWidth = mainLayout.width
                screenHeight = mainLayout.height
                mainLayout.setBackgroundColor(Color.WHITE)
                bottomBar.visibility = View.GONE
            }
        }
    }

    private fun manageConnectedSocket(socket: BluetoothSocket, accepted: Boolean) {
        isServer = accepted
        if (accepted) {
            assignedSide = "RIGHT"
        }
        runOnUiThread { deviceList.visibility = View.GONE; Toast.makeText(this, "Connesso!", Toast.LENGTH_SHORT).show(); updateUIForRole() }
        val thread = ConnectedThread(socket)
        if (isServer) { 
            val side = if (connectedThreads.isEmpty()) "LEFT" else "RIGHT"
            thread.assignedSide = side
            thread.write("ASSIGN_SIDE:$side;".toByteArray()) 
        }
        connectedThreads.add(thread); thread.start()
    }

    private inner class AcceptThread : Thread() {
        @SuppressLint("MissingPermission")
        override fun run() {
            val mmServerSocket: BluetoothServerSocket? = try { 
                bluetoothAdapter.listenUsingInsecureRfcommWithServiceRecord(NAME, MY_UUID) 
            } catch (e: IOException) { null }
            
            if (mmServerSocket == null) return
            
            while (!isInterrupted) { 
                val socket = try { 
                    mmServerSocket.accept() 
                } catch (e: IOException) { break }
                socket?.also { manageConnectedSocket(it, true) } 
            }
        }
    }

    private inner class ConnectThread(private val device: BluetoothDevice) : Thread() {
        @SuppressLint("MissingPermission")
        override fun run() {
            val mmSocket: BluetoothSocket? = try { device.createRfcommSocketToServiceRecord(MY_UUID) } catch (e: IOException) { null }
            bluetoothAdapter.cancelDiscovery()
            try { mmSocket?.connect(); mmSocket?.let { manageConnectedSocket(it, false) } } catch (e: IOException) { mmSocket?.close() }
        }
    }

    private fun processReceivedMessage(rawMsg: String, fromThread: ThreadInterface) {
        val message = rawMsg.trim()
        if (message.isEmpty()) return
        
        runOnUiThread {
            try {
                if (message.startsWith("DRAW:")) {
                    val c = message.substring(5).split(",")
                    val otherColor = if (isServer) Color.BLUE else Color.RED
                    createDot(c[0].toFloat() * screenWidth, c[1].toFloat() * screenHeight, otherColor)
                } else if (message.startsWith("MOVE:")) { val c = message.substring(5).split(","); redBall.x = c[0].toFloat() * screenWidth; redBall.y = c[1].toFloat() * screenHeight; redBall.visibility = View.VISIBLE }
                else if (message == "UP") { redBall.visibility = View.GONE }
                else if (message.startsWith("START_GAME:")) {
                    val g = message.substring(11); when (g) { "Pallina" -> startRedBallGame(); "Snake" -> startSnakeGame(); "Navi" -> startNaviGame(); "Pong" -> startPongGame(); "Scacchi" -> startChessGame() }
                } else if (message.startsWith("NAVI_ATTACK:")) {
                    val c = message.substring(12).split(","); val r = c[0].toInt(); val col = c[1].toInt()
                    val shipId = myShips[r][col]
                    val hit = shipId > 0
                    opponentShots[r][col] = if (hit) 1 else 2
                    
                    var sunkSize = 0
                    var shipRectStr = ""
                    if (hit) {
                        if (isShipSunk(shipId)) {
                            sunkSize = shipIdToSize[shipId] ?: 0
                            val rect = getShipRect(shipId)
                            if (rect != null) {
                                shipRectStr = ",${rect.left},${rect.top},${rect.right},${rect.bottom}"
                            }
                        }
                    }
                    
                    broadcast("NAVI_RESULT:$r,$col,${if (hit) 1 else 2},$sunkSize$shipRectStr;")
                    isNaviMyTurn = true
                    updateNaviStatus()
                    naviView?.invalidate()
                    if (hit && checkNaviGameOver(myShips, opponentShots)) {
                        broadcast("NAVI_WIN;")
                        showGameOverNavi(false)
                    }
                } else if (message.startsWith("NAVI_RESULT:")) {
                    val c = message.substring(12).split(",")
                    val r = c[0].toInt(); val col = c[1].toInt(); val res = c[2].toInt()
                    val sunkSize = if (c.size > 3) c[3].toInt() else 0
                    
                    myShots[r][col] = res
                    if (sunkSize > 0) {
                        opponentSunkShips.add(sunkSize)
                        if (c.size > 7) {
                            val sc = c[4].toInt(); val sr = c[5].toInt(); val ec = c[6].toInt(); val er = c[7].toInt()
                            sunkShipsRects.add(Rect(sc, sr, ec, er))
                        }
                        Toast.makeText(this@MainActivity, "AFFONDATA! Nave da $sunkSize", Toast.LENGTH_SHORT).show()
                    }
                    
                    isNaviMyTurn = false
                    updateNaviStatus()
                    naviView?.invalidate()
                } else if (message == "NAVI_WIN") {
                    showGameOverNavi(true)
                } else if (message == "CHESS_RESET") {
                    runOnUiThread {
                        initChessBoard()
                        chessMoves.clear()
                        whiteCaptured.clear()
                        blackCaptured.clear()
                        currentTurnColor = "WHITE"
                        whiteKingMoved = false; whiteRookA1Moved = false; whiteRookH1Moved = false
                        blackKingMoved = false; blackRookA8Moved = false; blackRookH8Moved = false
                        enPassantSquare = null
                        isChessGameOver = false
                        chessView?.invalidate()
                        updateChessStatus()
                    }
                } else if (message.startsWith("CHESS_LOAD_MOVE:")) {
                    runOnUiThread {
                        val c = message.substring(16).split(",")
                        moveChessPiece(c[0].toInt(), c[1].toInt(), c[2].toInt(), c[3].toInt(), animate = false)
                    }
                } else if (message.startsWith("CHESS_COLOR:")) {
                    playerColor = message.substring(12)
                    updateChessStatus()
                    chessView?.invalidate()
                } else if (message.startsWith("CHESS_MOVE:")) {
                    val c = message.substring(11).split(",")
                    moveChessPiece(c[0].toInt(), c[1].toInt(), c[2].toInt(), c[3].toInt(), animate = true)
                } else if (message.startsWith("GAME_REQ:")) {
                    val g = message.substring(9)
                    showGameRequestDialog(g)
                } else if (message.startsWith("G2_MOVE:")) { val c = message.substring(8).split(","); updateSnakePosition(remoteSnake, c[0].toFloat() * screenWidth, c[1].toFloat() * screenHeight) }
                else if (message == "SNAKE_WIN") { currentGame = null; showGameOverSnake(true) }
                else if (message.startsWith("PONG_PADDLE:")) { 
                    val y = message.substring(12).toFloat() * screenHeight
                    if (isServer) { 
                        if ((fromThread as? ConnectedThread)?.assignedSide == "LEFT" || (fromThread as? WifiConnectedThread)?.assignedSide == "LEFT") localPaddle?.y = y 
                        else remotePaddle?.y = y 
                    } else { 
                        if (assignedSide == "LEFT") remotePaddle?.y = y else localPaddle?.y = y 
                    } 
                }
                else if (message.startsWith("PONG_BALL:")) { val c = message.substring(10).split(","); ball?.x = c[0].toFloat() * screenWidth; ball?.y = c[1].toFloat() * screenHeight; ball?.visibility = View.VISIBLE }
                else if (message.startsWith("PONG_SCORE:")) { val c = message.substring(11).split(","); localPongScore = c[0].toInt(); remotePongScore = c[1].toInt(); updatePongScoreUI() }
                else if (message.startsWith("ASSIGN_SIDE:")) { 
                    this@MainActivity.assignedSide = message.substring(12)
                    if (fromThread is WifiConnectedThread) fromThread.assignedSide = this@MainActivity.assignedSide
                    updateUIForRole() 
                }
            } catch (e: Exception) {}
        }
    }

    private inner class ConnectedThread(private val mmSocket: BluetoothSocket) : Thread(), ThreadInterface {
        private val mmInStream = mmSocket.inputStream
        private val mmOutStream = mmSocket.outputStream
        private val writeQueue = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        var assignedSide: String? = null

        override fun run() {
            val writerThread = Thread {
                try {
                    while (!Thread.currentThread().isInterrupted) {
                        val data = writeQueue.take()
                        mmOutStream.write(data)
                        mmOutStream.flush()
                    }
                } catch (e: Exception) { }
            }
            writerThread.start()

            val buffer = ByteArray(1024); var bytes: Int
            while (true) {
                bytes = try { mmInStream.read(buffer) } catch (e: IOException) { 
                    synchronized(connectedThreads) { connectedThreads.remove(this) }
                    writerThread.interrupt()
                    break 
                }
                val rawMessage = String(buffer, 0, bytes); val messages = rawMessage.split(";")
                for (message in messages) {
                    if (message.isEmpty()) continue
                    processReceivedMessage(message, this)
                    if (isServer) {
                        if (message.startsWith("PONG_PADDLE:") || message.startsWith("KART_STEER:")) continue
                        val relayMsg = "$message;"; val msgBytes = relayMsg.toByteArray()
                        synchronized(connectedThreads) { for (thread in connectedThreads) { if (thread != this as ThreadInterface) thread.write(msgBytes) } }
                    }
                }
            }
        }
        override fun write(b: ByteArray) { writeQueue.offer(b) }
        override fun cancel() { try { mmSocket.close(); this.interrupt() } catch (e: IOException) { } }
    }

    private inner class WifiConnectedThread(private val socket: Socket) : Thread(), ThreadInterface {
        private val mmInStream = socket.getInputStream()
        private val mmOutStream = socket.getOutputStream()
        private val writeQueue = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        var assignedSide: String? = null

        override fun run() {
            val writerThread = Thread {
                try {
                    while (!Thread.currentThread().isInterrupted) {
                        val data = writeQueue.take()
                        mmOutStream.write(data)
                        mmOutStream.flush()
                    }
                } catch (e: Exception) { }
            }
            writerThread.start()

            val buffer = ByteArray(1024); var bytes: Int
            while (true) {
                bytes = try { mmInStream.read(buffer) } catch (e: IOException) {
                    synchronized(connectedThreads) { connectedThreads.remove(this) }
                    writerThread.interrupt()
                    break
                }
                if (bytes <= 0) break
                val rawMessage = String(buffer, 0, bytes); val messages = rawMessage.split(";")
                for (message in messages) {
                    if (message.isEmpty()) continue
                    processReceivedMessage(message, this)
                    if (isServer) {
                        if (message.startsWith("PONG_PADDLE:") || message.startsWith("KART_STEER:")) continue
                        val relayMsg = "$message;"; val msgBytes = relayMsg.toByteArray()
                        synchronized(connectedThreads) { for (thread in connectedThreads) { if (thread != this as ThreadInterface) thread.write(msgBytes) } }
                    }
                }
            }
        }
        override fun write(b: ByteArray) { writeQueue.offer(b) }
        override fun cancel() { try { socket.close(); this.interrupt() } catch (e: IOException) { } }
    }

    private fun showGameRequestDialog(gameName: String) {
        AlertDialog.Builder(this)
            .setTitle("Nuova Partita")
            .setMessage("L'altro giocatore vuole giocare a $gameName. Accetti?")
            .setPositiveButton("Sì") { _, _ ->
                if (gameName == "Scacchi") {
                    serverWasWhiteLastTime = !serverWasWhiteLastTime
                    val serverIsWhite = serverWasWhiteLastTime
                    if (isServer) {
                        playerColor = if (serverIsWhite) "WHITE" else "BLACK"
                        broadcast("CHESS_COLOR:${if (serverIsWhite) "BLACK" else "WHITE"};")
                    } else {
                        playerColor = if (serverIsWhite) "BLACK" else "WHITE"
                        broadcast("CHESS_COLOR:${if (serverIsWhite) "WHITE" else "BLACK"};")
                    }
                    Toast.makeText(this, "Giochi con i $playerColor", Toast.LENGTH_SHORT).show()
                }
                broadcast("START_GAME:$gameName;")
                when (gameName) {
                    "Pallina" -> startRedBallGame()
                    "Snake" -> startSnakeGame()
                    "Navi" -> startNaviGame()
                    "Pong" -> startPongGame()
                    "Scacchi" -> startChessGame()
                }
            }
            .setNegativeButton("No", null)
            .show()
    }

    private fun broadcast(message: String) { 
        if (isSinglePlayer) return
        val b = message.toByteArray()
        var sent = false
        synchronized(connectedThreads) { 
            for (thread in connectedThreads) {
                thread.write(b)
                sent = true
            }
        } 
        if (!sent) {
            Toast.makeText(this, "Nessun dispositivo connesso! Tocca un dispositivo nella lista.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showGameOverSnake(won: Boolean, reason: String? = null) {
        runOnUiThread {
            stopGameLoop(); val dialog = AlertDialog.Builder(this).setTitle("Snake").setMessage(if (won) "Vinto!" else "Perso! $reason").setPositiveButton("OK") { _, _ -> clearAllGameViews(); currentGame = null }.setCancelable(false).create()
            dialog.show(); dialog.getButton(AlertDialog.BUTTON_POSITIVE).requestFocus()
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_ACCELEROMETER) {
            // Utilizziamo l'accelerometro per rilevare l'inclinazione (Tilt)
            // In modalità Portrait, l'asse Y (event.values[1]) indica l'inclinazione avanti/dietro
            val tiltY = event.values[1] 
            smoothedTiltY = smoothedTiltY * (1 - filterAlpha) + tiltY * filterAlpha
            
            val now = System.currentTimeMillis()
            if (now - lastPaddleUpdate > 20) {
                if (currentGame == "Pong") {
                    val side = assignedSide ?: if (isSinglePlayer) "LEFT" else null
                    if (side != null) {
                        val p = if (side == "LEFT") localPaddle else remotePaddle
                        p?.let {
                            // Mappa l'inclinazione (range circa -5 a 5) alla posizione dello schermo
                            // Posizione neutra (telefono verticale) = centro
                            val sensitivity = 1.5f
                            var targetY = (screenHeight / 2f) + (smoothedTiltY * (screenHeight / 10f) * sensitivity) - (paddleHeight / 2f)
                            targetY = targetY.coerceIn(0f, screenHeight.toFloat() - paddleHeight.toFloat())
                            it.y = targetY
                            broadcast("PONG_PADDLE:${it.y / screenHeight};")
                        }
                    }
                }
                lastPaddleUpdate = now
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    override fun onPause() { 
        super.onPause()
        sensorManager.unregisterListener(this)
        try { unregisterReceiver(wifiReceiver) } catch (e: Exception) {}
    }
    
    override fun onResume() {
        super.onResume()
        registerReceiver(wifiReceiver, wifiIntentFilter)
    }

    override fun onDestroy() { super.onDestroy(); stopGameLoop(); synchronized(connectedThreads) { for (thread in connectedThreads) thread.cancel() }; sensorManager.unregisterListener(this) }

    inner class ChessView(context: Context) : View(context) {
        private val pieceDrawables = mapOf(
            "W_KING" to context.getDrawable(R.drawable.wk),
            "W_QUEEN" to context.getDrawable(R.drawable.wq),
            "W_ROOK" to context.getDrawable(R.drawable.wr),
            "W_BISHOP" to context.getDrawable(R.drawable.wb),
            "W_KNIGHT" to context.getDrawable(R.drawable.wn),
            "W_PAWN" to context.getDrawable(R.drawable.wp),
            "B_KING" to context.getDrawable(R.drawable.bk),
            "B_QUEEN" to context.getDrawable(R.drawable.bq),
            "B_ROOK" to context.getDrawable(R.drawable.br),
            "B_BISHOP" to context.getDrawable(R.drawable.bb),
            "B_KNIGHT" to context.getDrawable(R.drawable.bn),
            "B_PAWN" to context.getDrawable(R.drawable.bp)
        )
        private val paint = Paint().apply {
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
            isFakeBoldText = true
        }
        
        private val colorLight = Color.parseColor("#FFFFFF")
        private val colorDark = Color.parseColor("#444444")

        private val piecesMap = mapOf(
            "W_KING" to "\u265A\uFE0E", "W_QUEEN" to "\u265B\uFE0E", "W_ROOK" to "\u265C\uFE0E", "W_BISHOP" to "\u265D\uFE0E", "W_KNIGHT" to "\u265E\uFE0E", "W_PAWN" to "\u265F\uFE0E",
            "B_KING" to "\u265A\uFE0E", "B_QUEEN" to "\u265B\uFE0E", "B_ROOK" to "\u265C\uFE0E", "B_BISHOP" to "\u265D\uFE0E", "B_KNIGHT" to "\u265E\uFE0E", "B_PAWN" to "\u265F\uFE0E"
        )

        override fun onDraw(canvas: Canvas) {
            if (currentGame != "Scacchi") return
            val w = width.toFloat()
            val h = height.toFloat()
            val boardSize = if (w < h) w else h
            val cellSize = boardSize / 8
            val offsetX = (w - boardSize) / 2
            val offsetY = (h - boardSize) / 2

            // Disegna scacchiera
            for (row in 0 until 8) {
                for (col in 0 until 8) {
                    val actualRow = if (playerColor == "BLACK") 7 - row else row
                    val actualCol = if (playerColor == "BLACK") 7 - col else col

                    paint.color = if ((row + col) % 2 == 0) colorLight else colorDark
                    
                    // Evidenzia casella selezionata
                    if (actualRow == selectedRow && actualCol == selectedCol) {
                        paint.color = Color.YELLOW
                    }
                    
                    val left = offsetX + col * cellSize
                    val top = offsetY + row * cellSize
                    canvas.drawRect(left, top, left + cellSize, top + cellSize, paint)

                    // Disegna bordo cursore
                    if (!chessCursorOnLeft && !chessCursorOnRight && actualRow == chessCursorRow && actualCol == chessCursorCol) {
                        val oldStyle = paint.style
                        val oldStroke = paint.strokeWidth
                        val oldColor = paint.color
                        
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = 8f
                        paint.color = Color.CYAN
                        canvas.drawRect(left + 4, top + 4, left + cellSize - 4, top + cellSize - 4, paint)
                        
                        paint.style = oldStyle
                        paint.strokeWidth = oldStroke
                        paint.color = oldColor
                    }
                }
            }

            // Disegna pezzi sulla scacchiera
            for (row in 0 until 8) {
                for (col in 0 until 8) {
                    val actualRow = if (playerColor == "BLACK") 7 - row else row
                    val actualCol = if (playerColor == "BLACK") 7 - col else col
                    
                    // Non disegnare il pezzo che stiamo trascinando o animando qui
                    if (isDragging && actualRow == selectedRow && actualCol == selectedCol) continue
                    
                    val piece = chessBoard[actualRow][actualCol]
                    if (piece != null) {
                        drawPiece(canvas, piece, offsetX + col * cellSize, offsetY + row * cellSize, cellSize)
                    }
                }
            }

            // Disegna pezzo trascinato
            if (isDragging) {
                val piece = chessBoard[selectedRow][selectedCol]
                if (piece != null) {
                    drawPiece(canvas, piece, dragX - cellSize / 2, dragY - cellSize / 2, cellSize)
                }
            }

            // Disegna pezzo in animazione
            if (animProgress < 1f && animatingPiece != null) {
                val startX = (if (playerColor == "BLACK") 7 - animStartCol else animStartCol) * cellSize + offsetX
                val startY = (if (playerColor == "BLACK") 7 - animStartRow else animStartRow) * cellSize + offsetY
                val endX = (if (playerColor == "BLACK") 7 - animEndCol else animEndCol) * cellSize + offsetX
                val endY = (if (playerColor == "BLACK") 7 - animEndRow else animEndRow) * cellSize + offsetY
                
                val currentX = startX + (endX - startX) * animProgress
                val currentY = startY + (endY - startY) * animProgress
                drawPiece(canvas, animatingPiece!!, currentX, currentY, cellSize)
            }

            // Disegna pezzo catturato in animazione
            if (animCapturedProgress < 1f && animatingCapturedPiece != null) {
                val curX = animCapturedStartX + (animCapturedTargetX - animCapturedStartX) * animCapturedProgress
                val curY = animCapturedStartY + (animCapturedTargetY - animCapturedStartY) * animCapturedProgress
                drawPiece(canvas, animatingCapturedPiece!!, curX, curY, cellSize)
            }

            // Disegna pezzi catturati (sotto la scacchiera o a destra in orizzontale)
            if (w > h) {
                val capX = offsetX + boardSize + 20f
                val capSize = cellSize * 0.6f
                
                // Bianchi catturati (in alto a destra)
                whiteCaptured.forEachIndexed { i, p ->
                    drawPiece(canvas, p, capX + (i % 3) * capSize, offsetY + (i / 3) * capSize, capSize)
                }
                // Neri catturati (in basso a destra)
                val blackCapturedStartY = offsetY + boardSize / 2f
                blackCaptured.forEachIndexed { i, p ->
                    drawPiece(canvas, p, capX + (i % 3) * capSize, blackCapturedStartY + (i / 3) * capSize, capSize)
                }
            } else {
                val capturedY = offsetY + boardSize + 50f
                val capturedSize = cellSize * 0.6f
                
                // Bianchi catturati
                whiteCaptured.forEachIndexed { i, p ->
                    drawPiece(canvas, p, offsetX + (i % 8) * capturedSize, capturedY + (i / 8) * capturedSize, capturedSize)
                }
                // Neri catturati
                val blackCapturedY = capturedY + capturedSize * 2.5f
                blackCaptured.forEachIndexed { i, p ->
                    drawPiece(canvas, p, offsetX + (i % 8) * capturedSize, blackCapturedY + (i / 8) * capturedSize, capturedSize)
                }
            }
        }

        private fun drawPiece(canvas: Canvas, piece: String, x: Float, y: Float, size: Float) {
            val drawable = pieceDrawables[piece]
            if (drawable != null) {
                drawable.setBounds(x.toInt(), y.toInt(), (x + size).toInt(), (y + size).toInt())
                drawable.draw(canvas)
            } else {
                val pieceChar = piecesMap[piece] ?: ""
                paint.textSize = size * 0.8f
                val centerX = x + size / 2
                val centerY = y + size / 2 - (paint.descent() + paint.ascent()) / 2
                
                paint.color = if (piece.startsWith("W")) Color.WHITE else Color.BLACK
                paint.style = Paint.Style.FILL
                canvas.drawText(pieceChar, centerX, centerY, paint)
                
                if (piece.startsWith("W")) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 2f
                    paint.color = Color.BLACK
                    canvas.drawText(pieceChar, centerX, centerY, paint)
                    paint.style = Paint.Style.FILL
                }
            }
        }
    }

    inner class NaviView(context: Context) : View(context) {
        private val paint = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }
        override fun onDraw(canvas: Canvas) {
            if (currentGame != "Navi") return
            val w = width.toFloat(); val h = height.toFloat()
            val boardSize = (if (w < h) w else h) * 0.85f; val cellSize = boardSize / 10
            val offsetX = (w - boardSize) / 2; val offsetY = (h - boardSize) / 2 + 100f

            // Disegna Flotta Avversaria (Sopra il tabellone)
            drawFleetStatus(canvas, offsetX, offsetY - 250f, cellSize)

            // Board dell'avversario (quella che attacco)
            paint.color = Color.LTGRAY; canvas.drawRect(offsetX, offsetY, offsetX + boardSize, offsetY + boardSize, paint)
            
            // Disegna evidenziazione navi affondate
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(120, 255, 0, 0)
            for (rect in sunkShipsRects) {
                canvas.drawRect(
                    offsetX + rect.left * cellSize + 4,
                    offsetY + rect.top * cellSize + 4,
                    offsetX + (rect.right + 1) * cellSize - 4,
                    offsetY + (rect.bottom + 1) * cellSize - 4,
                    paint
                )
            }

            paint.color = Color.BLACK; paint.style = Paint.Style.STROKE
            for (i in 0..10) {
                canvas.drawLine(offsetX + i * cellSize, offsetY, offsetX + i * cellSize, offsetY + boardSize, paint)
                canvas.drawLine(offsetX, offsetY + i * cellSize, offsetX + boardSize, offsetY + i * cellSize, paint)
            }
            paint.style = Paint.Style.FILL
            for (r in 0..9) for (c in 0..9) {
                if (isNaviPlacing && myShips[r][c] > 0) {
                    paint.color = Color.GREEN
                    canvas.drawRect(offsetX + c * cellSize + 2, offsetY + r * cellSize + 2, offsetX + (c + 1) * cellSize - 2, offsetY + (r + 1) * cellSize - 2, paint)
                } else if (myShots[r][c] == 1) { 
                    paint.color = Color.RED; canvas.drawCircle(offsetX + c * cellSize + cellSize / 2, offsetY + r * cellSize + cellSize / 2, cellSize / 3, paint) 
                } else if (myShots[r][c] == 2) { 
                    paint.color = Color.WHITE; canvas.drawCircle(offsetX + c * cellSize + cellSize / 2, offsetY + r * cellSize + cellSize / 2, cellSize / 3, paint) 
                }
            }

            // La mia board (piccola, in basso)
            val miniSize = boardSize * 0.35f; val miniCell = miniSize / 10
            val miniX = offsetX; val miniY = offsetY + boardSize + 40f
            paint.color = Color.DKGRAY; canvas.drawRect(miniX, miniY, miniX + miniSize, miniY + miniSize, paint)
            for (r in 0..9) for (c in 0..9) {
                if (myShips[r][c] > 0) {
                    paint.color = if (opponentShots[r][c] == 1) Color.RED else Color.GREEN
                    canvas.drawRect(miniX + c * miniCell + 2, miniY + r * miniCell + 2, miniX + (c + 1) * miniCell - 2, miniY + (r + 1) * miniCell - 2, paint)
                } else if (opponentShots[r][c] == 2) {
                    paint.color = Color.WHITE
                    canvas.drawCircle(miniX + c * miniCell + miniCell / 2, miniY + r * miniCell + miniCell / 2, miniCell / 3, paint)
                }
            }
        }

        private fun drawFleetStatus(canvas: Canvas, x: Float, y: Float, cellSize: Float) {
            val sizes = intArrayOf(4, 3, 2, 1)
            val counts = intArrayOf(1, 2, 3, 4)
            var currentY = y
            val shipIconSize = cellSize * 0.35f
            val spacingY = shipIconSize + 8f
            
            paint.color = Color.BLACK
            paint.textSize = 30f
            paint.style = Paint.Style.FILL
            canvas.drawText("FLOTTA NEMICA:", x, y - 20f, paint)

            // Copia delle navi affondate per poterle "spuntare" una alla volta
            val remainingSunk = opponentSunkShips.toMutableList()

            for (i in sizes.indices) {
                val size = sizes[i]
                val count = counts[i]
                for (j in 0 until count) {
                    val isSunk = remainingSunk.remove(size)
                    paint.color = if (isSunk) Color.RED else Color.GRAY
                    paint.style = Paint.Style.FILL
                    
                    val startX = x + j * (size * shipIconSize + 20f)
                    for (s in 0 until size) {
                        canvas.drawRect(startX + s * shipIconSize, currentY, startX + (s + 1) * shipIconSize - 2, currentY + shipIconSize, paint)
                    }
                }
                currentY += spacingY
            }
        }
    }
}
