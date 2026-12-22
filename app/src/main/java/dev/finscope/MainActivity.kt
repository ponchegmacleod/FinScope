package dev.finscope

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.AndroidEntryPoint
import dev.finscope.ui.FinScopeRoot

@AndroidEntryPoint
class MainActivity: FragmentActivity() {
    private val vm: FinanceVm by viewModels()
    private var resumed=false
    private var secured=true
    private lateinit var biometric: BiometricPrompt
    private val strength=BiometricManager.Authenticators.BIOMETRIC_STRONG

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT>=33) setRecentsScreenshotEnabled(false)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE,WindowManager.LayoutParams.FLAG_SECURE)
        biometric=BiometricPrompt(this,ContextCompat.getMainExecutor(this),object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (vm.device.value?.bio==true && vm.locked.value) vm.unlock()
            }
        })
        if(savedInstanceState==null) incoming(intent)
        setContent { FinScopeRoot(vm,this) }
    }
    fun canUseBio()=BiometricManager.from(this).canAuthenticate(strength)==BiometricManager.BIOMETRIC_SUCCESS
    fun promptBiometric() {
        if(!canUseBio()) {
            vm.notify("Нет доступной сильной биометрии. Введите PIN приложения")
            return
        }
        biometric.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Открыть FinScope")
            .setNegativeButtonText("Использовать PIN").setAllowedAuthenticators(strength).build())
    }
    fun appearance(dark: Boolean,secure: Boolean) {
        secured=secure
        WindowCompat.getInsetsController(window,window.decorView).apply {
            isAppearanceLightStatusBars=!dark
            isAppearanceLightNavigationBars=!dark
        }
        secure(secure || !resumed)
    }
    private fun secure(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    override fun onPause() {
        resumed=false
        secure(true)
        super.onPause()
    }
    override fun onStop() {
        if (!isChangingConfigurations) vm.pause()
        super.onStop()
    }
    override fun onResume() {
        super.onResume()
        resumed=true
        vm.resume()
        secure(secured || vm.locked.value)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming(intent)
    }
    @Suppress("DEPRECATION")
    private fun incoming(intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_SEND,Intent.ACTION_SEND_MULTIPLE,Intent.ACTION_VIEW)) return
        val uris=runCatching {
            buildSet {
                intent.data?.let(::add)
                intent.clipData?.let { clip -> repeat(minOf(65,clip.itemCount)) { clip.getItemAt(it).uri?.let(::add) } }
                if (intent.action==Intent.ACTION_SEND) intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(::add)
                if (intent.action==Intent.ACTION_SEND_MULTIPLE) intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(::addAll)
            }.filter { it.scheme=="content" }
        }.getOrNull().orEmpty()
        if (uris.isNotEmpty()) vm.incoming.value=uris
    }
}
