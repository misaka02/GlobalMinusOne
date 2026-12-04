package com.example.globalminusone.service.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import com.example.globalminusone.system.media.MediaSessionMetadataBridge

/**
 * Optional, opt-in NotificationListenerService used solely to read active MediaSession
 * metadata/album art when the user explicitly grants notification access in system settings.
 */
class MediaSessionNotificationListener : NotificationListenerService() {
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private val controllerCallbacks = LinkedHashMap<MediaController, MediaController.Callback>()
    private var latestControllers: List<MediaController> = emptyList()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onListenerConnected() {
        super.onListenerConnected()
        registerSessionsObserver()
    }

    override fun onListenerDisconnected() {
        unregisterSessionsObserver()
        MediaSessionMetadataBridge.updateFromControllers(null)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        unregisterSessionsObserver()
        MediaSessionMetadataBridge.updateFromControllers(null)
        super.onDestroy()
    }

    private fun registerSessionsObserver() {
        unregisterSessionsObserver()
        val mgr = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(this, MediaSessionNotificationListener::class.java)
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            syncControllersAndPublish(controllers)
        }
        mediaSessionManager = mgr
        activeListener = listener
        runCatching {
            mgr.addOnActiveSessionsChangedListener(listener, component, mainHandler)
            syncControllersAndPublish(mgr.getActiveSessions(component))
        }
    }

    private fun syncControllersAndPublish(controllers: List<MediaController>?) {
        val nextList = controllers.orEmpty()
        latestControllers = nextList
        val nextSet = nextList.toSet()
        val iter = controllerCallbacks.entries.iterator()
        while (iter.hasNext()) {
            val (ctrl, cb) = iter.next()
            if (ctrl !in nextSet) {
                runCatching { ctrl.unregisterCallback(cb) }
                iter.remove()
            }
        }
        for (ctrl in nextList) {
            if (!controllerCallbacks.containsKey(ctrl)) {
                val cb = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        MediaSessionMetadataBridge.updateFromControllers(latestControllers)
                    }

                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        MediaSessionMetadataBridge.updateFromControllers(latestControllers)
                    }

                    override fun onSessionDestroyed() {
                        latestControllers = latestControllers.filter { it !== ctrl }
                        runCatching { ctrl.unregisterCallback(this) }
                        controllerCallbacks.remove(ctrl)
                        MediaSessionMetadataBridge.updateFromControllers(latestControllers)
                    }
                }
                if (runCatching { ctrl.registerCallback(cb, mainHandler) }.isSuccess) {
                    controllerCallbacks[ctrl] = cb
                }
            }
        }
        MediaSessionMetadataBridge.updateFromControllers(nextList)
    }

    private fun unregisterSessionsObserver() {
        controllerCallbacks.forEach { (ctrl, cb) -> runCatching { ctrl.unregisterCallback(cb) } }
        controllerCallbacks.clear()
        latestControllers = emptyList()
        val mgr = mediaSessionManager
        val listener = activeListener
        if (mgr != null && listener != null) {
            runCatching { mgr.removeOnActiveSessionsChangedListener(listener) }
        }
        activeListener = null
        mediaSessionManager = null
    }
}
