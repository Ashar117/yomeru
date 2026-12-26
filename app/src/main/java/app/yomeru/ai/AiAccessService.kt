package app.yomeru.ai

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.connectivityManager
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.powerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.novel.TDMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Answers AI apps for as long as its notification is there.
 *
 * shortcut: after a restart of the phone it begins when Yomeru is opened, add a boot receiver if people miss it.
 */
class AiAccessService : Service() {

    private val ai = Injekt.get<AiAccess>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: HttpServer? = null

    /** Goes up when the line to the relay should be opened anew. */
    private val attempt = MutableStateFlow(0)

    private val wakeLock by lazy {
        powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "yomeru:ai").apply { setReferenceCounted(false) }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = onNetworkChanged()
        override fun onLost(network: Network) = onNetworkChanged()
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = ai.updateWifiAddress()

        private fun onNetworkChanged() {
            ai.updateWifiAddress()
            attempt.update { it + 1 }
        }
    }

    /** While the phone sleeps, the relay hangs up, and nobody tells the phone. */
    private val screenReceiver = object : BroadcastReceiver() {
        private var slept = sleepTime()

        override fun onReceive(context: Context, intent: Intent) {
            val sleptMore = sleepTime() - slept > 60.seconds
            slept = sleepTime()
            if (sleptMore || ai.relayState.value != AiAccess.Relay.CONNECTED) attempt.update { it + 1 }
        }

        private fun sleepTime() = (SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()).milliseconds
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val notification = notificationBuilder(Notifications.CHANNEL_AI_ACCESS) {
            setSmallIcon(R.drawable.ic_mihon)
            setContentTitle(stringResource(TDMR.strings.ai_is_on))
            setContentText(stringResource(TDMR.strings.ai_is_on_summary))
            setOngoing(true)
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                setContentIntent(PendingIntent.getActivity(this@AiAccessService, 0, it, PendingIntent.FLAG_IMMUTABLE))
            }
            val turnOff = Intent(this@AiAccessService, AiAccessService::class.java).setAction(TURN_OFF)
            addAction(
                R.drawable.ic_close_24dp,
                stringResource(TDMR.strings.ai_turn_off),
                PendingIntent.getService(this@AiAccessService, 0, turnOff, PendingIntent.FLAG_IMMUTABLE),
            )
        }.build()
        val type =
            if (Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            ) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
        try {
            ServiceCompat.startForeground(this, Notifications.ID_AI_ACCESS, notification, type)
        } catch (e: IllegalStateException) {
            // Android doesn't allow it from the background. It starts again when the app is opened.
            logcat(LogPriority.WARN, e) { "AI access couldn't start" }
            stopSelf()
            return
        }

        ai.updateWifiAddress()
        connectivityManager.registerDefaultNetworkCallback(networkCallback)
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter(Intent.ACTION_SCREEN_ON),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        startServer()
        scope.launch {
            val relay = RelayClient(::answer)
            combine(ai.preferences.relay.changes(), ai.preferences.phoneKey.changes(), attempt, ::Triple)
                .collectLatest { (address, key, _) ->
                    val url = AiAccess.relayUrl(address).ifEmpty { return@collectLatest }
                    // A phone that changes its network says so several times.
                    delay(500)
                    relay.run(url, key) { ai.relayState.value = it }
                    turnOff()
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TURN_OFF) turnOff()
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        server?.close()
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        runCatching { unregisterReceiver(screenReceiver) }
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    private fun turnOff() {
        ai.preferences.isOn.set(false)
        stopSelf()
    }

    private fun startServer() {
        server = try {
            HttpServer(AiAccess.PORT, ai::isOpenAt) { method, path, headers, body ->
                val key = ai.preferences.phoneKey.get()
                if (AiAccess.opens(path, key)) {
                    answer(method, headers, body)
                } else {
                    ai.computerSetup.answer(method, path, headers, body, AiAccess.wifiPath(key))
                }
            }.apply { start() }
        } catch (e: IOException) {
            logcat(LogPriority.ERROR, e) { "Port ${AiAccess.PORT} is taken" }
            null
        }
    }

    private suspend fun answer(method: String, headers: Map<String, String>, body: String): McpServer.Answer {
        // An AI asks many times in a row, and between two questions the phone must not fall asleep.
        wakeLock.acquire(5.minutes.inWholeMilliseconds)
        ai.preferences.lastAsked.set(System.currentTimeMillis())
        return ai.answer(method, headers, body)
    }

    /** Opens the way again whenever the app is opened. */
    class WithApp(private val context: Context) : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            if (Injekt.get<AiAccess>().preferences.isOn.get()) start(context)
        }
    }

    companion object {
        private const val TURN_OFF = "app.yomeru.ai.TURN_OFF"

        /**
         * Only while the app is visible, because Android forbids it otherwise. Not with startForegroundService, which
         * ends the whole app when a slow phone needs more than a few seconds to open it.
         */
        fun start(context: Context) {
            try {
                context.startService(Intent(context, AiAccessService::class.java))
            } catch (e: IllegalStateException) {
                logcat(LogPriority.WARN, e) { "AI access couldn't start" }
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AiAccessService::class.java))
        }
    }
}
