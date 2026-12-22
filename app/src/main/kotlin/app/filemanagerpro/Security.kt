package app.filemanagerpro

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import app.filemanagerpro.engine.DeviceKey
import app.filemanagerpro.ui.AppLogo
import app.filemanagerpro.ui.AppTheme
import app.filemanagerpro.ui.Frame
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Kept in the phone's secure hardware. It can be used on this phone but never read out. */
class PhoneKey : DeviceKey {
    private val store by lazy { KeyStore.getInstance(STORE).apply { load(null) } }

    override fun wrap(data: ByteArray): ByteArray = checked {
        val key = store.getKey(NAME, null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(
                KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
        cipher.iv + cipher.doFinal(data)
    }

    override fun unwrap(data: ByteArray): ByteArray = checked {
        val key = store.getKey(NAME, null) ?: throw GeneralSecurityException("No key on this phone")
        Cipher.getInstance(CIPHER).run {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, IV))
            doFinal(data, IV, data.size - IV)
        }
    }

    private inline fun <T> checked(step: () -> T): T = try {
        step()
    } catch (e: ProviderException) {
        throw GeneralSecurityException(e)
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val NAME = "vault"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV = 12
    }
}

/**
 * Watches all of the app's screens, the document readers included. With the app lock on, every one of them stays
 * invisible until the phone's own fingerprint, face or screen lock has been confirmed.
 */
class Guard(private val app: App) : Application.ActivityLifecycleCallbacks {
    private val prefs = app.getSharedPreferences("settings", Application.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var visible = 0
    private var leftAt = 0L
    private var unlocked = false

    var isOn: Boolean
        get() = prefs.getBoolean("appLock", false)
        set(value) {
            unlocked = true
            prefs.edit { putBoolean("appLock", value) }
        }

    /** Without a screen lock on the phone there is nothing to ask for. */
    val canLock: Boolean get() = app.getSystemService(KeyguardManager::class.java).isDeviceSecure

    private val needsUnlock get() = isOn && !unlocked && canLock

    /** Screens that were opened while the vault was open, and so may show one of its files. */
    private val vaultScreens = LinkedHashSet<Activity>()

    /** Runs once the last of them is destroyed, so their documents are no longer on screen. */
    private var afterVaultScreens: (() -> Unit)? = null

    fun closeVaultScreens(then: () -> Unit) {
        if (vaultScreens.isEmpty()) return then()
        val earlier = afterVaultScreens
        afterVaultScreens = { earlier?.invoke(); then() }
        vaultScreens.toList().forEach(Activity::finish)
    }

    fun unlocked() {
        unlocked = true
    }

    override fun onActivityStarted(activity: Activity) {
        if (visible++ == 0) {
            main.removeCallbacksAndMessages(null)
            if (SystemClock.elapsedRealtime() - leftAt > APP_GRACE_MS) unlocked = false
        }
        if (activity is LockActivity) return
        // Keeps the files out of the list of recent apps as well.
        // A document opened from the vault must not end up there or in a screenshot either.
        if (isOn || (app.vaultOpen && activity !is MainActivity)) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (needsUnlock) {
            activity.window.decorView.visibility = View.INVISIBLE
            activity.startActivity(Intent(activity, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity !is LockActivity && !needsUnlock) activity.window.decorView.visibility = View.VISIBLE
    }

    override fun onActivityStopped(activity: Activity) {
        if (--visible > 0) return
        leftAt = SystemClock.elapsedRealtime()
        main.postDelayed(app::lockVault, VAULT_GRACE_MS)
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) {
        if (app.vaultOpen && activity !is MainActivity && activity !is EditActivity && activity !is LockActivity) vaultScreens.add(activity)
    }

    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) {
        if (!vaultScreens.remove(activity) || vaultScreens.isNotEmpty()) return
        afterVaultScreens?.also { afterVaultScreens = null }?.invoke()
    }

    private companion object {
        /** Long enough for picking an app to share with, short enough for a phone left on a table. */
        const val APP_GRACE_MS = 30_000L
        const val VAULT_GRACE_MS = 60_000L
    }
}

/** Asks for the phone's own lock. Covers the app when it is locked, and confirms turning the lock on or off. */
class LockActivity : ComponentActivity() {
    private var asking: CancellationSignal? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.auto(0, 0))
        setContent {
            BackHandler(!isConfirming) { moveTaskToBack(true) }
            AppTheme {
                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AppLogo(76.dp)
                    Text("Rapid File Manager", Modifier.padding(top = 20.dp, bottom = 28.dp), MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall)
                    Button(::ask, shape = MaterialTheme.shapes.small) { Text(if (isConfirming) "Confirm" else "Unlock") }
                }
            }
        }
    }

    private val isConfirming get() = intent.getBooleanExtra(CONFIRM, false)

    override fun onResume() {
        super.onResume()
        if (asking == null) ask()
    }

    override fun onDestroy() {
        asking?.cancel()
        super.onDestroy()
    }

    private fun ask() {
        asking?.cancel()
        val signal = CancellationSignal()
        asking = signal
        BiometricPrompt.Builder(this)
            .setTitle(if (isConfirming) "Confirm it's you" else "Unlock Rapid File Manager")
            .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
            .build()
            .authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    (application as App).guard.unlocked()
                    setResult(RESULT_OK)
                    finish()
                }

                // Cancelled: the button asks again. Turning the lock on or off is simply dropped.
                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    if (isConfirming && !signal.isCanceled) finish()
                }
            })
    }

    companion object {
        const val CONFIRM = "confirm"
    }
}
