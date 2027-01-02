package com.braviafamily.tv

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.room.Room
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import com.braviafamily.tv.data.repository.publicImageRequest
import com.braviafamily.tv.data.repository.isIndexedStill
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import com.braviafamily.tv.data.db.*
import com.braviafamily.tv.data.prefs.SettingsStore
import com.braviafamily.tv.data.quark.*
import com.braviafamily.tv.data.repository.MediaSyncRepository
import com.braviafamily.tv.hdmi.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.net.Inet4Address

class BraviaFamilyApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache { MemoryCache.Builder(this).maxSizeBytes(16 * 1024 * 1024).build() }
        .okHttpClient {
            OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES).followSslRedirects(false)
                .addNetworkInterceptor { chain ->
                    val image = chain.request().publicImageRequest()
                    val indexed = image.isIndexedStill(chain.call().request().url, repo.catalog.value)
                    chain.proceed(if (indexed) api.cookies.decorate(image) else image)
                }
                .build()
        }.build()

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings by lazy { SettingsStore(this) }
    val hdmi by lazy { HdmiInputSwitcher(this) }
    private val db by lazy { Room.databaseBuilder(this, FamilyDatabase::class.java, "family.db")
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().library() }
    internal val fast by lazy { com.braviafamily.tv.player.PlaybackPrewarmer(this) }
    val api by lazy {
        QuarkApiClient(QuarkCookieStore(settings.secret("quark")) { settings.store("quark", it) }).also {
            it.accountChanged = fast::resetAccount
            it.cookies.driveSessionLost = fast::resetAccount
        }
    }
    val repo by lazy { MediaSyncRepository(db, settings, api, scope) }
    private val saves = Channel<ProgressUpdate>(Channel.UNLIMITED)
    var homePressed = false

    override fun onCreate() {
        super.onCreate()
        fast.store.initialize()
        ContextCompat.registerReceiver(this, BootAndWakeReceiver(), IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch(Dispatchers.IO) {
            for (item in saves) db.saveProgress(item)
        }
        scope.launch(Dispatchers.IO) {
            if (api.cookies.value.isNotEmpty()) runCatching { api.member() }
            else fast.resetAccount()
        }
    }

    fun save(item: ProgressUpdate) { saves.trySend(item) }

    private val network get() = getSystemService(ConnectivityManager::class.java)
    fun ip(): String? = network.getLinkProperties(network.activeNetwork)?.linkAddresses
        ?.map { it.address }?.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

    fun networkLabel(): String {
        val n = network.getNetworkCapabilities(network.activeNetwork) ?: return "离线"
        return if (n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) "Wi-Fi" else "网络在线"
    }

    fun shortcuts(): Boolean = Settings.Secure.getString(contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').any {
        it.startsWith(packageName + "/") && it.endsWith("RemoteShortcutAccessibilityService")
    }

    internal suspend fun cacheStats() = fast.store.cacheStats()
    internal suspend fun clearMediaCache() = fast.clearAllCache()

    fun diagnostics(forTv: Boolean = false): Map<String, Any> {
        val config = settings.current.value
        val selected = HdmiPolicy.select(hdmi.inputs(), config.hdmi, config.port)
        val values = linkedMapOf("型号" to Build.MODEL, "Android" to Build.VERSION.RELEASE,
            "ABI" to Build.SUPPORTED_ABIS.joinToString(), "彩键服务" to if (shortcuts()) "已开启" else "未开启")
        if (forTv) {
            values["网络"] = networkLabel()
            values["HDMI"] = if (selected == null) "待确认" else "HDMI ${config.port} · 已识别"
        } else {
            values["IP"] = ip() ?: "无私网连接"
            values["剩余空间"] = (StatFs(filesDir.path).availableBytes / 1048576).toString() + " MB"
            values["HDMI"] = selected?.id ?: "待确认"
        }
        values["片单"] = repo.syncStatus.value
        return values
    }
}
