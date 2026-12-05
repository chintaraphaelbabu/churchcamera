package com.raphael.androidwebcambridge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raphael.androidwebcambridge.intercom.IntercomApplication
import com.raphael.androidwebcambridge.intercom.discovery.DiscoveredServer
import com.raphael.androidwebcambridge.intercom.session.SessionController
import com.raphael.androidwebcambridge.intercom.ui.JoinScreen
import com.raphael.androidwebcambridge.intercom.ui.OperatorActions
import com.raphael.androidwebcambridge.intercom.ui.theme.ChurchCommsTheme
import com.raphael.androidwebcambridge.ui.CameraScreen
import com.raphael.androidwebcambridge.ui.theme.AndroidWebcamBridgeTheme
import java.net.URI

class MainActivity : ComponentActivity() {
    private lateinit var session: SessionController
    private var pendingJoin: (() -> Unit)? = null
    private var requestCameraOnly: (() -> Unit)? = null
    private var pendingCameraJoin: (() -> Unit)? = null
    private var onQrScanned: ((String) -> Unit)? = null

    private val qrScanner = registerForActivityResult(ScanContract()) { result ->
        result.contents?.let { onQrScanned?.invoke(it) }
    }

    private val microphonePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val join = pendingJoin
        pendingJoin = null
        if (granted) join?.invoke() else Toast.makeText(
            this,
            "Microphone access is required to join intercom.",
            Toast.LENGTH_LONG,
        ).show()
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val join = pendingCameraJoin
        pendingCameraJoin = null
        val cameraOnly = requestCameraOnly
        requestCameraOnly = null
        if (granted) (join ?: cameraOnly)?.invoke()
        else if (join != null) Toast.makeText(this, "Camera access is required to join as an operator.", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        session = (application as IntercomApplication).sessionController
        setContent {
            val state by session.state.collectAsStateWithLifecycle()
            var cameraOnly by remember { mutableStateOf(false) }
            val showCamera = cameraOnly || state.isSessionActive
            if (showCamera) {
                AndroidWebcamBridgeTheme {
                    CameraScreen(
                        onPttPress = session::pressPtt,
                        onPttRelease = session::releasePtt,
                        transmitting = state.transmitting,
                        onLeaveIntercom = if (state.isSessionActive) {
                            {
                                session.leave()
                                cameraOnly = false
                            }
                        } else {
                            null
                        },
                    )
                }
            } else {
                ChurchCommsTheme {
                    Column(Modifier.fillMaxSize().padding(16.dp)) {
                        JoinScreen(
                            state = state,
                            actions = OperatorActions(
                                connect = session::connect,
                                connectManual = ::connectManual,
                                scanServerQr = { onQrScanned = ::connectManual; qrScanner.launch(ScanOptions().setPrompt("Scan server QR code").setBeepEnabled(false)) },
                                retryDiscovery = session::retryDiscovery,
                                retryConnection = session::retryConnection,
                                leave = session::leave,
                                joinDirectorAudio = session::joinDirectorAudio,
                                leaveAudio = session::leaveAudio,
                                clearMute = session::clearMute,
                                setDisplayName = session::setDisplayName,
                                setCameraNumber = session::setCameraNumber,
                                joinRoom = ::joinRoomWithMicrophone,
                                pressPtt = session::pressPtt,
                                releasePtt = session::releasePtt,
                            ),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { requestCameraOnly = { cameraOnly = true }; requestCameraPermission() },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Use camera only") }
                    }
                }
            }
        }
    }

    private fun joinRoomWithMicrophone(room: String, camera: Int) {
        val join = { session.joinRoom(room, cameraNumber = camera) }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingCameraJoin = { requestMicrophonePermission(join) }
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        requestMicrophonePermission(join)
    }

    private fun requestMicrophonePermission(join: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            join()
        } else {
            pendingJoin = join
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun requestCameraPermission() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            requestCameraOnly?.invoke()
        } else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun connectManual(value: String) {
        val address = com.raphael.androidwebcambridge.intercom.IntercomServerAddress.parse(value)
        if (address == null) {
            Toast.makeText(this, "Enter a valid server address or QR payload.", Toast.LENGTH_LONG).show()
            return
        }
        val uri = URI(address.controlUrl)
        val host = address.host
        session.connect(
            DiscoveredServer(
                serviceName = "manual@$host:${address.port}",
                displayName = host,
                host = host,
                port = address.port,
                txt = mapOf("path" to address.path),
                secure = address.secure,
            ),
        )
    }
}
