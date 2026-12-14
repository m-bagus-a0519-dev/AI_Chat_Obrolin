package com.obrolin

import android.app.Application
import android.net.Uri
import android.util.Log
import com.obrolin.data.db.AppDatabase
import com.obrolin.data.remote.ApiClient
import com.obrolin.data.repo.ChatRepository
import com.obrolin.data.repo.ModelRepository
import com.obrolin.data.repo.ProviderRepository
import com.obrolin.data.repo.SettingsStore
import com.obrolin.data.secure.ApiKeyStore
import com.obrolin.data.secure.PrivateCrypto
import com.obrolin.data.secure.PrivateVault
import com.obrolin.domain.FileExtractor
import com.obrolin.engine.BackupManager
import com.obrolin.engine.ChatEngine
import com.obrolin.engine.Notifier
import com.obrolin.server.WebServer
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** Isi yang dibagikan dari app lain lewat "Bagikan ke Obrolin". */
data class SharePayload(val text: String?, val uris: List<Uri>)

/** DI manual: satu wadah berisi semua dependensi. */
class AppContainer(val app: Application) {
    val json = Json { ignoreUnknownKeys = true; isLenient = true }
    val db = AppDatabase.build(app)
    val api = ApiClient(json)
    val keys = ApiKeyStore(app)
    val crypto = PrivateCrypto()
    val vault = PrivateVault()
    val settings = SettingsStore(app)
    val providers = ProviderRepository(db, keys)
    val models = ModelRepository(db, api)
    val chats = ChatRepository(db, crypto)
    val files = FileExtractor(app)
    val notifier = Notifier(app)

    /** Error di coroutine latar belakang dicatat, tidak membuat app force close. */
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e("Obrolin", "Error latar belakang", e) }
    )

    val engine: ChatEngine by lazy { ChatEngine(app, this) }
    val backup: BackupManager by lazy { BackupManager(app, this) }
    val sandbox: com.obrolin.engine.JsSandbox by lazy { com.obrolin.engine.JsSandbox(app) }

    /** Server web untuk akses dari perangkat lain (iPhone) lewat jaringan lokal / Tailscale. */
    val web: WebServer by lazy { WebServer(app, this) }

    /** Isi share yang menunggu diambil layar Chat. */
    val share = MutableStateFlow<SharePayload?>(null)
}

class ObrolinApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Proses pratinjau HTML: jangan buka database/API key sama sekali, cukup pisahkan folder data WebView.
        if (currentProcess().endsWith(":preview")) {
            if (android.os.Build.VERSION.SDK_INT >= 28) runCatching { android.webkit.WebView.setDataDirectorySuffix("preview") }
            return
        }
        PDFBoxResourceLoader.init(applicationContext)
        container = AppContainer(this)
        container.notifier.ensureChannels()
        container.appScope.launch {
            container.providers.ensureDefaults()
            container.models.seedFallback()
        }
    }

    private fun currentProcess(): String =
        if (android.os.Build.VERSION.SDK_INT >= 28) Application.getProcessName()
        else runCatching { java.io.File("/proc/self/cmdline").readText().trim('\u0000', ' ', '\n') }.getOrDefault(packageName)
}
