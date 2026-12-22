package com.raphael.androidwebcambridge.bridge

import org.json.JSONArray
import org.json.JSONObject

enum class TallyState {
    IDLE,
    PREVIEW,
    PROGRAM,
}

enum class ResolutionPreset(val label: String, val width: Int, val height: Int) {
    P720("720p", 1280, 720),
    P1080("1080p", 1920, 1080),
    P1440("1440p", 2560, 1440),
    P4K("4k", 3840, 2160),
}

data class LensInfo(
    val cameraId: String,
    val label: String,
    val facing: Int,
    val megapixels: Int,
    val focalLengthMm: Float,
    val aperture: Float?,
    val maxPhysicalZoom: Float = 1.0f,
) {
    fun shortDisplayName(): String = "$label ($megapixels MP)"

    fun toJson(): JSONObject =
        JSONObject()
            .put("cameraId", cameraId)
            .put("label", label)
            .put("facing", facing)
            .put("megapixels", megapixels)
            .put("focalLengthMm", focalLengthMm)
            .put("aperture", aperture ?: JSONObject.NULL)
}

data class BridgeSettings(
    val selectedCameraId: String? = null,
    val physicalZoomRatio: Float = 1f,
    val zoomRatio: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val faceFollowEnabled: Boolean = false,
    val faceFollowStrength: Float = 0.7f,
    val selectedFaceId: Int? = null,
    val exposureCompensation: Int = 0,
    val iso: Int = 0,
    val shutterSpeedMs: Int = 0,
    val whiteBalanceKelvin: Int = 0,
    val focusDistanceDiopters: Float = 0f,
    val focusAuto: Boolean = true,
    val frameRate: Int = 24,
    val resolutionPreset: ResolutionPreset = ResolutionPreset.P1080,
    val jpegQuality: Int = 60, // ponytail: 60 still looks fine on OBS, halves bandwidth vs 95
    val bitrateMbps: Int = 4,
    val focusVelocity: Float = 0.1f,
    val zoomVelocity: Float = 0.1f,
    val screenDimEnabled: Boolean = false,
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("selectedCameraId", selectedCameraId ?: JSONObject.NULL)
            .put("physicalZoomRatio", physicalZoomRatio)
            .put("zoomRatio", zoomRatio)
            .put("panX", panX)
            .put("panY", panY)
            .put("faceFollowEnabled", faceFollowEnabled)
            .put("faceFollowStrength", faceFollowStrength)
            .put("selectedFaceId", selectedFaceId ?: JSONObject.NULL)
            .put("exposureCompensation", exposureCompensation)
            .put("iso", iso)
            .put("shutterSpeedMs", shutterSpeedMs)
            .put("whiteBalanceKelvin", whiteBalanceKelvin)
            .put("focusDistanceDiopters", focusDistanceDiopters)
            .put("focusAuto", focusAuto)
            .put("frameRate", frameRate)
            .put("resolutionPreset", resolutionPreset.name)
            .put("jpegQuality", jpegQuality)
            .put("bitrateMbps", bitrateMbps)
            .put("focusVelocity", focusVelocity)
            .put("zoomVelocity", zoomVelocity)
            .put("screenDimEnabled", screenDimEnabled)

    companion object {
        fun fromQuery(
            query: Map<String, String?>,
            current: BridgeSettings,
        ): BridgeSettings {
            val sampledWhiteBalance =
                query["whiteBalanceSample"]
                    ?.split(",")
                    ?.takeIf { it.size == 3 }
                    ?.mapNotNull(String::toIntOrNull)
                    ?.takeIf { it.size == 3 }
                    ?.let { WhiteBalanceMath.temperatureForColor(it[0], it[1], it[2]) }

            fun <T> read(
                name: String,
                parser: (String) -> T,
                fallback: T,
            ): T = query[name]?.let { raw -> runCatching { parser(raw) }.getOrNull() } ?: fallback

            fun boundedInt(name: String, fallback: Int, range: IntRange): Int =
                read(name, String::toInt, fallback).takeIf { it in range } ?: fallback

            fun boundedFloat(name: String, fallback: Float, range: ClosedFloatingPointRange<Float>): Float {
                val value = read(name, String::toFloat, fallback)
                return value.takeIf { it.isFinite() && it in range } ?: fallback
            }

            fun clampedFloat(name: String, fallback: Float, range: ClosedFloatingPointRange<Float>): Float {
                val value = query[name]?.let { raw -> runCatching { raw.toFloat() }.getOrNull() }
                return if (value != null && value.isFinite()) value.coerceIn(range.start, range.endInclusive) else fallback
            }

            val sampledOrConfiguredWhiteBalance =
                sampledWhiteBalance ?: boundedInt("whiteBalanceKelvin", current.whiteBalanceKelvin, 0..10_000)

            return current.copy(
                selectedCameraId = query["selectedCameraId"] ?: current.selectedCameraId,
                physicalZoomRatio = boundedFloat("physicalZoomRatio", current.physicalZoomRatio, 1f..10f),
                zoomRatio = boundedFloat("zoomRatio", current.zoomRatio, 1f..10f),
                panX = boundedFloat("panX", current.panX, -1f..1f),
                panY = boundedFloat("panY", current.panY, -1f..1f),
                faceFollowEnabled = query["faceFollowEnabled"]?.let { it == "true" || it == "1" } ?: current.faceFollowEnabled,
                faceFollowStrength = clampedFloat("faceFollowStrength", current.faceFollowStrength, 0.1f..1f),
                selectedFaceId =
                    when (val rawSelectedFaceId = query["selectedFaceId"]) {
                        null -> current.selectedFaceId
                        else ->
                            rawSelectedFaceId.toIntOrNull()?.let { faceId ->
                                when {
                                    faceId == -1 -> null
                                    faceId >= 0 -> faceId
                                    else -> current.selectedFaceId
                                }
                            } ?: current.selectedFaceId
                    },
                exposureCompensation = boundedInt("exposureCompensation", current.exposureCompensation, -6..6),
                iso = boundedInt("iso", current.iso, 0..6_400).let { if (it == 0 || it >= 100) it else current.iso },
                shutterSpeedMs = boundedInt("shutterSpeedMs", current.shutterSpeedMs, 0..500),
                whiteBalanceKelvin =
                    sampledOrConfiguredWhiteBalance.takeIf { it == 0 || it in 2_500..10_000 }
                        ?: current.whiteBalanceKelvin,
                focusDistanceDiopters = boundedFloat("focusDistanceDiopters", current.focusDistanceDiopters, 0f..100f),
                focusAuto =
                    query["focusAuto"]?.let { it.lowercase() == "true" || it == "1" } ?: current.focusAuto,
                frameRate = boundedInt("frameRate", current.frameRate, 24..60),
                resolutionPreset = read("resolutionPreset", ResolutionPreset::valueOf, current.resolutionPreset),
                jpegQuality = boundedInt("jpegQuality", current.jpegQuality, 1..100),
                bitrateMbps = boundedInt("bitrateMbps", current.bitrateMbps, 1..100),
                focusVelocity = boundedFloat("focusVelocity", current.focusVelocity, 0f..1f),
                zoomVelocity = boundedFloat("zoomVelocity", current.zoomVelocity, 0f..1f),
                screenDimEnabled = query["screenDimEnabled"]?.let { it == "true" || it == "1" } ?: current.screenDimEnabled,
            )
        }
    }
}

