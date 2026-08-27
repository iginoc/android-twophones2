package com.igino.twophones

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.*
import android.content.pm.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.*
import android.media.AudioAttributes
import android.media.SoundPool
import android.net.wifi.WifiManager
import android.net.wifi.p2p.*
import android.os.*
import android.util.DisplayMetrics
import android.view.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.navigation.NavigationView
import java.io.IOException
import java.net.*
import java.util.*
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.abs
import kotlin.system.exitProcess

class MainActivity : AppCompatActivity(), SensorEventListener {

    private val MY_UUID: UUID = UUID.fromString("8ce255c0-200a-11e0-ac64-0800200c9a66")
    private val NAME = "TwoPhones"

    private lateinit var bluetoothAdapter: BluetoothAdapter
    private lateinit var wifiP2pManager: WifiP2pManager
    private lateinit var wifiChannel: WifiP2pManager.Channel
    private var multicastLock: WifiManager.MulticastLock? = null

    private var isWifiMode = false
    private var wifiServerThread: WifiServerThread? = null
    private val discoveredLanDevices = Collections.synchronizedMap(mutableMapOf<String, String>())
    private var udpDiscoveryThread: Thread? = null

    private val wifiReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION) {
                val ni = intent.getParcelableExtra<android.net.NetworkInfo>(WifiP2pManager.EXTRA_NETWORK_INFO)
                if (ni?.isConnected == true) {
                    wifiP2pManager.requestConnectionInfo(wifiChannel) { info ->
                        if (info.groupFormed && info.groupOwnerAddress != null) {
                            if (info.isGroupOwner) {
                                if (wifiServerThread == null) { wifiServerThread = WifiServerThread(); wifiServerThread?.start() }
                            } else {
                                WifiConnectThread(info.groupOwnerAddress.hostAddress).start()
                            }
                        }
                    }
                }
            }
        }
    }

    private lateinit var redBall: View
    private var greenBall: View? = null
    private lateinit var mainLayout: ConstraintLayout
    private lateinit var bottomBar: View
    private lateinit var drawerLayout: DrawerLayout
    private lateinit var navView: NavigationView
    private lateinit var btnHamburger: ImageButton
    private val connectedThreads = Collections.synchronizedList(mutableListOf<ThreadInterface>())
    private var serverThread: AcceptThread? = null

    interface ThreadInterface {
        fun write(b: ByteArray)
        fun cancel()
    }

    private var screenWidth = 0
    private var screenHeight = 0
    private var currentGame: String? = null

    // Snake
    private val localSnake = mutableListOf<View>()
    private val remoteSnake = mutableListOf<View>()
    private val gridLines = mutableListOf<View>()
    private val drawViews = mutableListOf<View>()
    private val snakeSize = 60; val snakeLength = 8
    private enum class Direction { STILL, UP, DOWN, LEFT, RIGHT }
    private var localDirection = Direction.STILL
    private val gameHandler = Handler(Looper.getMainLooper())
    private var gameRunnable: Runnable? = null
    private val moveSpeed = 20f

    // Pong
    private var localPaddle: View? = null; var remotePaddle: View? = null; var ball: View? = null
    private var ballSpeedX = 15f; var ballSpeedY = 15f; val paddleWidth = 40; val paddleHeight = 250
    private var localPongScore = 0; var remotePongScore = 0; var pongScoreView: TextView? = null

    // Navi
    private var naviView: NaviView? = null
    private var myShips = Array(10) { IntArray(10) }; var shipIdToSize = mutableMapOf<Int, Int>()
    private var myShots = Array(10) { IntArray(10) }; var opponentShots = Array(10) { IntArray(10) }
    private var computerShips = Array(10) { IntArray(10) }; var computerShipIdToSize = mutableMapOf<Int, Int>()
    private var opponentSunkShips = mutableListOf<Int>(); var sunkShipsRects = mutableListOf<Rect>()
    private var isNaviPlacing = true; val shipSizes = intArrayOf(4, 3, 3, 2, 2, 2, 1, 1, 1, 1)
    private var currentShipIndex = 0; var isHorizontal = true; var totalSegments = 20
    private var isNaviMyTurn = false; var naviStatusTextView: TextView? = null; var btnRotate: Button? = null

    // Chess
    private var chessView: ChessView? = null; var playerColor: String = "WHITE"
    private var chessBoard = Array(8) { arrayOfNulls<String>(8) }; var currentTurnColor: String = "WHITE"
    private var selectedRow: Int = -1; var selectedCol: Int = -1; var chessCursorRow: Int = 0; var chessCursorCol: Int = 0
    private var chessStatusTextView: TextView? = null; val whiteCaptured = mutableListOf<String>(); val blackCaptured = mutableListOf<String>()
    private var isChessGameOver = false; var serverWasWhiteLastTime = false; var chessDifficulty = 1; private var isChessSameScreen = false
    private val chessMoves = mutableListOf<String>()
    private var chessCursorOnLeft = false
    private var selectionButtonIndex = 0; var isSelectionActive = true; var isChessReplaying = false
    private var whiteKingMoved = false; var whiteRookA1Moved = false; var whiteRookH1Moved = false; var blackKingMoved = false; var blackRookA8Moved = false; var blackRookH8Moved = false; var enPassantSquare: Pair<Int, Int>? = null
    private var isDragging = false; var dragX = 0f; var dragY = 0f; var animatingPiece: String? = null
    private var animStartRow = -1; var animStartCol = -1; var animEndRow = -1; var animEndCol = -1; var animProgress = 1f 
    private var animatingCapturedPiece: String? = null; var animCapturedStartX = 0f; var animCapturedStartY = 0f; var animCapturedTargetX = 0f; var animCapturedTargetY = 0f; var animCapturedProgress = 1f
    private val animDuration = 600L; private val slowAnimDuration = 1500L; var animStartTime = 0L; var capturedAnimStartTime = 0L

    private lateinit var sensorManager: SensorManager; var gyroscope: Sensor? = null
    private var assignedSide: String? = null; var lastPaddleUpdate = 0L; var smoothedTiltY = 0f; private val filterAlpha = 0.2f
    private var isServer = false; var isSinglePlayer = false; var downX = 0f; var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isTV = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        if (!isTV) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        setContentView(R.layout.activity_main)

        val audioAttrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        soundPool = SoundPool.Builder().setMaxStreams(5).setAudioAttributes(audioAttrs).build()
        soundLaser = soundPool.load(this, R.raw.laser, 1)
        soundLaunch = soundPool.load(this, R.raw.launch, 1)

        mainLayout = findViewById(R.id.gameArea); bottomBar = findViewById(R.id.bottomBar); drawerLayout = findViewById(R.id.drawerLayout)
        navView = findViewById(R.id.navView); btnHamburger = findViewById(R.id.btnHamburger); redBall = findViewById(R.id.redBall)
        
        if (isTV) mainLayout.setBackgroundColor(Color.BLACK) else mainLayout.setBackgroundColor(Color.WHITE)

        setupNavigationDrawer()
        drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) { 
                if (currentGame == "Scacchi") { chessCursorOnLeft = true; chessView?.invalidate() }
                navView.requestFocus()
            }
            override fun onDrawerClosed(drawerView: View) { 
                if (currentGame == "Scacchi") { 
                    chessCursorOnLeft = false; chessView?.invalidate() 
                    mainLayout.requestFocus()
                } 
            }
        })
        drawerLayout.openDrawer(Gravity.LEFT)
        
        btnHamburger.setOnClickListener { 
            if (currentGame == "Scacchi") setupChessControls()
            drawerLayout.openDrawer(Gravity.LEFT) 
        }
        findViewById<Button>(R.id.btnExit).setOnClickListener { finishAndRemoveTask(); exitProcess(0) }

        mainLayout.post { screenWidth = mainLayout.width; screenHeight = mainLayout.height }
        mainLayout.setOnTouchListener { _, event -> handleTouch(event); true }
        mainLayout.isFocusable = true; mainLayout.isFocusableInTouchMode = true

        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter() ?: null as BluetoothAdapter
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        wifiP2pManager = getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
        wifiChannel = wifiP2pManager.initialize(this, mainLooper, null)
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicastLock = wifiManager.createMulticastLock("TwoPhonesDiscovery").apply { setReferenceCounted(true) }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawerLayout.isDrawerOpen(Gravity.LEFT)) {
                    drawerLayout.closeDrawer(Gravity.LEFT)
                } else if (currentGame != "Scacchi") {
                    setupNavigationDrawer()
                    drawerLayout.openDrawer(Gravity.LEFT)
                }
            }
        })
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_ACCELEROMETER) {
            val tiltY = event.values[1]; smoothedTiltY = smoothedTiltY * (1 - filterAlpha) + tiltY * filterAlpha
            val now = System.currentTimeMillis()
            if (now - lastPaddleUpdate > 20 && currentGame == "Pong") {
                val side = assignedSide ?: if (isSinglePlayer) "LEFT" else null
                if (side != null) {
                    val p = if (side == "LEFT") localPaddle else remotePaddle
                    p?.let {
                        val sensitivity = 1.5f; var targetY = (screenHeight / 2f) + (smoothedTiltY * (screenHeight / 10f) * sensitivity) - (paddleHeight / 2f)
                        targetY = targetY.coerceIn(0f, screenHeight.toFloat() - paddleHeight.toFloat())
                        it.y = targetY; broadcast("PONG_PADDLE:${it.y / screenHeight};")
                    }
                }
                lastPaddleUpdate = now
            }
        }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (drawerLayout.isDrawerOpen(Gravity.LEFT)) return super.onKeyDown(keyCode, event)
        if (currentGame == "Scacchi") {
            if (keyCode == 185) {
                setupChessControls()
                drawerLayout.openDrawer(Gravity.LEFT)
                return true
            }
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> { if (chessCursorRow > 0) chessCursorRow--; chessView?.invalidate(); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { if (chessCursorRow < 7) chessCursorRow++; chessView?.invalidate(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { 
                    if (chessCursorCol > 0) chessCursorCol--
                    chessView?.invalidate(); return true 
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (chessCursorCol < 7) chessCursorCol++; chessView?.invalidate(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (isChessGameOver || isChessReplaying || (!isChessSameScreen && playerColor != currentTurnColor) || animProgress < 1f) return true
                    val ar = if (playerColor == "BLACK") 7 - chessCursorRow else chessCursorRow
                    val ac = if (playerColor == "BLACK") 7 - chessCursorCol else chessCursorCol
                    if (selectedRow == -1) { 
                        val p = chessBoard[ar][ac]
                        val isMyTurnColor = if (isChessSameScreen) p?.startsWith(if (currentTurnColor == "WHITE") "W" else "B") == true else p?.startsWith(if (playerColor == "WHITE") "W" else "B") == true
                        if (p != null && isMyTurnColor) { selectedRow = ar; selectedCol = ac } 
                    }
                    else { if (isValidChessMove(selectedRow, selectedCol, ar, ac, chessBoard)) { if (!isSinglePlayer && !isChessSameScreen) broadcast("CHESS_MOVE:$selectedRow,$selectedCol,$ar,$ac;"); moveChessPiece(selectedRow, selectedCol, ar, ac, animate = true) }; selectedRow = -1; selectedCol = -1 }
                    chessView?.invalidate(); return true
                }
            }
        } else if (currentGame == "Jetpack") {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_BUTTON_A -> { jetpacVelY = jetpacThrust; return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { jetpacPlayerX = (jetpacPlayerX - 15f + screenWidth) % screenWidth; jetpacPlayerFacingRight = false; return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { jetpacPlayerX = (jetpacPlayerX + 15f) % screenWidth; jetpacPlayerFacingRight = true; return true }
                KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_R1 -> { shootJetpacBullet(); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent?): Boolean {
        if (currentGame == "Jetpack" && event != null && event.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK) {
            val x = event.getAxisValue(MotionEvent.AXIS_X)
            val y = event.getAxisValue(MotionEvent.AXIS_Y)
            if (abs(x) > 0.2f) {
                jetpacPlayerX = (jetpacPlayerX + x * 15f + screenWidth) % screenWidth
                jetpacPlayerFacingRight = x > 0
            }
            if (y < -0.5f) jetpacVelY = jetpacThrust
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun shootJetpacBullet() {
        val bx = if (jetpacPlayerFacingRight) jetpacPlayerX + 50 else jetpacPlayerX - 10
        jetpacBullets.add(PointF(bx, jetpacPlayerY + 40))
        jetpacBulletVels.add(PointF(if (jetpacPlayerFacingRight) 20f else -20f, 0f))
        soundPool.play(soundLaser, 0.5f, 0.5f, 0, 0, 1f)
    }

    override fun onPause() { super.onPause(); sensorManager.unregisterListener(this); try { unregisterReceiver(wifiReceiver) } catch (e: Exception) {}; try { if (multicastLock?.isHeld == true) multicastLock?.release() } catch (e: Exception) {} }
    override fun onResume() { super.onResume(); registerReceiver(wifiReceiver, IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)); try { multicastLock?.acquire() } catch (e: Exception) {} }
    override fun onDestroy() { super.onDestroy(); stopGameLoop(); synchronized(connectedThreads) { connectedThreads.forEach { it.cancel() } }; sensorManager.unregisterListener(this) }

    private fun returnToMainMenu() { 
        runOnUiThread { 
            currentGame = null; isChessSameScreen = false; clearAllGameViews(); setupNavigationDrawer()
            val isTV = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            btnHamburger.visibility = if (isTV) View.GONE else View.VISIBLE
            btnHamburger.isFocusable = !isTV; btnHamburger.isFocusableInTouchMode = !isTV
            drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
            drawerLayout.openDrawer(Gravity.LEFT) 
        } 
    }
    private fun shareChessGame() { val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date()); val cnt = "Partita Scacchi - $ts\n\n" + chessMoves.joinToString("\n"); val intent = Intent().apply { action = Intent.ACTION_SEND; putExtra(Intent.EXTRA_TEXT, cnt); type = "text/plain" }; startActivity(Intent.createChooser(intent, "Condividi...")); returnToMainMenu() }
    private fun saveChessGameToDownloads() {
        val isCheck = isKingInCheck(currentTurnColor, chessBoard)
        val hasMoves = getAllLegalMoves(currentTurnColor, chessBoard).isNotEmpty()
        val isMate = isCheck && !hasMoves
        val isStalemate = !isCheck && !hasMoves
        val isIM = checkInsufficientMaterial()
        val prefix = when {
            isMate -> "Matto"
            isStalemate || isIM -> "Patta"
            else -> "scacchi"
        }
        val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val name = "${prefix}_$ts.txt"; val cnt = "Partita Scacchi - $ts\n\n" + chessMoves.joinToString("\n"); try { val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); if (!dir.exists()) dir.mkdirs(); val f = java.io.File(dir, name); f.writeText(cnt); android.media.MediaScannerConnection.scanFile(this, arrayOf(f.absolutePath), null, null); Toast.makeText(this, "Salvata in Download", Toast.LENGTH_SHORT).show() } catch (e: Exception) { try { java.io.File(getExternalFilesDir(null), name).writeText(cnt) } catch (e2: Exception) {} }
    }

    private fun setupNavigationDrawer() {
        val isTV = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        btnHamburger.visibility = if (isTV) View.GONE else View.VISIBLE
        navView.visibility = View.VISIBLE; val menu = navView.menu; menu.clear()

        if (currentGame == "Scacchi") {
            setupChessControls()
            return
        } else if (currentGame == "Jetpack") {
            menu.add("<< BACK (Menu Principale)").setOnMenuItemClickListener {
                drawerLayout.closeDrawers()
                returnToMainMenu()
                true
            }
        } else {
            val gc = menu.addSubMenu("Collegamento")

            gc.add("2 Giocatori (Bluetooth)").setOnMenuItemClickListener { isSinglePlayer = false; isWifiMode = false; drawerLayout.closeDrawers(); setupBluetooth(); updateUIForRole(); true }
            gc.add("2 Giocatori (LAN)").setOnMenuItemClickListener { isSinglePlayer = false; isWifiMode = true; drawerLayout.closeDrawers(); if (wifiServerThread == null) { wifiServerThread = WifiServerThread(); wifiServerThread?.start() }; startLanDiscovery(); updateUIForRole(); true }
            val gg = menu.addSubMenu("Giochi")
            listOf("Pallina", "Snake", "Navi", "Pong", "Jetpack", "Scacchi").forEach { name -> gg.add(name).setOnMenuItemClickListener { drawerLayout.closeDrawers(); if (isSinglePlayer) { when (name) { "Pallina" -> startRedBallGame(); "Snake" -> startSnakeGame(); "Navi" -> startNaviGame(); "Pong" -> startPongGame(); "Jetpack" -> startJetpacGame(); "Scacchi" -> startChessGame(true) } } else broadcast("GAME_REQ:$name;"); true } }
            val sg = menu.addSubMenu("Scacchi")
            sg.add("Giocatore Singolo").setOnMenuItemClickListener { isSinglePlayer = true; isServer = true; isChessSameScreen = false; playerColor = "WHITE"; drawerLayout.closeDrawers(); startChessGame(true); updateUIForRole(); true }
            sg.add("2 Giocatori (Stesso Schermo)").setOnMenuItemClickListener { isSinglePlayer = false; isServer = true; isChessSameScreen = true; playerColor = "WHITE"; drawerLayout.closeDrawers(); startChessGame(true); updateUIForRole(); true }
        }
        menu.add("Esci").setOnMenuItemClickListener { finishAndRemoveTask(); exitProcess(0) }
    }

    private fun getGatewayIp(): String { val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager; val ip = wm.dhcpInfo.gateway; return if (ip == 0) "192.168.43.1" else String.format("%d.%d.%d.%d", ip and 0xff, ip shr 8 and 0xff, ip shr 16 and 0xff, ip shr 24 and 0xff) }

    private fun updateUIForRole() {
        runOnUiThread {
            drawerLayout.openDrawer(Gravity.LEFT)
        }
    }

    private var deviceListDialog: AlertDialog? = null

    @SuppressLint("MissingPermission")
    private fun setupBluetooth() {
        if (isSinglePlayer) return
        val paired = bluetoothAdapter.bondedDevices
        val ns = mutableListOf<String>()
        val ds = mutableListOf<BluetoothDevice>()
        paired?.forEach { ns.add(it.name ?: "Unknown"); ds.add(it) }
        
        runOnUiThread {
            deviceListDialog?.dismiss()
            deviceListDialog = AlertDialog.Builder(this)
                .setTitle("Seleziona Dispositivo Bluetooth")
                .setItems(ns.toTypedArray()) { _, p -> ConnectThread(ds[p]).start() }
                .setNegativeButton("Annulla", null)
                .show()
        }
        serverThread = AcceptThread()
        serverThread?.start()
    }
    private inner class ConnectThread(private val d: BluetoothDevice) : Thread() { @SuppressLint("MissingPermission") override fun run() { val s: BluetoothSocket? = try { d.createRfcommSocketToServiceRecord(MY_UUID) } catch (e: Exception) { null }; try { s?.connect(); s?.let { manageConnectedSocket(it, false) } } catch (e: Exception) { try { s?.close() } catch (e2: Exception) {} } } }
    @SuppressLint("MissingPermission")
    private fun setupWifiP2p() { runOnUiThread { }; wifiP2pManager.discoverPeers(wifiChannel, object : WifiP2pManager.ActionListener { override fun onSuccess() {}; override fun onFailure(r: Int) {} }) }

    private fun startLanDiscovery() {
        discoveredLanDevices.clear(); udpDiscoveryThread?.interrupt(); udpDiscoveryThread = Thread {
            val s = try { DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(8889)) } } catch (e: Exception) { null }
            s?.let { ds ->
                ds.broadcast = true; ds.soTimeout = 3000; val bc = Thread {
                    try { val os = DatagramSocket(); os.broadcast = true; val msg = "DISCOVERY_REQ:${Build.MODEL}".toByteArray()
                        while (!Thread.currentThread().isInterrupted && isWifiMode && currentGame == null) {
                            try { os.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), 8889)) } catch(e:Exception){}
                            try {
                                val ifs = NetworkInterface.getNetworkInterfaces()
                                while (ifs.hasMoreElements()) {
                                    val i = ifs.nextElement(); if (i.isLoopback || !i.isUp) continue
                                    for (ia in i.interfaceAddresses) {
                                        val ad = ia.address.hostAddress; if (ad != null && ad.contains(".") && !ad.startsWith("127.")) {
                                            val sn = ad.substringBeforeLast("."); for (idx in 1..254) { try { os.send(DatagramPacket(msg, msg.size, InetAddress.getByName("$sn.$idx"), 8889)) } catch (e: Exception) {} }
                                        }
                                    }
                                }
                            } catch (e: Exception) {}
                            Thread.sleep(4000)
                        }
                        os.close()
                    } catch (e: Exception) {}
                }; bc.start(); val buf = ByteArray(1024)
                while (!Thread.currentThread().isInterrupted && isWifiMode && currentGame == null) {
                    try { val p = DatagramPacket(buf, buf.size); ds.receive(p); val msg = String(p.data, 0, p.length); val ip = p.address.hostAddress ?: ""
                        if (msg.startsWith("DISCOVERY_REQ:")) { discoveredLanDevices[ip] = msg.substring(14); val res = "DISCOVERY_RES:${Build.MODEL}".toByteArray(); ds.send(DatagramPacket(res, res.size, p.address, 8889)); refreshDeviceList() }
                        else if (msg.startsWith("DISCOVERY_RES:")) { discoveredLanDevices[ip] = msg.substring(14); refreshDeviceList() }
                    } catch (e: Exception) {}
                }; bc.interrupt(); ds.close()
            }
        }; udpDiscoveryThread?.start()
    }

    @SuppressLint("MissingPermission")
    private fun refreshDeviceList() {
        if (!isWifiMode || currentGame != null || isServer) return
        runOnUiThread {
            val ns = mutableListOf<String>()
            val acs = mutableListOf<() -> Unit>()
            synchronized(discoveredLanDevices) {
                discoveredLanDevices.forEach { (ip, n) ->
                    ns.add("$n ($ip)")
                    acs.add { isServer = false; WifiConnectThread(ip).start() }
                }
            }
            val gw = getGatewayIp()
            if (!discoveredLanDevices.containsKey(gw)) {
                ns.add("Server Hotspot ($gw)")
                acs.add { isServer = false; WifiConnectThread(gw).start() }
            }
            
            val isFirstTime = deviceListDialog == null || !deviceListDialog!!.isShowing
            if (isFirstTime) {
                deviceListDialog = AlertDialog.Builder(this)
                    .setTitle("Dispositivi in Rete")
                    .setItems(ns.toTypedArray()) { _, pos -> if (pos < acs.size) acs[pos].invoke() }
                    .setNegativeButton("Chiudi", null)
                    .show()
            } else {
                // Aggiornamento dinamico non banale con setItems, ma mostriamo i nuovi risultati
                // riaprendo il dialogo se necessario o semplicemente aspettando che l'utente lo riapra
                // Per semplicità, se è già aperto lasciamo quello (UDP continua in background)
            }
        }
    }

    private inner class WifiServerThread : Thread() { override fun run() { var ss: ServerSocket? = null; try { ss = ServerSocket(); ss.reuseAddress = true; ss.bind(InetSocketAddress(8888)); while (!isInterrupted) { val s = ss.accept(); manageWifiSocket(s, true) } } catch (e: IOException) {} finally { try { ss?.close() } catch (e: Exception) {} } } }
    private inner class WifiConnectThread(val h: String) : Thread() { override fun run() { val s = Socket(); try { s.reuseAddress = true; s.connect(InetSocketAddress(h, 8888), 3000); manageWifiSocket(s, false) } catch (e: IOException) { runOnUiThread { Toast.makeText(this@MainActivity, "Fallito $h", Toast.LENGTH_LONG).show() }; try { s.close() } catch (e2: Exception) {} } } }

    private fun manageWifiSocket(s: Socket, a: Boolean) {
        isServer = a
        if (a) assignedSide = "RIGHT"
        runOnUiThread {
            deviceListDialog?.dismiss()
            Toast.makeText(this, "WiFi OK!", Toast.LENGTH_SHORT).show()
            updateUIForRole()
        }
        val t = WifiConnectedThread(s)
        connectedThreads.add(t)
        t.start()
        if (isServer) {
            val side = "RIGHT"
            t.write("ASSIGN_SIDE:$side;".toByteArray())
        }
    }
    private fun manageConnectedSocket(s: BluetoothSocket, a: Boolean) {
        isServer = a
        if (a) assignedSide = "RIGHT"
        runOnUiThread {
            deviceListDialog?.dismiss()
            Toast.makeText(this, "BT OK!", Toast.LENGTH_SHORT).show()
            updateUIForRole()
        }
        val t = ConnectedThread(s)
        connectedThreads.add(t)
        t.start()
        if (isServer) {
            val side = "RIGHT"
            t.write("ASSIGN_SIDE:$side;".toByteArray())
        }
    }
    private fun stopGameLoop() { gameRunnable?.let { gameHandler.removeCallbacks(it) }; gameRunnable = null }
    private fun startRedBallGame() { runOnUiThread { stopGameLoop(); currentGame = "Pallina"; clearAllGameViews(); mainLayout.post { val isTV = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK); if (isTV) mainLayout.setBackgroundColor(Color.BLACK) else mainLayout.setBackgroundColor(Color.WHITE); bottomBar.visibility = View.GONE; btnHamburger.visibility = View.GONE } } }

    private fun clearAllGameViews() {
        stopGameLoop(); val isTV = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK); if (isTV) mainLayout.setBackgroundColor(Color.BLACK) else mainLayout.setBackgroundColor(Color.WHITE); isChessReplaying = false
        localSnake.forEach { mainLayout.removeView(it) }; localSnake.clear(); remoteSnake.forEach { mainLayout.removeView(it) }; remoteSnake.clear()
        gridLines.forEach { mainLayout.removeView(it) }; gridLines.clear(); drawViews.forEach { mainLayout.removeView(it) }; drawViews.clear()
        greenBall?.let { mainLayout.removeView(it) }; greenBall = null; localPaddle?.let { mainLayout.removeView(it) }; localPaddle = null; remotePaddle?.let { mainLayout.removeView(it) }; remotePaddle = null
        ball?.let { mainLayout.removeView(it) }; ball = null; pongScoreView?.let { mainLayout.removeView(it) }; pongScoreView = null
        chessView?.let { mainLayout.removeView(it) }; chessView = null; chessStatusTextView?.let { mainLayout.removeView(it) }; chessStatusTextView = null
        naviView?.let { mainLayout.removeView(it) }; naviView = null
        jetpacView?.let { mainLayout.removeView(it) }; jetpacView = null
        naviStatusTextView?.let { mainLayout.removeView(it) }; naviStatusTextView = null; btnRotate?.let { mainLayout.removeView(it) }; btnRotate = null
        sunkShipsRects.clear(); redBall.visibility = View.GONE; sensorManager.unregisterListener(this)
        if (currentGame == null) {
            bottomBar.visibility = View.GONE
            val isTV = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            btnHamburger.visibility = if (isTV) View.GONE else View.VISIBLE
            drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
        }
    }

    private fun startGameLoop() {
        gameRunnable = object : Runnable {
            override fun run() {
                if (currentGame == "Snake") {
                    if (localDirection == Direction.STILL) { gameHandler.postDelayed(this, 30); return }
                    var nx = localSnake[0].x; var ny = localSnake[0].y
                    when (localDirection) {
                        Direction.UP -> ny -= moveSpeed; Direction.DOWN -> ny += moveSpeed; Direction.LEFT -> nx -= moveSpeed; Direction.RIGHT -> nx += moveSpeed; else -> {}
                    }
                    if (nx < 0 || nx > screenWidth - snakeSize || ny < 0 || ny > screenHeight - snakeSize) {
                        currentGame = null; broadcast("SNAKE_WIN;"); showGameOverSnake(false, "Fuori campo!"); return
                    }
                    val hr = Rect(nx.toInt(), ny.toInt(), (nx + snakeSize).toInt(), (ny + snakeSize).toInt())
                    for (p in remoteSnake) if (p.visibility == View.VISIBLE && Rect.intersects(hr, Rect(p.x.toInt(), p.y.toInt(), (p.x + snakeSize).toInt(), (p.y + snakeSize).toInt()))) {
                        currentGame = null; broadcast("SNAKE_WIN;"); showGameOverSnake(false, "Scontro!"); return
                    }
                    updateSnakePosition(localSnake, nx, ny)
                    broadcast("G2_MOVE:${nx / screenWidth},${ny / screenHeight};")
                } else if (currentGame == "Pong" && isServer) {
                    updatePongBallServer()
                    if (isSinglePlayer) updatePongAi()
                } else if (currentGame == "Jetpack") {
                    updateJetpac()
                }
                if (currentGame != null) gameHandler.postDelayed(this, 30)
            }
        }
        gameHandler.post(gameRunnable!!)
    }

    private fun handleTouch(event: MotionEvent) {
        if (currentGame != null && bottomBar.visibility == View.VISIBLE) bottomBar.visibility = View.GONE
        if (currentGame == null || currentGame == "Pallina") { if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) { val c = if (isServer) Color.RED else Color.BLUE; createDot(event.x, event.y, c); broadcast("DRAW:${event.x / screenWidth},${event.y / screenHeight};") } }
        else if (currentGame == "Scacchi") handleChessTouch(event)
        else if (currentGame == "Navi") handleNaviTouch(event)
        else if (currentGame == "Snake") handleSnakeSwipe(event)
        else if (currentGame == "Jetpack") {
            if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
                if (event.y < jetpacPlayerY) jetpacVelY = jetpacThrust
                if (event.x < jetpacPlayerX) jetpacPlayerX -= 10f else jetpacPlayerX += 10f
                jetpacPlayerX = (jetpacPlayerX + screenWidth) % screenWidth
            }
        }
    }

    private fun handleChessTouch(event: MotionEvent) {
        if (isChessGameOver || isChessReplaying || (!isChessSameScreen && playerColor != currentTurnColor) || animProgress < 1f) return
        val w = chessView?.width?.toFloat() ?: 0f; val h = chessView?.height?.toFloat() ?: 0f; val bs = if (w < h) w else h; val cs = bs / 8; val ox = (w - bs) / 2; val oy = (h - bs) / 2
        val col = ((event.x - ox) / cs).toInt(); val row = ((event.y - oy) / cs).toInt(); val actualRow = if (playerColor == "BLACK") 7 - row else row; val actualCol = if (playerColor == "BLACK") 7 - col else col
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (col in 0..7 && row in 0..7) {
                    val p = chessBoard[actualRow][actualCol]
                    val isMyTurnColor = if (isChessSameScreen) p?.startsWith(if (currentTurnColor == "WHITE") "W" else "B") == true else p?.startsWith(if (playerColor == "WHITE") "W" else "B") == true
                    if (p != null && isMyTurnColor) {
                        selectedRow = actualRow; selectedCol = actualCol; isDragging = true; dragX = event.x; dragY = event.y
                    } else { selectedRow = -1; selectedCol = -1; isDragging = false }
                } else { selectedRow = -1; selectedCol = -1; isDragging = false }
                chessView?.invalidate()
            }
            MotionEvent.ACTION_MOVE -> if (isDragging) { dragX = event.x; dragY = event.y; chessView?.invalidate() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    isDragging = false
                    if (event.action == MotionEvent.ACTION_UP && col in 0..7 && row in 0..7 && (actualRow != selectedRow || actualCol != selectedCol)) {
                        if (isValidChessMove(selectedRow, selectedCol, actualRow, actualCol, chessBoard)) {
                            if (!isChessSameScreen) broadcast("CHESS_MOVE:$selectedRow,$selectedCol,$actualRow,$actualCol;")
                            moveChessPiece(selectedRow, selectedCol, actualRow, actualCol, animate = false)
                        }
                    }
                }
                selectedRow = -1; selectedCol = -1; chessView?.invalidate()
            }
        }
    }

    private fun updateChessStatus() {
        val sv = chessStatusTextView ?: return
        runOnUiThread { try { if (currentGame != "Scacchi") return@runOnUiThread; val isCheck = isKingInCheck(currentTurnColor, chessBoard); val hasMoves = getAllLegalMoves(currentTurnColor, chessBoard).isNotEmpty(); val isMate = isCheck && !hasMoves; val isStalemate = !isCheck && !hasMoves; val isIM = checkInsufficientMaterial(); val isDraw = isStalemate || isIM; if (isMate || isDraw) isChessGameOver = true; sv.text = when { isMate -> "SCACCO MATTO!\n" + if (isChessSameScreen) (if (currentTurnColor == "WHITE") "Vince il Nero!" else "Vince il Bianco!") else (if (currentTurnColor == playerColor) "Hai Perso!" else "Hai Vinto!"); isStalemate -> "STALLO!\nLa partita è PATTA"; isIM -> "PATTA!\nMateriale insufficiente"; isChessSameScreen -> { val turn = if (currentTurnColor == "WHITE") "Tocca al Bianco" else "Tocca al Nero"; if (isCheck) "SCACCO! $turn" else turn }; isCheck -> "SCACCO! " + (if (currentTurnColor == playerColor) "Tocca a te" else if (isSinglePlayer) "Tocca all'IA" else "Tocca all'avversario"); playerColor == currentTurnColor -> "Tocca a te"; else -> if (isSinglePlayer) "Tocca all'IA" else "Tocca all'avversario" }; val lp = sv.layoutParams as? ConstraintLayout.LayoutParams; if (lp != null && screenWidth > 0 && screenHeight > 0) { if (isChessSameScreen) { lp.width = ConstraintLayout.LayoutParams.MATCH_PARENT; lp.startToStart = ConstraintLayout.LayoutParams.PARENT_ID; lp.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID; if (currentTurnColor == "WHITE") { lp.topToTop = -1; lp.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID; lp.bottomMargin = 40; lp.topMargin = 0; sv.rotation = 0f } else { lp.topToTop = ConstraintLayout.LayoutParams.PARENT_ID; lp.bottomToBottom = -1; lp.topMargin = 40; lp.bottomMargin = 0; sv.rotation = 180f } } else if (screenWidth > screenHeight) { val bs = screenHeight.toFloat(); val ox = (screenWidth - bs) / 2; lp.width = if (ox > 0) ox.toInt() else 200; lp.topToTop = ConstraintLayout.LayoutParams.PARENT_ID; lp.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID; lp.startToStart = ConstraintLayout.LayoutParams.PARENT_ID; lp.endToEnd = -1; lp.topMargin = 0; lp.bottomMargin = 200; sv.rotation = 0f } else { lp.width = ConstraintLayout.LayoutParams.MATCH_PARENT; lp.topToTop = ConstraintLayout.LayoutParams.PARENT_ID; lp.bottomToBottom = -1; lp.startToStart = ConstraintLayout.LayoutParams.PARENT_ID; lp.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID; lp.topMargin = 20; lp.bottomMargin = 0; sv.rotation = 0f }; sv.layoutParams = lp }; val isTV = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK); sv.setTextColor(if (isMate || isCheck || isDraw) Color.RED else if (isTV) Color.WHITE else Color.BLACK); if (isMate || isCheck || isDraw) { sv.textSize = 45f; sv.setTypeface(null, Typeface.BOLD) } else { sv.textSize = 35f; sv.setTypeface(null, Typeface.NORMAL) } } catch (e: Exception) {} }
    }

    private fun checkInsufficientMaterial(): Boolean { val ps = mutableListOf<String>(); for (r in 0..7) for (c in 0..7) chessBoard[r][c]?.let { ps.add(it) }; if (ps.size <= 2) return true; if (ps.size == 3) { val o = ps.find { !it.endsWith("KING") }; if (o?.endsWith("KNIGHT") == true || o?.endsWith("BISHOP") == true) return true }; return false }
    private fun isKingInCheck(color: String, board: Array<Array<String?>>): Boolean { var kr = -1; var kc = -1; val kn = if (color == "WHITE") "W_KING" else "B_KING"; for (r in 0..7) for (c in 0..7) if (board[r][c] == kn) { kr = r; kc = c }; if (kr == -1) return false; val oc = if (color == "WHITE") "BLACK" else "WHITE"; return isSquareUnderAttack(kr, kc, oc, board) }
    private fun isSquareUnderAttack(r: Int, c: Int, ac: String, b: Array<Array<String?>>): Boolean { val ap = if (ac == "WHITE") "W" else "B"; for (row in 0..7) for (col in 0..7) { val p = b[row][col]; if (p != null && p.startsWith(ap)) { if (p.endsWith("PAWN")) { val d = if (p.startsWith("W")) -1 else 1; if (abs(c - col) == 1 && r - row == d) return true } else if (p.endsWith("KING")) { if (abs(r - row) <= 1 && abs(c - col) <= 1) return true } else if (isValidBasicMove(row, col, r, c, b, ignoreCheck = true)) return true } }; return false }
    private fun isValidChessMove(fr: Int, fc: Int, tr: Int, tc: Int, b: Array<Array<String?>>): Boolean { if (!isValidBasicMove(fr, fc, tr, tc, b)) return false; val p = b[fr][fc] ?: return false; val t = b[tr][tc]; val cl = if (p.startsWith("W")) "WHITE" else "BLACK"; var epc: String? = null; var epr = -1; if (p.endsWith("PAWN") && t == null && fc != tc) { epr = if (p.startsWith("W")) 3 else 4; epc = b[epr][tc]; b[epr][tc] = null }; b[tr][tc] = p; b[fr][fc] = null; val ic = isKingInCheck(cl, b); b[fr][fc] = p; b[tr][tc] = t; if (epc != null) b[epr][tc] = epc; return !ic }
    private fun isValidBasicMove(fr: Int, fc: Int, tr: Int, tc: Int, b: Array<Array<String?>>, ignoreCheck: Boolean = false): Boolean { val p = b[fr][fc] ?: return false; val tp = b[tr][tc]; if (tp != null && tp.startsWith(p.take(1))) return false; val dr = tr - fr; val dc = tc - fc; val adr = abs(dr); val adc = abs(dc); return when (p.substring(2)) { "PAWN" -> { val d = if (p.startsWith("W")) -1 else 1; if (dc == 0) { if (dr == d && tp == null) true else if (dr == 2 * d && fr == (if (d == -1) 6 else 1) && tp == null && b[fr + d][fc] == null) true else false } else if (adc == 1 && dr == d) { if (tp != null) true else enPassantSquare?.let { it.first == tr && it.second == tc } ?: false } else false }; "ROOK" -> (dr == 0 || dc == 0) && isPathClear(fr, fc, tr, tc, b); "KNIGHT" -> (adr == 2 && adc == 1) || (adr == 1 && adc == 2); "BISHOP" -> adr == adc && isPathClear(fr, fc, tr, tc, b); "QUEEN" -> (dr == 0 || dc == 0 || adr == adc) && isPathClear(fr, fc, tr, tc, b); "KING" -> { if (adr <= 1 && adc <= 1) true else if (!ignoreCheck && dr == 0 && adc == 2) { val cl = if (p.startsWith("W")) "WHITE" else "BLACK"; val oc = if (cl == "WHITE") "BLACK" else "WHITE"; if (isKingInCheck(cl, b)) return false; if (dc == 2) { val rm = if (cl == "WHITE") whiteRookH1Moved else blackRookH8Moved; val km = if (cl == "WHITE") whiteKingMoved else blackKingMoved; !km && !rm && isPathClear(fr, fc, fr, 7, b) && !isSquareUnderAttack(fr, fc + 1, oc, b) } else { val rm = if (cl == "WHITE") whiteRookA1Moved else blackRookA8Moved; val km = if (cl == "WHITE") whiteKingMoved else blackKingMoved; !km && !rm && isPathClear(fr, fc, fr, 0, b) && !isSquareUnderAttack(fr, fc - 1, oc, b) } } else false }; else -> false } }
    private fun isPathClear(fr: Int, fc: Int, tr: Int, tc: Int, b: Array<Array<String?>>): Boolean { val sr = if (tr > fr) 1 else if (tr < fr) -1 else 0; val sc = if (tc > fc) 1 else if (tc < fc) -1 else 0; var r = fr + sr; var c = fc + sc; while (r != tr || c != tc) { if (b[r][c] != null) return false; r += sr; c += sc }; return true }
    private fun moveChessPiece(fr: Int, fc: Int, tr: Int, tc: Int, animate: Boolean) { val p = chessBoard[fr][fc] ?: return; val t = chessBoard[tr][tc] ?: (if (p.endsWith("PAWN") && Pair(tr, tc) == enPassantSquare) chessBoard[if (p.startsWith("W")) 3 else 4][tc] else null); if (t != null) { animatingCapturedPiece = t; val w = chessView?.width?.toFloat() ?: 0f; val h = chessView?.height?.toFloat() ?: 0f; val bs = if (w < h) w else h; val cs = bs / 8; val ox = (w - bs) / 2; val oy = (h - bs) / 2; val trw = if (p.endsWith("PAWN") && Pair(tr, tc) == enPassantSquare) (if (p.startsWith("W")) 3 else 4) else tr; animCapturedStartX = (if (playerColor == "BLACK") 7 - tc else tc) * cs + ox; animCapturedStartY = (if (playerColor == "BLACK") 7 - trw else trw) * cs + oy; val cl = if (t.startsWith("W")) whiteCaptured else blackCaptured; val csz = cs * 0.6f; if (screenWidth > screenHeight) { val cx = ox + bs + 20f; animCapturedTargetX = cx + (cl.size % 3) * csz; val sty = if (t.startsWith("W")) oy else oy + bs / 2f; animCapturedTargetY = sty + (cl.size / 3) * csz } else { animCapturedTargetX = ox + (cl.size % 8) * csz; animCapturedTargetY = oy + bs + 50f + (if (t.startsWith("W")) 0 else 1) * csz * 2.5f + (cl.size / 8) * csz }; animCapturedProgress = 0f; capturedAnimStartTime = System.currentTimeMillis(); if (p.endsWith("PAWN") && Pair(tr, tc) == enPassantSquare) chessBoard[trw][tc] = null else chessBoard[tr][tc] = null }; if (animate) { animProgress = 0f; animatingPiece = p; animStartRow = fr; animStartCol = fc; animEndRow = tr; animEndCol = tc; animStartTime = System.currentTimeMillis(); chessBoard[fr][fc] = null; val handler = Handler(Looper.getMainLooper()); handler.post(object : Runnable { override fun run() { val now = System.currentTimeMillis(); val el = now - animStartTime; animProgress = (el.toFloat() / animDuration).coerceAtMost(1f); val cp = animatingCapturedPiece; if (cp != null) { val cel = now - capturedAnimStartTime; animCapturedProgress = (cel.toFloat() / slowAnimDuration).coerceAtMost(1f); if (animCapturedProgress >= 1f) { if (cp.startsWith("W")) whiteCaptured.add(cp) else blackCaptured.add(cp); animatingCapturedPiece = null } }; chessView?.invalidate(); if (animProgress < 1f || (animatingCapturedPiece != null && animCapturedProgress < 1f)) handler.postDelayed(this, 16); if (animProgress >= 1f && animatingPiece != null) { finalizeMove(animatingPiece!!, animStartRow, animStartCol, animEndRow, animEndCol); animatingPiece = null } } }) } else { chessBoard[fr][fc] = null; if (t != null) { if (t.startsWith("W")) whiteCaptured.add(t) else blackCaptured.add(t); animatingCapturedPiece = null }; finalizeMove(p, fr, fc, tr, tc); chessView?.invalidate() } }
    private fun finalizeMove(p: String, fr: Int, fc: Int, tr: Int, tc: Int) { if (p.endsWith("KING") && abs(tc - fc) == 2) { val rr = if (p.startsWith("W")) 7 else 0; if (tc == 6) { chessBoard[rr][5] = chessBoard[rr][7]; chessBoard[rr][7] = null } else { chessBoard[rr][3] = chessBoard[rr][0]; chessBoard[rr][0] = null } }; var fp = p; if (p.endsWith("PAWN")) { if ((p.startsWith("W") && tr == 0) || (p.startsWith("B") && tr == 7)) fp = if (p.startsWith("W")) "W_QUEEN" else "B_QUEEN" }; chessBoard[tr][tc] = fp; if (!isChessReplaying) { val mn = "${'a' + fc}${8 - fr} -> ${'a' + tc}${8 - tr} ($p)"; chessMoves.add(mn) }; enPassantSquare = if (fp.endsWith("PAWN") && abs(tr - fr) == 2) Pair((fr + tr) / 2, fc) else null; if (fp == "W_KING") whiteKingMoved = true else if (fp == "B_KING") blackKingMoved = true else if (fp == "W_ROOK") { if (fc == 0) whiteRookA1Moved = true else if (fc == 7) whiteRookH1Moved = true } else if (fp == "B_ROOK") { if (fc == 0) blackRookA8Moved = true else if (fc == 7) blackRookH8Moved = true }; currentTurnColor = if (currentTurnColor == "WHITE") "BLACK" else "WHITE"; updateChessStatus(); chessView?.invalidate(); if (isSinglePlayer && currentTurnColor != playerColor && !isChessGameOver && !isChessReplaying) makeAiMove() }
    private fun getBestMoveMinimax(d: Int, aiColor: String): Pair<Pair<Int, Int>, Pair<Int, Int>> { val bc = deepCopyBoard(chessBoard); val ms = getAllLegalMoves(aiColor, bc).shuffled(); var bm: Pair<Pair<Int, Int>, Pair<Int, Int>>? = null; var bv = Double.NEGATIVE_INFINITY; val isAiWhite = aiColor == "WHITE"; for (m in ms) { val fp = bc[m.first.first][m.first.second]; val tp = bc[m.second.first][m.second.second]; bc[m.second.first][m.second.second] = fp; bc[m.first.first][m.first.second] = null; val v = minimax(d - 1, bc, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, false, isAiWhite); bc[m.first.first][m.first.second] = fp; bc[m.second.first][m.second.second] = tp; if (v > bv) { bv = v; bm = m } }; return bm ?: ms.random() }
    private fun minimax(d: Int, b: Array<Array<String?>>, al: Double, be: Double, mx: Boolean, aiIsWhite: Boolean): Double { if (d == 0) { val ev = evaluateBoard(b); return if (aiIsWhite) ev else -ev }; var cal = al; var cbe = be; val turnColor = if (mx == aiIsWhite) "WHITE" else "BLACK"; if (mx) { var bv = Double.NEGATIVE_INFINITY; for (m in getAllLegalMoves(if (aiIsWhite) "WHITE" else "BLACK", b)) { val fp = b[m.first.first][m.first.second]; val tp = b[m.second.first][m.second.second]; b[m.second.first][m.second.second] = fp; b[m.first.first][m.first.second] = null; val v = minimax(d - 1, b, cal, cbe, false, aiIsWhite); b[m.first.first][m.first.second] = fp; b[m.second.first][m.second.second] = tp; bv = maxOf(bv, v); cal = maxOf(cal, bv); if (cbe <= cal) break }; return bv } else { var bv = Double.POSITIVE_INFINITY; for (m in getAllLegalMoves(if (aiIsWhite) "BLACK" else "WHITE", b)) { val fp = b[m.first.first][m.first.second]; val tp = b[m.second.first][m.second.second]; b[m.second.first][m.second.second] = fp; b[m.first.first][m.first.second] = null; val v = minimax(d - 1, b, cal, cbe, true, aiIsWhite); b[m.first.first][m.first.second] = fp; b[m.second.first][m.second.second] = tp; bv = minOf(bv, v); cbe = minOf(cbe, bv); if (cbe <= cal) break }; return bv } }
    private fun evaluateBoard(b: Array<Array<String?>>): Double { var t = 0.0; val pP = arrayOf(intArrayOf(0,0,0,0,0,0,0,0), intArrayOf(50,50,50,50,50,50,50,50), intArrayOf(10,10,20,30,30,20,10,10), intArrayOf(5,5,10,25,25,10,5,5), intArrayOf(0,0,0,20,20,0,0,0), intArrayOf(5,-5,-10,0,0,-10,-5,5), intArrayOf(5,10,10,-20,-20,10,10,5), intArrayOf(0,0,0,0,0,0,0,0)); val nP = arrayOf(intArrayOf(-50,-40,-30,-30,-30,-30,-40,-50), intArrayOf(-40,-20,0,0,0,0,-20,-40), intArrayOf(-30,0,10,15,15,10,0,-30), intArrayOf(-30,5,15,20,20,15,5,-30), intArrayOf(-30,0,15,20,20,15,0,-30), intArrayOf(-30,5,10,15,15,10,5,-30), intArrayOf(-40,-20,0,5,5,0,-20,-40), intArrayOf(-50,-40,-30,-30,-30,-30,-40,-50)); for (r in 0..7) for (c in 0..7) { val p = b[r][c] ?: continue; val ty = p.substring(2); val iw = p.startsWith("W"); var v = when (ty) { "PAWN" -> 100.0 + (if (iw) pP[r][c] else pP[7-r][c]); "KNIGHT" -> 320.0 + (if (iw) nP[r][c] else nP[7-r][c]); "BISHOP" -> 330.0; "ROOK" -> 500.0; "QUEEN" -> 900.0; "KING" -> 20000.0; else -> 0.0 }; if (iw) t += v else t -= v }; return t }
    private fun getAllLegalMoves(c: String, b: Array<Array<String?>>): List<Pair<Pair<Int, Int>, Pair<Int, Int>>> { val lm = mutableListOf<Pair<Pair<Int, Int>, Pair<Int, Int>>>(); for (row in 0..7) for (col in 0..7) { val p = b[row][col]; if (p != null && p.startsWith(if (c == "WHITE") "W" else "B")) { for (tr in 0..7) for (tc in 0..7) if (isValidChessMove(row, col, tr, tc, b)) lm.add(Pair(Pair(row, col), Pair(tr, tc))) } }; return lm }
    private fun makeAiMove() { Thread { val aiColor = if (playerColor == "WHITE") "BLACK" else "WHITE"; val bs = deepCopyBoard(chessBoard); val ms = getAllLegalMoves(aiColor, bs); if (ms.isEmpty()) return@Thread; val fm = when (chessDifficulty) { 0 -> ms.random(); 3 -> getBestMoveMinimax(1, aiColor); 4 -> getBestMoveMinimax(2, aiColor); 5 -> getBestMoveMinimax(3, aiColor); 6 -> getBestMoveMinimax(4, aiColor); 7 -> getBestMoveMinimax(5, aiColor); else -> { val sm = ms.map { m -> val f = m.first; val t = m.second; var s = 0; val tg = bs[t.first][t.second]; if (tg != null) s += when (tg.substring(2)) { "PAWN" -> 10; "KNIGHT" -> 30; "BISHOP" -> 30; "ROOK" -> 50; "QUEEN" -> 90; "KING" -> 900; else -> 0 }; if (chessDifficulty == 2) { s += t.first; val tp = bs[f.first][f.second]; val ot = bs[t.first][t.second]; bs[t.first][t.second] = tp; bs[f.first][f.second] = null; if (isKingInCheck(if (aiColor == "WHITE") "BLACK" else "WHITE", bs)) s += 15; bs[f.first][f.second] = tp; bs[t.first][t.second] = ot }; m to s }; val maxS = sm.maxOf { it.second }; sm.filter { it.second == maxS }.map { it.first }.random() } }; runOnUiThread { Handler(Looper.getMainLooper()).postDelayed({ if (currentGame == "Scacchi" && isSinglePlayer && currentTurnColor == aiColor) moveChessPiece(fm.first.first, fm.first.second, fm.second.first, fm.second.second, animate = true) }, 500) } }.start() }

    private fun handleNaviAiMove() { if (currentGame != "Navi" || !isSinglePlayer) return; var r: Int; var c: Int; do { r = (0..9).random(); c = (0..9).random() } while (opponentShots[r][c] != 0); val shipId = computerShips[r][c]; val hit = shipId > 0; opponentShots[r][c] = if (hit) 1 else 2; isNaviMyTurn = true; updateNaviStatus(); naviView?.invalidate(); if (hit && checkNaviGameOver(computerShips, opponentShots)) showGameOverNavi(false) }
    private fun startNaviGame() { runOnUiThread { stopGameLoop(); currentGame = "Navi"; clearAllGameViews(); myShips = Array(10) { IntArray(10) }; shipIdToSize.clear(); myShots = Array(10) { IntArray(10) }; opponentShots = Array(10) { IntArray(10) }; computerShips = Array(10) { IntArray(10) }; computerShipIdToSize.clear(); opponentSunkShips.clear(); sunkShipsRects.clear(); isNaviPlacing = true; currentShipIndex = 0; isHorizontal = true; isNaviMyTurn = isServer; if (isSinglePlayer) placeComputerShips(); mainLayout.post { naviStatusTextView = TextView(this@MainActivity).apply { setTextColor(Color.BLACK); textSize = 20f; gravity = Gravity.CENTER; val lp = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.topToTop = ConstraintLayout.LayoutParams.PARENT_ID; lp.topMargin = 10; layoutParams = lp; setPadding(20, 10, 20, 10) }; mainLayout.addView(naviStatusTextView); btnRotate = Button(this@MainActivity).apply { text = "Ruota: Orizzontale"; setOnClickListener { isHorizontal = !isHorizontal; text = if (isHorizontal) "Ruota: Orizzontale" else "Ruota: Verticale" }; val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); layoutParams = lp; x = (screenWidth / 2f) - 150f; y = 120f }; mainLayout.addView(btnRotate); updateNaviStatus(); naviView = NaviView(this@MainActivity).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }; mainLayout.addView(naviView); bottomBar.visibility = View.GONE; btnHamburger.visibility = View.GONE } } }
    private fun startChessReplay() { if (chessMoves.isEmpty() || isChessReplaying) return; isChessReplaying = true; val mt = chessMoves.toList(); initChessBoard(); whiteCaptured.clear(); blackCaptured.clear(); currentTurnColor = "WHITE"; whiteKingMoved = false; whiteRookA1Moved = false; whiteRookH1Moved = false; blackKingMoved = false; blackRookA8Moved = false; blackRookH8Moved = false; enPassantSquare = null; isChessGameOver = false; chessView?.invalidate(); val h = Handler(Looper.getMainLooper()); var i = 0; val r = object : Runnable { override fun run() { if (i < mt.size && currentGame == "Scacchi") { val l = mt[i]; if (l.contains(" -> ")) { val p = l.split(" -> ", " ("); if (p.size >= 2) { val fs = p[0].trim(); val ts = p[1].trim(); moveChessPiece(8 - (fs[1] - '0'), fs[0] - 'a', 8 - (ts[1] - '0'), ts[0] - 'a', animate = true) } }; i++; h.postDelayed(this, animDuration + 400L) } else { isChessReplaying = false } } }; h.postDelayed(r, 500) }
    private fun showLoadGameDialog() { val fs = mutableListOf<java.io.File>(); val ns = mutableListOf<String>(); listOf(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), getExternalFilesDir(null)).forEach { d -> d?.listFiles { _, n -> (n.startsWith("scacchi_") || n.startsWith("Matto_") || n.startsWith("Patta_")) && n.endsWith(".txt") }?.forEach { fs.add(it); ns.add(it.name) } }; if (fs.isEmpty()) return; AlertDialog.Builder(this).setTitle("Carica").setItems(ns.toTypedArray()) { _, w -> loadChessGameFromFile(fs[w]) }.show() }
    private fun loadChessGameFromFile(f: java.io.File) {
        try {
            val lines = f.readLines()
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
            isChessReplaying = true
            lines.forEach { l ->
                if (l.contains(" -> ")) {
                    val p = l.split(" -> ", " (")
                    if (p.size >= 2) {
                        val fs = p[0].trim()
                        val ts = p[1].trim()
                        val fc = fs[0] - 'a'
                        val fr = 8 - (fs[1] - '0')
                        val tc = ts[0] - 'a'
                        val tr = 8 - (ts[1] - '0')
                        if (fr in 0..7 && fc in 0..7 && tr in 0..7 && tc in 0..7) {
                            moveChessPiece(fr, fc, tr, tc, animate = false)
                            chessMoves.add(l)
                            broadcast("CHESS_LOAD_MOVE:$fr,$fc,$tr,$tc;")
                        }
                    }
                }
            }
            isChessReplaying = false
            chessView?.invalidate()
            updateChessStatus()
        } catch (e: Exception) {
            isChessReplaying = false
        }
    }
    private fun handleChessButtonClick(n: String) {
        when (n) {
            "BACK" -> returnToMainMenu()
            "ESCI" -> {
                if (chessMoves.isNotEmpty()) {
                    AlertDialog.Builder(this).setTitle("Esci").setMessage("Salvare?")
                        .setPositiveButton("Sì") { _, _ -> saveChessGameToDownloads(); returnToMainMenu() }
                        .setNegativeButton("No") { _, _ -> returnToMainMenu() }
                        .setNeutralButton("Annulla", null).show()
                } else returnToMainMenu()
            }
            "CARICA" -> showLoadGameDialog()
            "SALVA" -> {
                saveChessGameToDownloads()
            }
            "RICOMINCIA" -> {
                if (isSinglePlayer || isChessSameScreen) startChessGame(true)
                else {
                    broadcast("START_GAME:Scacchi;")
                    startChessGame(true)
                }
            }
            "REPLAY" -> startChessReplay()
        }
    }
    private fun setupChessControls() {
        val menu = navView.menu; menu.clear()
        menu.add("<< INDIETRO (Menu Principale)").setOnMenuItemClickListener { drawerLayout.closeDrawers(); handleChessButtonClick("BACK"); true }
        menu.add("RICOMINCIA PARTITA").setOnMenuItemClickListener { drawerLayout.closeDrawers(); handleChessButtonClick("RICOMINCIA"); true }
        menu.add("CARICA PARTITA").setOnMenuItemClickListener { drawerLayout.closeDrawers(); handleChessButtonClick("CARICA"); true }
        menu.add("SALVA PARTITA").setOnMenuItemClickListener { drawerLayout.closeDrawers(); handleChessButtonClick("SALVA"); true }
        menu.add("REPLAY MOSSE").setOnMenuItemClickListener { drawerLayout.closeDrawers(); handleChessButtonClick("REPLAY"); true }
        menu.add("ESCI DAL GIOCO").setOnMenuItemClickListener { finishAndRemoveTask(); exitProcess(0) }
        chessCursorOnLeft = true
    }

    private fun handleNaviTouch(event: MotionEvent) { if (event.action != MotionEvent.ACTION_UP) return; val w = naviView?.width?.toFloat() ?: 0f; val h = naviView?.height?.toFloat() ?: 0f; val bs = (if (w < h) w else h) * 0.85f; val cs = bs / 10; val ox = (w - bs) / 2; val oy = (h - bs) / 2 + 100f; val col = ((event.x - ox) / cs).toInt(); val row = ((event.y - oy) / cs).toInt(); if (row in 0..9 && col in 0..9) { if (isNaviPlacing) { if (currentShipIndex < shipSizes.size) { val sz = shipSizes[currentShipIndex]; if (canPlaceShip(row, col, sz, isHorizontal, myShips)) { placeShip(row, col, sz, isHorizontal, myShips, shipIdToSize, currentShipIndex); currentShipIndex++; if (currentShipIndex >= shipSizes.size) { isNaviPlacing = false; if (isSinglePlayer && !isNaviMyTurn) Handler(Looper.getMainLooper()).postDelayed({ handleNaviAiMove() }, 1000) }; updateNaviStatus(); naviView?.invalidate() } } } else if (isNaviMyTurn) { if (myShots[row][col] == 0) { if (isSinglePlayer) { val sid = computerShips[row][col]; val hit = sid > 0; myShots[row][col] = if (hit) 1 else 2; if (hit && isShipSunk(sid, computerShips, myShots)) { opponentSunkShips.add(computerShipIdToSize[sid] ?: 0); getShipRect(sid, computerShips)?.let { sunkShipsRects.add(it) } }; isNaviMyTurn = false; updateNaviStatus(); naviView?.invalidate(); if (hit && checkNaviGameOver(computerShips, myShots)) showGameOverNavi(true) else Handler(Looper.getMainLooper()).postDelayed({ handleNaviAiMove() }, 1000) } else broadcast("NAVI_ATTACK:$row,$col;") } } } }
    private inner class NaviView(context: Context) : View(context) { private val p = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }; override fun onDraw(canvas: Canvas) { if (currentGame != "Navi") return; val w = width.toFloat(); val h = height.toFloat(); val bs = (if (w < h) w else h) * 0.85f; val cs = bs / 10; val ox = (w - bs) / 2; val oy = (h - bs) / 2 + 100f; var fcy = oy - 250f; val rs = opponentSunkShips.toMutableList(); p.color = Color.BLACK; p.textSize = 30f; canvas.drawText("FLOTTA NEMICA:", ox, fcy - 20f, p); listOf(4,3,2,1).zip(listOf(1,2,3,4)).forEach { (s,c) -> for (j in 0 until c) { val sk = rs.remove(s); p.color = if (sk) Color.RED else Color.GRAY; val sx = ox + j*(s*cs*0.35f+20f); for (i in 0 until s) canvas.drawRect(sx+i*cs*0.35f, fcy, sx+(i+1)*cs*0.35f-2, fcy+cs*0.35f, p) }; fcy += cs*0.35f+8f }; p.color = Color.LTGRAY; canvas.drawRect(ox, oy, ox+bs, oy+bs, p); p.style = Paint.Style.FILL; p.color = Color.argb(120, 255, 0, 0); for (r in sunkShipsRects) canvas.drawRect(ox+r.left*cs+4, oy+r.top*cs+4, ox+(r.right+1)*cs-4, oy+(r.bottom+1)*cs-4, p); p.color = Color.BLACK; p.style = Paint.Style.STROKE; for (i in 0..10) { canvas.drawLine(ox+i*cs, oy, ox+i*cs, oy+bs, p); canvas.drawLine(ox, oy+i*cs, ox+bs, oy+i*cs, p) }; p.style = Paint.Style.FILL; for (r in 0..9) for (c in 0..9) { if (isNaviPlacing && myShips[r][c] > 0) { p.color = Color.GREEN; canvas.drawRect(ox+c*cs+2, oy+r*cs+2, ox+(c+1)*cs-2, oy+(r+1)*cs-2, p) } else if (myShots[r][c] == 1) { p.color = Color.RED; canvas.drawCircle(ox+c*cs+cs/2, oy+r*cs+cs/2, cs/3, p) } else if (myShots[r][c] == 2) { p.color = Color.WHITE; canvas.drawCircle(ox+c*cs+cs/2, oy+r*cs+cs/2, cs/3, p) } }; val mz = bs*0.35f; val mc = mz/10; val mx = ox; val my = oy+bs+40f; p.color = Color.DKGRAY; canvas.drawRect(mx, my, mx+mz, my+mz, p); for (r in 0..9) for (c in 0..9) if (myShips[r][c] > 0) { p.color = if (opponentShots[r][c] == 1) Color.RED else Color.GREEN; canvas.drawRect(mx+c*mc+2, my+r*mc+2, mx+(c+1)*mc-2, my+(r+1)*mc-2, p) } else if (opponentShots[r][c] == 2) { p.color = Color.WHITE; canvas.drawCircle(mx+c*mc+mc/2, my+r*mc+mc/2, mc/3, p) } } }
    inner class ChessView(context: Context) : View(context) { private val pd = mapOf("W_KING" to context.getDrawable(R.drawable.wk), "W_QUEEN" to context.getDrawable(R.drawable.wq), "W_ROOK" to context.getDrawable(R.drawable.wr), "W_BISHOP" to context.getDrawable(R.drawable.wb), "W_KNIGHT" to context.getDrawable(R.drawable.wn), "W_PAWN" to context.getDrawable(R.drawable.wp), "B_KING" to context.getDrawable(R.drawable.bk), "B_QUEEN" to context.getDrawable(R.drawable.bq), "B_ROOK" to context.getDrawable(R.drawable.br), "B_BISHOP" to context.getDrawable(R.drawable.bb), "B_KNIGHT" to context.getDrawable(R.drawable.bn), "B_PAWN" to context.getDrawable(R.drawable.bp)); private val p = Paint().apply { textAlign = Paint.Align.CENTER; isAntiAlias = true; isFakeBoldText = true }; override fun onDraw(canvas: Canvas) { if (currentGame != "Scacchi") return; val w = width.toFloat(); val h = height.toFloat(); val bs = if (w < h) w else h; val cs = bs / 8; val ox = (w - bs) / 2; val oy = (h - bs) / 2; for (r in 0 until 8) for (c in 0 until 8) { val ar = if (playerColor == "BLACK") 7 - r else r; val ac = if (playerColor == "BLACK") 7 - c else c; p.color = if ((r + c) % 2 == 0) Color.WHITE else Color.parseColor("#444444"); if (ar == selectedRow && ac == selectedCol) p.color = Color.YELLOW; canvas.drawRect(ox + c * cs, oy + r * cs, ox + (c + 1) * cs, oy + (r + 1) * cs, p); if (packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) && !chessCursorOnLeft && r == chessCursorRow && c == chessCursorCol) { val os = p.style; p.style = Paint.Style.STROKE; p.strokeWidth = 8f; p.color = Color.CYAN; canvas.drawRect(ox + c * cs + 4, oy + r * cs + 4, ox + (c + 1) * cs - 4, oy + (r + 1) * cs - 4, p); p.style = os } }; for (r in 0 until 8) for (c in 0 until 8) { val ar = if (playerColor == "BLACK") 7 - r else r; val ac = if (playerColor == "BLACK") 7 - c else c; if (isDragging && ar == selectedRow && ac == selectedCol) continue; chessBoard[ar][ac]?.let { drawPiece(canvas, it, ox + c * cs, oy + r * cs, cs) } }; if (isDragging && selectedRow in 0..7 && selectedCol in 0..7) chessBoard[selectedRow][selectedCol]?.let { drawPiece(canvas, it, dragX - cs / 2, dragY - cs / 2, cs) }; if (animProgress < 1f && animatingPiece != null) { val sc = if (playerColor == "BLACK") 7 - animStartCol else animStartCol; val sr = if (playerColor == "BLACK") 7 - animStartRow else animStartRow; val ec = if (playerColor == "BLACK") 7 - animEndCol else animEndCol; val er = if (playerColor == "BLACK") 7 - animEndRow else animEndRow; drawPiece(canvas, animatingPiece!!, (sc + (ec - sc) * animProgress) * cs + ox, (sr + (er - sr) * animProgress) * cs + oy, cs) }; if (animCapturedProgress < 1f && animatingCapturedPiece != null) drawPiece(canvas, animatingCapturedPiece!!, animCapturedStartX + (animCapturedTargetX - animCapturedStartX) * animCapturedProgress, animCapturedStartY + (animCapturedTargetY - animCapturedStartY) * animCapturedProgress, cs); if (w > h) { val cx = ox + bs + 20f; val csz = cs * 0.6f; whiteCaptured.forEachIndexed { i, pc -> drawPiece(canvas, pc, cx + (i % 3) * csz, oy + (i / 3) * csz, csz) }; val bsy = oy + bs / 2f; blackCaptured.forEachIndexed { i, pc -> drawPiece(canvas, pc, cx + (i % 3) * csz, bsy + (i / 3) * csz, csz) } } else { val cy = oy + bs + 50f; val csz = cs * 0.6f; whiteCaptured.forEachIndexed { i, pc -> drawPiece(canvas, pc, ox + (i % 8) * csz, cy + (i / 8) * csz, csz) }; val bsy = cy + csz * 2.5f; blackCaptured.forEachIndexed { i, pc -> drawPiece(canvas, pc, ox + (i % 8) * csz, bsy + (i / 8) * csz, csz) } } }
        private fun drawPiece(canvas: Canvas, pc: String, x: Float, y: Float, sz: Float) { val d = pd[pc]; if (d != null) { d.setBounds(x.toInt(), y.toInt(), (x + sz).toInt(), (y + sz).toInt()); d.draw(canvas) } else { p.textSize = sz * 0.8f; p.color = if (pc.startsWith("W")) Color.WHITE else Color.BLACK; p.style = Paint.Style.FILL; canvas.drawText(pc, x + sz / 2, y + sz / 2, p) } }
    }

    private fun processReceivedMessage(rawMsg: String, fromThread: ThreadInterface) {
        val msg = rawMsg.trim(); if (msg.isEmpty()) return; runOnUiThread { try {
            when {
                msg.startsWith("DRAW:") -> { val c = msg.substring(5).split(","); createDot(c[0].toFloat() * screenWidth, c[1].toFloat() * screenHeight, if (isServer) Color.BLUE else Color.RED) }
                msg.startsWith("MOVE:") -> { val c = msg.substring(5).split(","); redBall.x = c[0].toFloat() * screenWidth; redBall.y = c[1].toFloat() * screenHeight; redBall.visibility = View.VISIBLE }
                msg == "UP" -> redBall.visibility = View.GONE
                msg.startsWith("START_GAME:") -> { val g = msg.substring(11); when (g) { "Pallina" -> startRedBallGame(); "Snake" -> startSnakeGame(); "Navi" -> startNaviGame(); "Pong" -> startPongGame(); "Scacchi" -> startChessGame(false); "Jetpack" -> startJetpacGame() } }
                msg.startsWith("NAVI_ATTACK:") -> { val c = msg.substring(12).split(","); val r = c[0].toInt(); val co = c[1].toInt(); val sid = myShips[r][co]; val hit = sid > 0; opponentShots[r][co] = if (hit) 1 else 2; var ssz = 0; var rs = ""; if (hit && isShipSunk(sid, myShips, opponentShots)) { ssz = shipIdToSize[sid] ?: 0; getShipRect(sid, myShips)?.let { rs = ",${it.left},${it.top},${it.right},${it.bottom}" } }; broadcast("NAVI_RESULT:$r,$co,${if (hit) 1 else 2},$ssz$rs;"); isNaviMyTurn = true; updateNaviStatus(); naviView?.invalidate(); if (hit && checkNaviGameOver(myShips, opponentShots)) { broadcast("NAVI_WIN;"); showGameOverNavi(false) } }
                msg.startsWith("NAVI_RESULT:") -> { val c = msg.substring(12).split(","); val r = c[0].toInt(); val co = c[1].toInt(); val res = c[2].toInt(); val ssz = if (c.size > 3) c[3].toInt() else 0; myShots[r][co] = res; if (ssz > 0) { opponentSunkShips.add(ssz); if (c.size > 7) sunkShipsRects.add(Rect(c[4].toInt(), c[5].toInt(), c[6].toInt(), c[7].toInt())) }; isNaviMyTurn = false; updateNaviStatus(); naviView?.invalidate() }
                msg == "NAVI_WIN" -> showGameOverNavi(true)
                msg == "CHESS_RESET" -> { initChessBoard(); chessMoves.clear(); whiteCaptured.clear(); blackCaptured.clear(); currentTurnColor = "WHITE"; whiteKingMoved = false; whiteRookA1Moved = false; whiteRookH1Moved = false; blackKingMoved = false; blackRookA8Moved = false; blackRookH8Moved = false; enPassantSquare = null; isChessGameOver = false; chessView?.invalidate(); updateChessStatus() }
                msg.startsWith("CHESS_LOAD_MOVE:") -> { val c = msg.substring(16).split(","); moveChessPiece(c[0].toInt(), c[1].toInt(), c[2].toInt(), c[3].toInt(), animate = false) }
                msg.startsWith("CHESS_COLOR:") -> { playerColor = msg.substring(12); updateChessStatus(); chessView?.invalidate() }
                msg.startsWith("CHESS_MOVE:") -> { val c = msg.substring(11).split(","); moveChessPiece(c[0].toInt(), c[1].toInt(), c[2].toInt(), c[3].toInt(), animate = true) }
                msg.startsWith("GAME_REQ:") -> showGameRequestDialog(msg.substring(9))
                msg.startsWith("G2_MOVE:") -> { val c = msg.substring(8).split(","); updateSnakePosition(remoteSnake, c[0].toFloat() * screenWidth, c[1].toFloat() * screenHeight) }
                msg == "SNAKE_WIN" -> { currentGame = null; showGameOverSnake(true) }
                msg.startsWith("PONG_PADDLE:") -> { val y = msg.substring(12).toFloat() * screenHeight; if (isServer) { if ((fromThread as? ConnectedThread)?.assignedSide == "LEFT" || (fromThread as? WifiConnectedThread)?.assignedSide == "LEFT") localPaddle?.y = y else remotePaddle?.y = y } else { if (assignedSide == "LEFT") remotePaddle?.y = y else localPaddle?.y = y } }
                msg.startsWith("PONG_BALL:") -> { val c = msg.substring(10).split(","); ball?.x = c[0].toFloat() * screenWidth; ball?.y = c[1].toFloat() * screenHeight; ball?.visibility = View.VISIBLE }
                msg.startsWith("PONG_SCORE:") -> { val c = msg.substring(11).split(","); localPongScore = c[0].toInt(); remotePongScore = c[1].toInt(); updatePongScoreUI() }
                msg.startsWith("ASSIGN_SIDE:") -> { assignedSide = msg.substring(12); if (fromThread is WifiConnectedThread) fromThread.assignedSide = assignedSide; updateUIForRole() }
            }
        } catch (e: Exception) {} } }

    private fun broadcast(msg: String) {
        synchronized(connectedThreads) {
            val it = connectedThreads.iterator()
            while (it.hasNext()) {
                val t = it.next()
                try { t.write(msg.toByteArray()) } catch (e: Exception) { it.remove() }
            }
        }
    }

    private fun startChessGame(isInitiator: Boolean = true) {
        runOnUiThread {
            if (isSinglePlayer) {
                val levels = arrayOf("Facile", "Medio", "Difficile", "Avanzato 1", "Avanzato 2", "Esperto 1", "Esperto 2", "Esperto 3")
                AlertDialog.Builder(this).setTitle("Livello Difficoltà")
                    .setItems(levels) { _, which ->
                        chessDifficulty = which
                        playerColor = if (java.util.Random().nextBoolean()) "WHITE" else "BLACK"
                        proceedWithStartChessGame()
                    }.show()
            } else {
                if (isInitiator && !isChessSameScreen) {
                    if (java.util.Random().nextBoolean()) {
                        playerColor = "WHITE"
                        serverWasWhiteLastTime = true
                        broadcast("CHESS_COLOR:BLACK;")
                    } else {
                        playerColor = "BLACK"
                        serverWasWhiteLastTime = false
                        broadcast("CHESS_COLOR:WHITE;")
                    }
                } else if (isChessSameScreen) {
                    playerColor = "WHITE"
                }
                proceedWithStartChessGame()
            }
        }
    }

    private fun proceedWithStartChessGame() {
        runOnUiThread {
            stopGameLoop(); currentGame = "Scacchi"; clearAllGameViews()
            initChessBoard(); whiteCaptured.clear(); blackCaptured.clear()
            currentTurnColor = "WHITE"; isChessGameOver = false; chessMoves.clear()
            mainLayout.post {
                setupChessControls(); updateChessStatus()
                val isTV = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                chessCursorRow = 7; chessCursorCol = 4; chessCursorOnLeft = false
                btnHamburger.visibility = if (isTV) View.GONE else View.VISIBLE
                btnHamburger.isFocusable = !isTV; btnHamburger.isFocusableInTouchMode = !isTV
                mainLayout.isFocusable = true; mainLayout.isFocusableInTouchMode = true
                mainLayout.requestFocus()
                chessView = ChessView(this@MainActivity).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
                mainLayout.addView(chessView); chessStatusTextView = TextView(this@MainActivity).apply { textSize = 20f; gravity = Gravity.CENTER; layoutParams = ConstraintLayout.LayoutParams(ConstraintLayout.LayoutParams.MATCH_PARENT, ConstraintLayout.LayoutParams.WRAP_CONTENT) }
                mainLayout.addView(chessStatusTextView); bottomBar.visibility = View.GONE
                drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, Gravity.LEFT)
                drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, Gravity.RIGHT)
                if (isSinglePlayer && playerColor == "BLACK") makeAiMove()
            }
        }
    }

    private fun initChessBoard() {
        chessBoard = Array(8) { arrayOfNulls<String>(8) }
        enPassantSquare = null; whiteKingMoved = false; whiteRookA1Moved = false; whiteRookH1Moved = false; blackKingMoved = false; blackRookA8Moved = false; blackRookH8Moved = false
        for (i in 0..7) { chessBoard[1][i] = "B_PAWN"; chessBoard[6][i] = "W_PAWN" }
        val r = arrayOf("ROOK", "KNIGHT", "BISHOP", "QUEEN", "KING", "BISHOP", "KNIGHT", "ROOK")
        for (i in 0..7) { chessBoard[0][i] = "B_${r[i]}"; chessBoard[7][i] = "W_${r[i]}" }
    }

    private fun deepCopyBoard(original: Array<Array<String?>>): Array<Array<String?>> = Array(8) { r -> original[r].copyOf() }

    private inner class ConnectedThread(private val socket: BluetoothSocket) : Thread(), ThreadInterface {
        private val mmInStream = socket.inputStream; private val mmOutStream = socket.outputStream; var assignedSide: String? = null
        override fun run() {
            val reader = mmInStream.bufferedReader()
            while (true) {
                try {
                    val line = reader.readLine() ?: break
                    line.split(";").forEach { if (it.trim().isNotEmpty()) processReceivedMessage(it.trim(), this) }
                } catch (e: IOException) { break }
            }
        }
        override fun write(b: ByteArray) {
            Thread {
                try {
                    synchronized(mmOutStream) {
                        mmOutStream.write(b)
                        if (b.isNotEmpty() && b.last().toInt().toChar() != '\n') mmOutStream.write("\n".toByteArray())
                        mmOutStream.flush()
                    }
                } catch (e: IOException) {}
            }.start()
        }
        override fun cancel() { try { socket.close() } catch (e: IOException) {} }
    }

    private inner class WifiConnectedThread(private val socket: Socket) : Thread(), ThreadInterface {
        private val mmInStream = socket.getInputStream(); private val mmOutStream = socket.getOutputStream(); var assignedSide: String? = null
        override fun run() {
            val reader = mmInStream.bufferedReader()
            while (true) {
                try {
                    val line = reader.readLine() ?: break
                    line.split(";").forEach { if (it.trim().isNotEmpty()) processReceivedMessage(it.trim(), this) }
                } catch (e: IOException) { break }
            }
        }
        override fun write(b: ByteArray) {
            Thread {
                try {
                    synchronized(mmOutStream) {
                        mmOutStream.write(b)
                        if (b.isNotEmpty() && b.last().toInt().toChar() != '\n') mmOutStream.write("\n".toByteArray())
                        mmOutStream.flush()
                    }
                } catch (e: IOException) {}
            }.start()
        }
        override fun cancel() { try { socket.close() } catch (e: IOException) {} }
    }

    private var jetpacView: JetpacView? = null
    private var jetpacPlayerX = 100f; private var jetpacPlayerY = 100f
    private var jetpacVelY = 0f; private val jetpacGravity = 0.4f; private val jetpacThrust = -9.0f
    private val jetpacPlatforms = listOf(RectF(100f, 600f, 400f, 630f), RectF(500f, 400f, 800f, 430f), RectF(200f, 200f, 500f, 230f))
    private val jetpacEnemies = mutableListOf<PointF>()
    private val jetpacEnemyVels = mutableListOf<PointF>()
    private val jetpacBullets = mutableListOf<PointF>()
    private val jetpacBulletVels = mutableListOf<PointF>()
    private var jetpacPlayerFacingRight = true
    private var jetpacFuelX = 0f; private var jetpacFuelY = 0f; private var jetpacFuelCollected = 0
    private var jetpacRocketFuel = 0
    private var jetpacRocketY = 0f
    private var isRocketLaunching = false
    private lateinit var soundPool: SoundPool
    private var soundLaser = 0
    private var soundLaunch = 0
    private val jetpacGems = mutableListOf<PointF>()
    private val jetpacGemTypes = mutableListOf<Int>()
    private val gemDrawables = mutableListOf<Int>()

    private fun startJetpacGame() {
        runOnUiThread {
            if (isSinglePlayer) {
                val levels = arrayOf("Facile", "Medio", "Difficile", "Esperto")
                AlertDialog.Builder(this).setTitle("Difficoltà Jetpac")
                    .setItems(levels) { _, which ->
                        chessDifficulty = which
                        proceedWithStartJetpac()
                    }.show()
            } else {
                proceedWithStartJetpac()
            }
        }
    }

    private fun proceedWithStartJetpac() {
        runOnUiThread {
            stopGameLoop(); currentGame = "Jetpack"; clearAllGameViews()
            jetpacPlayerX = screenWidth / 2f; jetpacPlayerY = screenHeight - 200f; jetpacVelY = 0f
            jetpacFuelCollected = 0; jetpacRocketFuel = 0; isRocketLaunching = false
            jetpacRocketY = screenHeight - 180f
            jetpacFuelX = (100..screenWidth.toInt()-100).random().toFloat(); jetpacFuelY = 0f
            jetpacEnemies.clear(); jetpacEnemyVels.clear()
            jetpacBullets.clear(); jetpacBulletVels.clear()
            jetpacGems.clear(); jetpacGemTypes.clear()
            gemDrawables.clear()
            listOf("layer_blue_gem", "layer_green_gem", "layer_purple_gem").forEach {
                val id = resources.getIdentifier(it, "drawable", packageName)
                if (id != 0) gemDrawables.add(id)
            }
            for (i in 0..4) {
                jetpacEnemies.add(PointF((0..screenWidth).random().toFloat(), (0..screenHeight/2).random().toFloat()))
                jetpacEnemyVels.add(PointF(if (Random().nextBoolean()) 5f else -5f, if (Random().nextBoolean()) 5f else -5f))
            }
            mainLayout.post {
                if (screenWidth == 0) { screenWidth = mainLayout.width; screenHeight = mainLayout.height; jetpacRocketY = screenHeight - 180f }
                setupNavigationDrawer()
                jetpacView = JetpacView(this@MainActivity).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
                mainLayout.addView(jetpacView); bottomBar.visibility = View.GONE; btnHamburger.visibility = View.GONE
                startGameLoop()
            }
        }
    }

    private inner class JetpacView(context: Context) : View(context) {
        private val p = Paint().apply { isAntiAlias = true }
        private val astLeft = context.getDrawable(R.drawable.layer_astronaut_left)
        private val astRight = context.getDrawable(R.drawable.layer_astronaut_right)
        private val astJet = context.getDrawable(R.drawable.layer_jetpack_astronaut)
        private val alienImg = context.getDrawable(R.drawable.layer_green_alien)
        private val rocketImg = context.getDrawable(R.drawable.layer_rocket)

        override fun onDraw(canvas: Canvas) {
            if (currentGame != "Jetpack") return
            canvas.drawColor(Color.BLACK)
            p.color = Color.GREEN; jetpacPlatforms.forEach { canvas.drawRect(it, p) }
            
            // Usa astJet quando scende (velY > 0) come da richiesta
            val playerImg = if (jetpacVelY > 0) astJet else (if (jetpacPlayerFacingRight) astRight else astLeft)
            playerImg?.setBounds(jetpacPlayerX.toInt(), jetpacPlayerY.toInt(), (jetpacPlayerX + 60).toInt(), (jetpacPlayerY + 90).toInt())
            playerImg?.draw(canvas)

            rocketImg?.setBounds((screenWidth * 0.8f).toInt(), jetpacRocketY.toInt(), (screenWidth * 0.8f + 80).toInt(), (jetpacRocketY + 150f).toInt())
            rocketImg?.draw(canvas)

            p.color = Color.MAGENTA; canvas.drawRect(jetpacFuelX, jetpacFuelY, jetpacFuelX + 40, jetpacFuelY + 40, p)
            
            jetpacEnemies.forEach { e ->
                alienImg?.setBounds((e.x - 30).toInt(), (e.y - 30).toInt(), (e.x + 30).toInt(), (e.y + 30).toInt())
                alienImg?.draw(canvas)
            }

            jetpacGems.forEachIndexed { i, g ->
                val gId = jetpacGemTypes[i]
                val d = context.getDrawable(gId)
                d?.setBounds((g.x - 20).toInt(), (g.y - 20).toInt(), (g.x + 20).toInt(), (g.y + 20).toInt())
                d?.draw(canvas)
            }

            p.color = Color.WHITE; jetpacBullets.forEach { canvas.drawCircle(it.x, it.y, 5f, p) }
            p.textSize = 40f; canvas.drawText("Fuel: $jetpacRocketFuel / 5", 50f, 50f, p)
        }
    }

    private fun updateJetpac() {
        if (screenWidth == 0) return
        
        if (isRocketLaunching) {
            jetpacRocketY -= 15f
            if (jetpacRocketY < -200) {
                currentGame = null
                runOnUiThread { AlertDialog.Builder(this).setTitle("Vittoria!").setMessage("Missione Compiuta!").setPositiveButton("OK") { _, _ -> returnToMainMenu() }.show() }
            }
            runOnUiThread { jetpacView?.invalidate() }
            return
        }

        jetpacVelY += jetpacGravity; jetpacPlayerY += jetpacVelY
        if (jetpacPlayerY > screenHeight - 90) { jetpacPlayerY = screenHeight - 90f; jetpacVelY = 0f }
        jetpacPlatforms.forEach { if (jetpacVelY > 0 && jetpacPlayerY + 90 >= it.top && jetpacPlayerY + 90 <= it.bottom && jetpacPlayerX + 60 > it.left && jetpacPlayerX < it.right) { jetpacPlayerY = it.top - 90; jetpacVelY = 0f } }
        
        jetpacFuelY += 2f
        if (jetpacFuelY > screenHeight - 40) jetpacFuelY = screenHeight - 40f
        jetpacPlatforms.forEach { if (jetpacFuelY + 40 >= it.top && jetpacFuelY + 40 <= it.bottom && jetpacFuelX + 40 > it.left && jetpacFuelX < it.right) jetpacFuelY = it.top - 40 }

        if (abs(jetpacPlayerX - jetpacFuelX) < 60 && abs(jetpacPlayerY - jetpacFuelY) < 90) {
            jetpacFuelX = (100..screenWidth.toInt()-100).random().toFloat(); jetpacFuelY = 0f; jetpacRocketFuel++
            if (jetpacRocketFuel >= 5) {
                isRocketLaunching = true
                soundPool.play(soundLaunch, 1f, 1f, 0, 0, 1f)
            }
        }

        if (Random().nextInt(100) < 2 && jetpacGems.size < 3) {
            jetpacGems.add(PointF((100..screenWidth.toInt()-100).random().toFloat(), 0f))
            jetpacGemTypes.add(gemDrawables.random())
        }
        val gemIt = jetpacGems.iterator(); val typeIt = jetpacGemTypes.iterator()
        while (gemIt.hasNext()) {
            val g = gemIt.next(); typeIt.next(); g.y += 3f
            if (g.y > screenHeight) { gemIt.remove(); typeIt.remove(); continue }
            if (abs(jetpacPlayerX + 30 - g.x) < 50 && abs(jetpacPlayerY + 45 - g.y) < 60) { gemIt.remove(); typeIt.remove() }
        }

        val bulIt = jetpacBullets.iterator(); val velIt = jetpacBulletVels.iterator()
        while (bulIt.hasNext()) {
            val b = bulIt.next(); val v = velIt.next()
            b.x += v.x; b.y += v.y
            if (b.x < 0 || b.x > screenWidth) { bulIt.remove(); velIt.remove(); continue }
            val enIt = jetpacEnemies.iterator(); val evIt = jetpacEnemyVels.iterator()
            var hit = false
            while (enIt.hasNext()) {
                val e = enIt.next(); evIt.next()
                if (abs(b.x - e.x) < 40 && abs(b.y - e.y) < 40) {
                    enIt.remove(); evIt.remove(); hit = true; break
                }
            }
            if (hit) { bulIt.remove(); velIt.remove() }
        }

        for (i in jetpacEnemies.indices) {
            val e = jetpacEnemies[i]; val v = jetpacEnemyVels[i]
            e.x += v.x; e.y += v.y
            if (e.x < 0 || e.x > screenWidth) v.x *= -1; if (e.y < 0 || e.y > screenHeight) v.y *= -1
            if (abs(jetpacPlayerX + 30 - e.x) < 45 && abs(jetpacPlayerY + 45 - e.y) < 55) {
                currentGame = null; runOnUiThread { AlertDialog.Builder(this).setTitle("Game Over").setMessage("Colpito da un alieno!").setPositiveButton("OK") { _, _ -> returnToMainMenu() }.show() }
            }
        }
        runOnUiThread { jetpacView?.invalidate() }
    }

    @SuppressLint("MissingPermission")
    private inner class AcceptThread : Thread() {
        private val mmServerSocket: BluetoothServerSocket? by lazy(LazyThreadSafetyMode.NONE) {
            bluetoothAdapter.listenUsingRfcommWithServiceRecord(NAME, MY_UUID)
        }
        override fun run() {
            var shouldLoop = true
            while (shouldLoop) {
                val socket: BluetoothSocket? = try { mmServerSocket?.accept() } catch (e: IOException) { shouldLoop = false; null }
                socket?.let { manageConnectedSocket(it, true); mmServerSocket?.close(); shouldLoop = false }
            }
        }
        fun cancel() { try { mmServerSocket?.close() } catch (e: IOException) {} }
    }

    private fun startSnakeGame() { runOnUiThread { stopGameLoop(); currentGame = "Snake"; clearAllGameViews(); localDirection = Direction.STILL; localSnake.clear(); remoteSnake.clear()
        for (i in 0 until snakeLength) {
            val v1 = View(this).apply { layoutParams = ViewGroup.LayoutParams(snakeSize, snakeSize); setBackgroundColor(if (isServer) Color.RED else Color.BLUE); x = 100f + i*moveSpeed; y = 200f }; mainLayout.addView(v1); localSnake.add(v1)
            val v2 = View(this).apply { layoutParams = ViewGroup.LayoutParams(snakeSize, snakeSize); setBackgroundColor(if (isServer) Color.BLUE else Color.RED); x = 100f + i*moveSpeed; y = 400f; visibility = View.GONE }; mainLayout.addView(v2); remoteSnake.add(v2)
        }; startGameLoop() } }

    private fun startPongGame() { runOnUiThread { stopGameLoop(); currentGame = "Pong"; clearAllGameViews(); ball = View(this).apply { layoutParams = ViewGroup.LayoutParams(40, 40); setBackgroundColor(Color.BLACK); x = screenWidth/2f; y = screenHeight/2f }; mainLayout.addView(ball)
        localPaddle = View(this).apply { layoutParams = ViewGroup.LayoutParams(paddleWidth, paddleHeight); setBackgroundColor(if (assignedSide == "LEFT") Color.RED else Color.BLUE); x = if (assignedSide == "LEFT") 50f else screenWidth - 50f - paddleWidth; y = screenHeight/2f - paddleHeight/2f }; mainLayout.addView(localPaddle)
        remotePaddle = View(this).apply { layoutParams = ViewGroup.LayoutParams(paddleWidth, paddleHeight); setBackgroundColor(if (assignedSide == "LEFT") Color.BLUE else Color.RED); x = if (assignedSide == "LEFT") screenWidth - 50f - paddleWidth else 50f; y = screenHeight/2f - paddleHeight/2f }; mainLayout.addView(remotePaddle)
        startGameLoop() } }

    private fun updatePongScoreUI() { /* Implementation if needed */ }
    private fun showGameRequestDialog(game: String) { runOnUiThread { AlertDialog.Builder(this).setTitle("Richiesta Gioco").setMessage("Vuoi giocare a $game?").setPositiveButton("Sì") { _, _ -> broadcast("START_GAME:$game;"); when (game) { "Pallina" -> startRedBallGame(); "Snake" -> startSnakeGame(); "Navi" -> startNaviGame(); "Pong" -> startPongGame(); "Scacchi" -> startChessGame(true); "Jetpack" -> startJetpacGame() } }.setNegativeButton("No", null).show() } }

    private fun createDot(x: Float, y: Float, color: Int) {
        val dot = View(this).apply { layoutParams = ViewGroup.LayoutParams(20, 20); val drawable = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }; background = drawable; this.x = x - 10; this.y = y - 10 }
        mainLayout.addView(dot); drawViews.add(dot)
    }

    private fun updateSnakePosition(snake: List<View>, nx: Float, ny: Float) {
        for (i in snake.size - 1 downTo 1) { snake[i].x = snake[i - 1].x; snake[i].y = snake[i - 1].y }
        snake[0].x = nx; snake[0].y = ny; snake[0].visibility = View.VISIBLE
    }

    private fun handleSnakeSwipe(event: MotionEvent) {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX; val dy = event.y - downY
                if (abs(dx) > abs(dy)) { if (abs(dx) > 100) localDirection = if (dx > 0) Direction.RIGHT else Direction.LEFT }
                else { if (abs(dy) > 100) localDirection = if (dy > 0) Direction.DOWN else Direction.UP }
            }
        }
    }

    private fun showGameOverSnake(win: Boolean, msg: String = "") { runOnUiThread { stopGameLoop(); AlertDialog.Builder(this).setTitle("Game Over").setMessage(if (win) "Hai Vinto! $msg" else "Hai Perso! $msg").setPositiveButton("OK") { _, _ -> returnToMainMenu() }.show() } }
    private fun showGameOverNavi(win: Boolean) { runOnUiThread { stopGameLoop(); AlertDialog.Builder(this).setTitle("Battaglia Navale").setMessage(if (win) "Hai Vinto!" else "Hai Perso!").setPositiveButton("OK") { _, _ -> returnToMainMenu() }.show() } }
    private fun updateNaviStatus() { naviStatusTextView?.text = if (isNaviPlacing) "Posiziona Navi (${shipSizes[currentShipIndex]} segmenti)" else (if (isNaviMyTurn) "Tocca a te!" else "Attendi...") }
    private fun canPlaceShip(r: Int, c: Int, sz: Int, h: Boolean, b: Array<IntArray>): Boolean { if (h) { if (c + sz > 10) return false; for (i in 0 until sz) if (b[r][c + i] > 0) return false } else { if (r + sz > 10) return false; for (i in 0 until sz) if (b[r + i][c] > 0) return false }; return true }
    private fun placeShip(r: Int, c: Int, sz: Int, h: Boolean, b: Array<IntArray>, m: MutableMap<Int, Int>, id: Int) { for (i in 0 until sz) if (h) b[r][c + i] = id + 1 else b[r + i][c] = id + 1; m[id + 1] = sz }
    private fun isShipSunk(id: Int, b: Array<IntArray>, s: Array<IntArray>): Boolean { for (r in 0..9) for (c in 0..9) if (b[r][c] == id && s[r][c] != 1) return false; return true }
    private fun getShipRect(id: Int, b: Array<IntArray>): Rect? { var minR = 10; var maxR = -1; var minC = 10; var maxC = -1; for (r in 0..9) for (c in 0..9) if (b[r][c] == id) { minR = minOf(minR, r); maxR = maxOf(maxR, r); minC = minOf(minC, c); maxC = maxOf(maxC, c) }; return if (maxR != -1) Rect(minC, minR, maxC, maxR) else null }
    private fun checkNaviGameOver(b: Array<IntArray>, s: Array<IntArray>): Boolean { var hit = 0; for (r in 0..9) for (c in 0..9) if (b[r][c] > 0 && s[r][c] == 1) hit++; return hit == totalSegments }
    private fun placeComputerShips() { var i = 0; while (i < shipSizes.size) { val r = (0..9).random(); val c = (0..9).random(); val h = (0..1).random() == 0; if (canPlaceShip(r, c, shipSizes[i], h, computerShips)) { placeShip(r, c, shipSizes[i], h, computerShips, computerShipIdToSize, i); i++ } } }
    private fun updatePongBallServer() { /* Implementation for Pong ball server logic */ }
    private fun updatePongAi() { /* Implementation for Pong AI */ }
}
