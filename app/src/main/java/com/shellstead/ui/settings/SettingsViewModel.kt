package com.shellstead.ui.settings

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import android.provider.DocumentsContract
import com.shellstead.backup.BackupCodec
import com.shellstead.backup.BackupException
import com.shellstead.backup.BackupService
import com.shellstead.crypto.KeyVault
import com.shellstead.data.AppDatabase
import com.shellstead.data.KeyEntity
import com.shellstead.data.KnownHostEntity
import com.shellstead.data.SnippetEntity
import com.shellstead.snippets.SnippetTemplate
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

    val knownHosts: StateFlow<List<KnownHostEntity>> = db.knownHostDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun forgetHost(hostId: String) {
        viewModelScope.launch(Dispatchers.IO) { db.knownHostDao().deleteByHost(hostId) }
    }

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

    val snippets: StateFlow<List<SnippetEntity>> = db.snippetDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Saves a snippet. Returns a problem to show the user, or null when it was saved. */
    fun saveSnippet(existing: SnippetEntity?, name: String, command: String, runImmediately: Boolean): String? {
        val cleanCommand = command.trimEnd('\n', '\r')
        SnippetTemplate.problem(name.trim(), cleanCommand)?.let { return it }
        viewModelScope.launch(Dispatchers.IO) {
            val dao = db.snippetDao()
            if (existing == null) {
                dao.insert(SnippetEntity(name = name.trim(), command = cleanCommand, runImmediately = runImmediately))
            } else {
                dao.update(existing.copy(name = name.trim(), command = cleanCommand, runImmediately = runImmediately))
            }
        }
        return null
    }

    fun deleteSnippet(id: Long) {
        viewModelScope.launch(Dispatchers.IO) { db.snippetDao().deleteById(id) }
    }

    private val backupService by lazy { BackupService(db, KeyVault.cipher) }

    /** Writes an encrypted backup to [uri]. [onDone] gets null on success or a user-readable error. */
    fun exportBackup(uri: Uri, passphrase: String, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            val chars = passphrase.toCharArray()
            val resolver = getApplication<Application>().contentResolver
            val error = withContext(Dispatchers.IO) {
                try {
                    val bytes = backupService.export(chars)
                    val stream = resolver.openOutputStream(uri, "wt")
                        ?: return@withContext "Could not write to the chosen location."
                    stream.use { it.write(bytes) }
                    null
                } catch (e: Exception) {
                    // Do not leave an empty or half-written file behind.
                    runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                    "Could not create the backup: ${e.message ?: e.javaClass.simpleName}"
                } finally {
                    chars.fill('\u0000')
                }
            }
            if (error == null) _operationResult.value = "Backup saved. Keep the passphrase safe: it cannot be recovered."
            onDone(error)
        }
    }

    /** Merges a backup file into the app. [onDone] gets null on success or a user-readable error. */
    fun importBackup(uri: Uri, passphrase: String, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            val chars = passphrase.toCharArray()
            val resolver = getApplication<Application>().contentResolver
            val result = withContext(Dispatchers.IO) {
                try {
                    val bytes = resolver.openInputStream(uri)?.use { readLimited(it, BackupCodec.MAX_FILE_BYTES) }
                        ?: return@withContext "Could not open the selected file." to null
                    null to backupService.import(bytes, chars)
                } catch (e: BackupException) {
                    e.message to null
                } catch (e: Exception) {
                    "Could not import the backup: ${e.message ?: e.javaClass.simpleName}" to null
                } finally {
                    chars.fill('\u0000')
                }
            }
            result.second?.let { _operationResult.value = it.describe() }
            onDone(result.first)
        }
    }

    /** Reads at most [limit] bytes, throwing [BackupException] if the stream is longer. */
    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > limit) {
                throw BackupException(BackupException.Kind.TOO_LARGE, "This file is too large to be a Shellstead backup.")
            }
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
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
