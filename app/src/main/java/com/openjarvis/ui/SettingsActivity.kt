
package com.openjarvis.ui

import android.content.SharedPreferences
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.openjarvis.ui.settings.SettingsScreen
import com.openjarvis.ui.theme.OpenJarvisTheme

class SettingsActivity : ComponentActivity() {

    private var prefs: SharedPreferences? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)

        try {
            val masterKey = MasterKey.Builder(this)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            prefs = EncryptedSharedPreferences.create(
                this,
                "iris_encrypted_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (exception: Exception) {
            Toast.makeText(
                this,
                "Não foi possível inicializar o armazenamento seguro.",
                Toast.LENGTH_LONG
            ).show()
        }

        setContent {
            OpenJarvisTheme {
                SettingsScreen(
                    onNavigateBack = { finish() },
                    onSaveProvider = { name, baseUrl, apiKey, model ->
                        saveProviderSettings(
                            name,
                            baseUrl,
                            apiKey,
                            model
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    private fun saveProviderSettings(
        name: String,
        baseUrl: String,
        apiKey: String,
        model: String
    ) {
        val storage = prefs

        if (storage == null) {
            Toast.makeText(
                this,
                "Armazenamento seguro indisponível.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        try {
            storage.edit()
                .putString("provider_name", name)
                .putString("provider_base_url", baseUrl)
                .putString("provider_api_key", apiKey)
                .putString("provider_model", model)
                .apply()

            Toast.makeText(
                this,
                "Configurações salvas.",
                Toast.LENGTH_SHORT
            ).show()

        } catch (exception: Exception) {
            Toast.makeText(
                this,
                "Erro ao salvar as configurações.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
