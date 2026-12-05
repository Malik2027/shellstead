package com.shellstead

import android.app.Application
import android.util.Log
import android.net.ConnectivityManager
import android.net.Network
import com.shellstead.crypto.KeyVault
import com.shellstead.data.AppDatabase
import com.shellstead.data.RoomKnownHostStore
import com.shellstead.service.SshSessionService
import com.shellstead.session.SessionRegistry
import com.shellstead.session.TerminalSession
import com.shellstead.session.UnlockedKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import com.shellstead.ssh.SshSessionManager

/**
 * Application class for the Shellstead app.
 * Handles initialization and cleanup.
 */
class ShellsteadApp : Application() {

    companion object {
        private const val TAG = "ShellsteadApp"

        @Volatile
        private var INSTANCE: ShellsteadApp? = null

        fun getInstance(): ShellsteadApp {
            return INSTANCE ?: throw IllegalStateException("ShellsteadApp not initialized")
        }
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var registry: SessionRegistry
        private set

    private suspend fun loadKey(keyId: Long): UnlockedKey? = withContext(Dispatchers.IO) {
        val dao = AppDatabase.getInstance(this@ShellsteadApp).keyDao()
        val key = dao.getKeyById(keyId) ?: return@withContext null
        val cipher = KeyVault.cipher
        val pem = cipher.decrypt(key.encryptedPrivateKey)
        if (!cipher.isEncrypted(key.encryptedPrivateKey)) {
            dao.update(key.copy(encryptedPrivateKey = cipher.encrypt(pem)))
        }
        UnlockedKey(pem, key.passphraseProtected)
    }

    override fun onCreate() {
        super.onCreate()
        INSTANCE = this

        // Capture crashes to app files for later diagnosis
        CrashLogger.install(this)

        // Initialize database
        Log.d(TAG, "Initializing database...")
        AppDatabase.getInstance(this)

        // Initialize SSH client
        Log.d(TAG, "Initializing SSH client...")
        SshSessionManager.getInstance()

        val knownHosts = RoomKnownHostStore(AppDatabase.getInstance(this).knownHostDao())
        registry = SessionRegistry(
            createSession = { connection ->
                val db = AppDatabase.getInstance(this)
                TerminalSession(
                    connection, appScope, SshSessionManager.getInstance(), knownHosts, ::loadKey,
                    jumpLoader = { id -> db.connectionDao().getConnectionById(id) },
                    forwardLoader = { id -> db.portForwardDao().forConnection(id).map { it.toRule() } }
                )
            },
            onCountChanged = { count ->
                if (count > 0) SshSessionService.start(this) else SshSessionService.stop(this)
            }
        )

        // When connectivity returns, skip the reconnect backoff wait.
        runCatching {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        registry.retryAll()
                    }
                }
            )
        }

        Log.d(TAG, "Shellstead initialized")
    }

    override fun onTerminate() {
        super.onTerminate()
        // Clean up SSH connections
        SshSessionManager.getInstance().cleanup()
    }
}
