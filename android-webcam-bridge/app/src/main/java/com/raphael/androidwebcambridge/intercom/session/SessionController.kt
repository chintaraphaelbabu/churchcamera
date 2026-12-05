package com.raphael.androidwebcambridge.intercom.session

import com.raphael.androidwebcambridge.intercom.control.ControlChannel
import com.raphael.androidwebcambridge.intercom.control.ControlState
import com.raphael.androidwebcambridge.intercom.discovery.DiscoveredServer
import com.raphael.androidwebcambridge.intercom.discovery.DiscoverySource
import com.raphael.androidwebcambridge.intercom.discovery.DiscoveryState
import com.raphael.androidwebcambridge.intercom.media.MediaController
import com.raphael.androidwebcambridge.intercom.media.MediaState
import com.raphael.androidwebcambridge.intercom.media.PttController
import com.raphael.androidwebcambridge.intercom.protocol.RoomSummary
import com.raphael.androidwebcambridge.intercom.service.SessionServiceGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The single aggregate view Compose renders. Discovery, control, media, the
 * selected join details, the audio route, and foreground-service state all come
 * from the same process-scoped controller.
 */
data class SessionState(
    val discovery: DiscoveryState = DiscoveryState.Idle,
    val control: ControlState = ControlState.Disconnected,
    val media: MediaState = MediaState.Idle,
    val selectedServer: DiscoveredServer? = null,
    val roomName: String = "",
    val displayName: String = "",
    val cameraNumber: Int? = null,
    val outputRoute: String? = null,
    val serviceRunning: Boolean = false,
    /** True only while the microphone track is confirmed unmuted. */
    val transmitting: Boolean = false,
    val headsetDisconnected: Boolean = false,
    val headsetReconnectPrompt: Boolean = false,
    val speakerSessionOnly: Boolean = false,
) {
    val activeRoomName: String
        get() = (control as? ControlState.Joined)?.room?.name ?: roomName

    /** The server's joinable room list while the Operator is in the lobby. */
    val lobbyRooms: List<RoomSummary>
        get() = (control as? ControlState.Connected)?.rooms.orEmpty()

    /** One-off lobby message such as "Room closed by director". */
    val notice: String?
        get() = (control as? ControlState.Connected)?.notice

    val isSessionActive: Boolean
        get() = control is ControlState.Joined ||
            control is ControlState.Reconnecting ||
            (control is ControlState.Connected && serviceRunning)
}

/** A Room summary's participant count: the Director plus every Operator. */
fun RoomSummary.participantCount(): Int = operatorCount + if (directorPresent) 1 else 0

private data class JoinSelection(
    val server: DiscoveredServer? = null,
    val roomName: String = "",
    val displayName: String = "",
    val cameraNumber: Int? = null,
)

/**
 * Process-scoped owner of everything that must survive Activity recreation:
 * discovery, the control socket, LiveKit media, the selected server/room/camera,
 * the current output route, and the foreground service.
 *
 * The Application creates one instance. Activities only observe [state] and call
 * intents; they never construct clients themselves.
 */
