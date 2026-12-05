package com.shellstead.backup

import androidx.room.withTransaction
import com.shellstead.crypto.KeyCipher
import com.shellstead.data.AppDatabase
import com.shellstead.data.ConnectionEntity
import com.shellstead.data.KeyEntity
import com.shellstead.data.KnownHostEntity
import com.shellstead.data.PortForwardEntity
import com.shellstead.data.SnippetEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reads and writes backups against the real database. The logic itself lives in the pure classes beside it. */
class BackupService(private val db: AppDatabase, private val cipher: KeyCipher) {

    /** Returns the encrypted backup file contents. */
    suspend fun export(passphrase: CharArray): ByteArray = withContext(Dispatchers.IO) {
        val data = BackupBuilder.build(
            connections = db.connectionDao().getAllOnce(),
            keys = db.keyDao().getAllOnce(),
            forwards = db.portForwardDao().getAll(),
            knownHosts = db.knownHostDao().getAll(),
            cipher = cipher,
            snippets = db.snippetDao().getAllOnce()
        )
        BackupCodec.encrypt(data, passphrase)
    }

    /** Decrypts, validates and merges [file] in one transaction: either everything is imported or nothing is. */
    suspend fun import(file: ByteArray, passphrase: CharArray): ImportSummary = withContext(Dispatchers.IO) {
        val data = BackupCodec.decrypt(file, passphrase)
        BackupValidator.problem(data)?.let { throw BackupException(BackupException.Kind.MALFORMED, it) }
        db.withTransaction {
            val existing = ExistingState(
                connections = db.connectionDao().getAllOnce(),
                keys = db.keyDao().getAllOnce(),
                knownHosts = db.knownHostDao().getAll(),
                snippets = db.snippetDao().getAllOnce()
            )
            BackupRestore.apply(BackupMerge.plan(existing, data), RoomRestoreStore(db), cipher)
        }
    }
}

private class RoomRestoreStore(private val db: AppDatabase) : RestoreStore {
    override suspend fun insertKey(key: KeyEntity) = db.keyDao().insert(key)
    override suspend fun insertConnection(connection: ConnectionEntity) = db.connectionDao().insert(connection)
    override suspend fun insertForwards(forwards: List<PortForwardEntity>) = db.portForwardDao().insertAll(forwards)
    override suspend fun insertKnownHost(host: KnownHostEntity) = db.knownHostDao().upsert(host)
    override suspend fun insertSnippet(snippet: SnippetEntity) { db.snippetDao().insert(snippet) }
}
