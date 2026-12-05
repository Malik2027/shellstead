package com.shellstead

import android.app.Application
import android.util.Log
import com.shellstead.data.AppDatabase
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

        Log.d(TAG, "Shellstead initialized")
    }

    override fun onTerminate() {
        super.onTerminate()
        // Clean up SSH connections
        SshSessionManager.getInstance().cleanup()
    }
}