class SessionController(
    private val discovery: DiscoverySource,
    private val control: ControlChannel,
    private val media: MediaController,
    private val service: SessionServiceGateway,
    defaultDisplayName: String,
    private val scope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default,
    ),
) {
    private val selection = MutableStateFlow(
        JoinSelection(displayName = defaultDisplayName),
    )
    private val serviceRunning = MutableStateFlow(false)
    private val ptt = PttController(
        media = media,
        scope = scope,
        onClearMute = { control.clearMute() },
    )

    val state: StateFlow<SessionState> = combine(
        combine(
            discovery.state,
            control.state,
            media.state,
            selection,
            serviceRunning,
        ) { discoveryState, controlState, mediaState, selectionState, serviceIsRunning ->
            SessionState(
                discovery = discoveryState,
                control = controlState,
                media = mediaState,
                selectedServer = selectionState.server,
                roomName = selectionState.roomName,
                displayName = selectionState.displayName,
                cameraNumber = selectionState.cameraNumber,
                outputRoute = (mediaState as? MediaState.Ready)?.outputRoute,
                serviceRunning = serviceIsRunning,
                headsetDisconnected = false,
                headsetReconnectPrompt = false,
                speakerSessionOnly = false,
            )
        },
        ptt.transmitting,
    ) { sessionState, transmitting ->
        sessionState.copy(transmitting = transmitting)
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = SessionState(
            discovery = discovery.state.value,
            control = control.state.value,
            media = media.state.value,
            displayName = defaultDisplayName,
        ),
    )

    private var started = false
    private var serviceRoom: String? = null
    private var lastLivekitToken: String? = null

    init {
        scope.launch {
            control.state.collect(::onControlState)
        }
    }

    fun start() {
        if (started) {
            return
        }
        started = true
        discovery.start()
    }

    fun connect(server: DiscoveredServer) {
        val current = selection.value
        if (current.server?.serviceName != server.serviceName) {
            lastLivekitToken = null
        }
        selection.update { it.copy(server = server) }
        discovery.stop()
        control.connect(server)
    }

    fun retryConnection() {
        control.retry()
    }

    fun retryDiscovery() {
        discovery.retry()
    }

    fun createRoom(name: String) {
        selection.update { it.copy(roomName = name.trim()) }
        control.createRoom(name)
    }

    fun joinRoom(
        roomName: String,
        displayName: String = selection.value.displayName,
        cameraNumber: Int,
    ) {
        selection.update {
            it.copy(
                roomName = roomName.trim(),
                displayName = displayName.trim(),
                cameraNumber = cameraNumber,
            )
        }
        control.joinRoom(room = roomName, name = displayName, cameraNumber = cameraNumber)
    }

    /** Join with the existing selection, defaulting the camera slot to 1. */
    fun joinRoom(roomName: String) {
        joinRoom(
            roomName = roomName,
            displayName = selection.value.displayName,
            cameraNumber = selection.value.cameraNumber ?: 1,
        )
    }

    fun endRoom() {
        control.endRoom()
    }

    /**
     * Leave the current room back to the join list. From the lobby this
     * disconnects from the control server and returns to discovery.
     */
    fun leave() {
        ptt.reset()
        if (control.state.value is ControlState.Joined) {
            // The server removes the participant immediately and broadcasts the
            // updated room list; the control socket stays connected for the lobby.
            control.leaveRoom()
            endLocalSession()
            return
        }
        control.leaveRoom()
        media.disconnect()
        stopSessionService()
        lastLivekitToken = null
        selection.update {
            it.copy(
                roomName = "",
                cameraNumber = null,
            )
        }
        control.disconnect()
        endLocalSession()
        if (started) {
            discovery.start()
        }
    }

    fun setDisplayName(name: String) {
        selection.update { it.copy(displayName = name) }
    }

    fun selectRoom(name: String) {
        selection.update { it.copy(roomName = name.trim()) }
    }

    fun setCameraNumber(cameraNumber: Int) {
        selection.update { it.copy(cameraNumber = cameraNumber) }
    }

    /** Operator changes camera while in a room; the server validates the slot. */
    fun changeCamera(cameraNumber: Int) {
        selection.update { it.copy(cameraNumber = cameraNumber) }
        control.setCamera(cameraNumber)
    }

    fun setMute(participantId: String, muted: Boolean) {
        control.setMute(participantId, muted)
    }

    fun clearMute() {
        control.clearMute()
    }

    /**
     * PTT pointer-down. A force-muted Operator clears the room mute with this
     * fresh press, then transmits; mute policy beyond that belongs to ticket 08.
     */
    fun pressPtt() {
        val joined = control.state.value as? ControlState.Joined ?: return
        val me = joined.room.operators.firstOrNull { it.id == joined.participantId }
        ptt.press(forceMuted = me?.muted == true)
    }

    /** PTT pointer-up, pointer cancel, drag-out, backgrounding, or leave. */
    fun releasePtt() {
        ptt.release()
    }

    /** Debug path kept from ticket 02: fetch a token and hear the Director. */
    fun joinDirectorAudio() {
        val server = selection.value.server ?: return
        scope.launch {
            media.connect(
                tokenUrl = server.tokenUrl,
                preferredLivekitUrl = server.livekitUrl,
                name = selection.value.displayName.ifBlank { "Operator" },
            )
        }
    }

    fun leaveAudio() {
        media.disconnect()
    }

    private fun onControlState(controlState: ControlState) {
        when (controlState) {
            is ControlState.Joined -> {
                applyJoinedSelection(controlState)
                startSessionService(controlState.room.name)
                connectMediaIfNeeded(controlState)
            }

            is ControlState.Reconnecting -> ptt.reset()

            is ControlState.Connected -> {
                // A room_closed broadcast carries a notice. A reconnect also passes
                // through Connected for the new hello, and must keep the session.
                if (controlState.notice != null) {
                    endLocalSession()
                }
            }

            is ControlState.Failed -> {
                ptt.reset()
                stopSessionService()
                lastLivekitToken = null
                media.disconnect()
            }

            ControlState.Disconnected -> {
                ptt.reset()
                stopSessionService()
                lastLivekitToken = null
            }

            ControlState.Connecting,
            -> Unit
        }
    }

    private fun applyJoinedSelection(joined: ControlState.Joined) {
        val me = joined.room.operators.firstOrNull { it.id == joined.participantId }
            ?: joined.room.director?.takeIf { it.id == joined.participantId }
        selection.update {
            it.copy(
                roomName = joined.room.name,
                cameraNumber = me?.cameraNumber ?: it.cameraNumber,
                displayName = me?.name ?: it.displayName,
            )
        }
    }

    private fun connectMediaIfNeeded(joined: ControlState.Joined) {
        if (lastLivekitToken == joined.livekit.token) {
            return
        }
        lastLivekitToken = joined.livekit.token
        val url = selection.value.server?.livekitUrl ?: joined.livekit.url
        scope.launch {
            media.connectDirect(url = url, token = joined.livekit.token)
        }
    }

    private fun startSessionService(roomName: String) {
        if (serviceRoom == roomName) {
            return
        }
        if (serviceRoom != null) {
            runCatching { service.stop() }
        }
        val serviceStarted = runCatching { service.start(roomName) }.isSuccess
        if (serviceStarted) {
            serviceRoom = roomName
            serviceRunning.value = true
        }
    }

    private fun stopSessionService() {
        if (serviceRoom != null) {
            runCatching { service.stop() }
            serviceRoom = null
        }
        serviceRunning.value = false
    }

    private fun endLocalSession() {
        if (serviceRoom != null || lastLivekitToken != null) {
            media.disconnect()
            stopSessionService()
        }
        lastLivekitToken = null
        selection.update {
            it.copy(
                roomName = "",
                cameraNumber = null,
            )
        }
    }
}
