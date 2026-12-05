package com.shellstead.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room entity representing a stored SSH key pair.
 * Private keys are encrypted at rest.
 */
@Entity(tableName = "ssh_keys")
data class KeyEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,                          // Display name (e.g., "My GitHub Key")
    val keyType: KeyType = KeyType.ED25519,    // Key type
    val encryptedPrivateKey: String,           // AES-256-GCM (Android Keystore) envelope, see KeyCipher
    val publicKey: String,                     // Public key (stored in plaintext for display)
    val comment: String = "",                  // Optional comment/email
    val fingerprint: String = "",              // Key fingerprint (SHA256:...)
    val createdAt: Long = System.currentTimeMillis(),
    val passphraseProtected: Boolean = false
)

enum class KeyType {
    ED25519,
    RSA_2048,
    RSA_4096,
    ECDSA_256,
    ECDSA_384,
    ECDSA_521
}
