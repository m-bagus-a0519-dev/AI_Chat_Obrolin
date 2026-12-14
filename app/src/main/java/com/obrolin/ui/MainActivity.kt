package com.obrolin.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.obrolin.AppContainer
import com.obrolin.ObrolinApp
import com.obrolin.SharePayload
import com.obrolin.ui.chat.ChatScreen
import com.obrolin.ui.chat.ChatViewModel
import com.obrolin.ui.screens.PrivateScreen
import com.obrolin.ui.screens.ProviderEditScreen
import com.obrolin.ui.screens.ProvidersScreen
import com.obrolin.ui.screens.SavedScreen
import com.obrolin.ui.screens.SettingsScreen
import com.obrolin.ui.screens.UsageScreen
import com.obrolin.ui.screens.WebAccessScreen
import com.obrolin.ui.theme.ObrolinTheme

class MainActivity : FragmentActivity() {

    private val container: AppContainer get() = (application as ObrolinApp).container

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by container.settings.state.collectAsState()
            ObrolinTheme(settings.theme) { AppNav(container, this) }
        }
        if (savedInstanceState == null) handleShare(intent)
        askNotificationOnce()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onStart() {
        super.onStart()
        container.engine.appVisible = true
        container.vault.onForeground(container.settings.state.value.privateTimeoutMin)
    }

    override fun onStop() {
        super.onStop()
        container.engine.appVisible = false
        container.vault.backgroundSince = System.currentTimeMillis()
    }

    /** Sekali saja: minta izin notifikasi (Android 13+) untuk "jawaban selesai" & "saldo habis". */
    private fun askNotificationOnce() {
        val s = container.settings.state.value
        if (s.askedNotificationPermission) return
        container.settings.update { it.copy(askedNotificationPermission = true) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !container.notifier.canPost()) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** "Bagikan ke Obrolin": teks, gambar, PDF, dokumen dari app lain. */
    private fun handleShare(intent: Intent?) {
        if (intent == null) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.toList() ?: emptyList()
            else -> return
        }
        if (text == null && uris.isEmpty()) return
        container.share.value = SharePayload(text, uris)
    }

    /** Verifikasi sidik jari/wajah/PIN perangkat. Tanpa kunci layar: langsung lolos dengan peringatan. */
    fun authenticate(title: String, onOk: () -> Unit, onNoLock: () -> Unit, onFail: (String) -> Unit) {
        val auth = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(auth) != BiometricManager.BIOMETRIC_SUCCESS) {
            onNoLock()
            return
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onFail(errString.toString())
            })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("Verifikasi untuk membuka Chat privat")
                .setAllowedAuthenticators(auth)
                .build()
        )
    }
}

object Routes {
    const val CHAT = "chat"
    const val SETTINGS = "settings"
    const val PROVIDERS = "providers"
    const val PROVIDER_EDIT = "provider/{id}"
    const val USAGE = "usage"
    const val SAVED = "saved"
    const val PRIVATE = "private"
    const val WEB = "web"
    fun providerEdit(id: String) = "provider/$id"
}

@Composable
private fun AppNav(container: AppContainer, activity: MainActivity) {
    val nav = rememberNavController()
    val chatVm: ChatViewModel = viewModel { ChatViewModel(container) }

    fun openChat(id: String?, isPriv: Boolean = false) {
        chatVm.openChat(id, isPriv)
        nav.popBackStack(Routes.CHAT, inclusive = false)
    }

    NavHost(navController = nav, startDestination = Routes.CHAT) {
        composable(Routes.CHAT) {
            ChatScreen(container, chatVm, activity, onNavigate = { nav.navigate(it) })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(container, onBack = { nav.popBackStack() }, onNavigate = { nav.navigate(it) })
        }
        composable(Routes.PROVIDERS) {
            ProvidersScreen(container, onBack = { nav.popBackStack() }, onEdit = { nav.navigate(Routes.providerEdit(it)) })
        }
        composable(Routes.PROVIDER_EDIT) { entry ->
            ProviderEditScreen(container, entry.arguments?.getString("id") ?: "new", onBack = { nav.popBackStack() })
        }
        composable(Routes.USAGE) {
            UsageScreen(container, onBack = { nav.popBackStack() }, onOpenChat = { openChat(it) })
        }
        composable(Routes.SAVED) {
            SavedScreen(container, onBack = { nav.popBackStack() }, onOpenChat = { openChat(it) })
        }
        composable(Routes.WEB) {
            WebAccessScreen(container, onBack = { nav.popBackStack() })
        }
        composable(Routes.PRIVATE) {
            PrivateScreen(
                container, activity,
                onBack = { nav.popBackStack() },
                onOpenChat = { openChat(it) },
                onNewPrivate = { openChat(null, isPriv = true) }
            )
        }
    }
}
