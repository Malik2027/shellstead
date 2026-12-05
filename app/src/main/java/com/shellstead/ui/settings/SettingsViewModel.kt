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
import com.shellstead.ssh.SshKeyImporter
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

    /** Imports a private key file's text. [onDone] gets null on success or a user-readable error. */
    fun importKey(name: String, text: String, passphrase: String?, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                val imported = SshKeyImporter.import(text, passphrase, comment = "shellstead-import")
                    .getOrElse { return@withContext it.message ?: "Could not import this key." }
                if (keyDao.getAllKeys().first().any { it.fingerprint == imported.fingerprint }) {
                    return@withContext "This key is already imported."
                }
                keyDao.insert(
                    KeyEntity(
                        name = name.trim().ifEmpty { "Imported key" },
                        keyType = imported.keyType,
                        encryptedPrivateKey = KeyVault.cipher.encrypt(imported.privateKeyPem),
                        publicKey = imported.publicKeyLine,
                        comment = "shellstead-import",
                        fingerprint = imported.fingerprint,
                        passphraseProtected = imported.passphraseProtected
                    )
                )
                null
            }
            if (error == null) _operationResult.value = "Key imported: ${name.trim().ifEmpty { "Imported key" }}"
            onDone(error)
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
