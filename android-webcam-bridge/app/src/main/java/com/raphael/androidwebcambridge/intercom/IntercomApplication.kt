package com.raphael.androidwebcambridge.intercom

import android.app.Application
import android.os.Build
import com.raphael.androidwebcambridge.BuildConfig
import com.raphael.androidwebcambridge.intercom.control.ControlClient
import com.raphael.androidwebcambridge.intercom.control.InMemorySessionTokenStore
import com.raphael.androidwebcambridge.intercom.discovery.DiscoveryService
import com.raphael.androidwebcambridge.intercom.media.HttpMediaTokenClient
import com.raphael.androidwebcambridge.intercom.media.LiveKitOperatorRoom
import com.raphael.androidwebcambridge.intercom.media.OperatorMedia
import com.raphael.androidwebcambridge.intercom.service.OperatorForegroundServiceGateway
import com.raphael.androidwebcambridge.intercom.session.SessionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class IntercomApplication : Application() {
    lateinit var sessionController: SessionController
        private set

    override fun onCreate() {
        super.onCreate()
        val deviceName = Build.MODEL?.takeIf(String::isNotBlank) ?: "Operator"
        sessionController = SessionController(
            discovery = DiscoveryService(this),
            control = ControlClient(
                appVersion = BuildConfig.VERSION_NAME,
                clientName = deviceName,
                tokenStore = InMemorySessionTokenStore(),
            ),
            media = OperatorMedia(
                tokenClient = HttpMediaTokenClient(),
                createRoom = { LiveKitOperatorRoom(applicationContext) },
            ),
            service = OperatorForegroundServiceGateway(this),
            defaultDisplayName = deviceName,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        sessionController.start()
    }
}