data class DetectedFace(
    val id: Int,
    // Coordinates and dimensions are normalized within the uncropped source frame.
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("x", x)
            .put("y", y)
            .put("width", width)
            .put("height", height)
}

data class BridgeState(
    val serverRunning: Boolean = false,
    val streaming: Boolean = false,
    val connectedClients: Int = 0,
    val lastFrameAt: Long? = null,
    val statusMessage: String = "Starting",
    val errorMessage: String? = null,
    val dashboardUrl: String = "",
    val streamUrl: String = "",
    val settings: BridgeSettings = BridgeSettings(),
    val detectedFaces: List<DetectedFace> = emptyList(),
    val selectedFaceId: Int? = null,
    val cameraReady: Boolean = false,
    val cameraStatus: String = "Waiting for preview",
    val obsActive: Boolean = false,
    val tallyState: TallyState = TallyState.IDLE,
    val cameraRebindToken: Int = 0,
    val localIpAddress: String = "",
    val relayHost: String = "",
    val relaySourceName: String = "",
    val lensDisplayName: String = "",
    val availableLenses: List<LensInfo> = emptyList(),
    val activeRail: RailType? = null,
    val relayDiscoveryStatus: String = "",
    val batteryLevel: Int = -1,
    val operatorSpeaking: Boolean = false,
    val maxPhysicalZoom: Float = 3.0f, // ponytail: safe default, updated when lens selected
) {
    enum class RailType { FOCUS, ZOOM, ISO, SHUTTER }

    fun toJson(): JSONObject =
        JSONObject()
            .put("serverRunning", serverRunning)
            .put("streaming", streaming)
            .put("connectedClients", connectedClients)
            .put("lastFrameAt", lastFrameAt ?: JSONObject.NULL)
            .put("statusMessage", statusMessage)
            .put("errorMessage", errorMessage ?: JSONObject.NULL)
            .put("dashboardUrl", dashboardUrl)
            .put("streamUrl", streamUrl)
            .put("settings", settings.toJson())
            .put("detectedFaces", JSONArray(detectedFaces.map { it.toJson() }))
            .put("selectedFaceId", selectedFaceId ?: JSONObject.NULL)
            .put("cameraReady", cameraReady)
            .put("cameraStatus", cameraStatus)
            .put("obsActive", obsActive)
            .put("tallyState", tallyState.name)
            .put("cameraRebindToken", cameraRebindToken)
            .put("localIpAddress", localIpAddress)
            .put("availableLenses", JSONArray(availableLenses.map { it.toJson() }))
            .put("relayHost", relayHost)
            .put("relaySourceName", relaySourceName)
            .put("relayDiscoveryStatus", relayDiscoveryStatus)
            .put("batteryLevel", batteryLevel)
            .put("operatorSpeaking", operatorSpeaking)
}

// ponytail: explicit ms unit; value is already milliseconds, so "1/x" was misleading
fun formatShutter(ms: Int): String = if (ms == 0) "AUTO" else "${ms}ms"

fun dashboardPath(): String = "/dashboard"
