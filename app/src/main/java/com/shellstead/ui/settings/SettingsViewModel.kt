package com.shellstead.ui.settings

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shellstead.crypto.KeyVault
import com.shellstead.data.AppDatabase
import com.shellstead.data.KeyEntity
import com.shellstead.data.KeyType
import com.shellstead.ssh.SshKeyGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ViewModel for the Settings screen.
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "SettingsViewModel"
    }

    private val db = AppDatabase.getInstance(application)
    private val keyDao = db.keyDao()

    val keys: StateFlow<List<KeyEntity>> = keyDao
        .getAllKeys()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _operationResult = MutableStateFlow<String?>(null)
    val operationResult: StateFlow<String?> = _operationResult.asStateFlow()

    /**
     * Generates a new SSH key pair in standard OpenSSH/PEM format.
     * Uses JSch's built-in KeyPair generation which produces valid SSH keys.
     */
    fun generateKey(type: KeyType) {
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val generated = SshKeyGenerator.generate(type)
                    val name = "Generated ${type.name.replace("_", " ")}"
                    keyDao.insert(
                        KeyEntity(
                            name = name,
                            keyType = type,
                            encryptedPrivateKey = KeyVault.cipher.encrypt(generated.privateKeyPem),
                            publicKey = generated.publicKeyLine,
                            comment = "shellstead@android",
                            fingerprint = generated.fingerprint
                        )
                    )
                    "Key generated successfully: $name"
                }
                _operationResult.value = result
                Log.d(TAG, result)
            } catch (e: Exception) {
                Log.e(TAG, "Key generation failed", e)
                _operationResult.value = "Key generation failed: ${e.message}"
            }
        }
    }

    /**
     * Deletes an SSH key.
     */
    fun deleteKey(keyId: Long) {
        viewModelScope.launch {
            keyDao.deleteById(keyId)
        }
    }

    /**
     * Clears the operation result message.
     */
    fun clearOperationResult() {
        _operationResult.value = null
    }
}
