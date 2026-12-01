package net.wp.client.ui

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import net.wp.client.core.Core
import net.wp.client.R

/**
 * Full-screen gate in front of the whole app. Uses biometrics when available
 * and falls back to the device PIN/pattern via BiometricPrompt's credential
 * option on older releases.
 */
@Composable
fun LockScreen() {
    val ctx = LocalContext.current
    val activity = ctx as? FragmentActivity
    var error by remember { mutableStateOf("") }

    fun prompt() {
        if (activity == null) return
        val manager = BiometricManager.from(ctx)
        val allowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        }
        val can = manager.canAuthenticate(allowed)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            error = "Bu cihazda biyometri veya ekran kilidi kurulu değil."
            return
        }
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                error = ""
                Core.unlockNow()
            }

            override fun onAuthenticationError(code: Int, msg: CharSequence) {
                error = msg.toString()
            }
        }
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(ctx), callback)
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("witty kilitli")
            .setSubtitle("Kilidi açmak için doğrula")
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setAllowedAuthenticators(allowed)
                } else {
                    @Suppress("DEPRECATION")
                    setDeviceCredentialAllowed(true)
                }
            }
            .build()
        prompt.authenticate(info)
    }

    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(32.dp),
        ) {
            Text(stringResource(R.string.wp_2), fontSize = 40.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.uygulama_kilitli), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "Mesajlarını görmek için kimliğini doğrula.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (error.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
            Button(onClick = { prompt() }) { Text(stringResource(R.string.kilidi_ac)) }
        }
    }
}
