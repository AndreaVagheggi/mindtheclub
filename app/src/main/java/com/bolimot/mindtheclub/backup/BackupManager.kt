package com.bolimot.mindtheclub.backup

import android.content.Context
import android.net.Uri
import com.bolimot.mindtheclub.billing.LicenseManager
import com.bolimot.mindtheclub.billing.TrialManager
import com.bolimot.mindtheclub.crypto.KeyManager
import com.bolimot.mindtheclub.database.database.DatabaseProvider
import com.bolimot.mindtheclub.functions.InstallationIdentity
import com.bolimot.mindtheclub.functions.CallPermission
import com.bolimot.mindtheclub.functions.DisappearingTimer
import com.bolimot.mindtheclub.functions.debugLine
import com.bolimot.mindtheclub.functions.displayNameOfMediaUri
import com.bolimot.mindtheclub.functions.findPublicMediaByName
import com.bolimot.mindtheclub.functions.getPreference
import com.bolimot.mindtheclub.functions.setPreference
import com.bolimot.mindtheclub.functions.splitToList
import com.bolimot.mindtheclub.tools.MySelf
import com.bolimot.mindtheclub.tools.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import androidx.core.net.toUri

object BackupManager {

    private const val TAG = "BackupManager"

    /**
     * Returned by [restoreBackup] when the backup carries a DIFFERENT identity from the one
     * this installation already holds. Not a message, a marker the calling activity turns
     * into its own explanation.
     */
    const val RESTORE_IDENTITY_CONFLICT = "mtc_restore_identity_conflict"

    private const val SALT_LENGTH = 16
    private const val IV_LENGTH = 12
    private const val GCM_TAG_LENGTH = 128
    private const val PBKDF2_ITERATIONS = 200_000
    private const val KEY_LENGTH = 256

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun createBackup(
        context: Context,
        destinationUri: Uri,
        password: String,
        includeMessages: Boolean
    ): Boolean {
        return try {
            val db = DatabaseProvider.provideDatabase(context)

            val peers = db.peerDao().getAllPeers()
            // Disappearing messages never go into a backup, nor their tombstones and reactions
            // (owner's decision, 20 Dec 2026). A message without a timer is kept exactly as before.
            val allMessages = if (includeMessages) db.messageDao().getAllMessages() else emptyList()
            val timedIds = allMessages.filter { DisappearingTimer.isTimed(it) }.map { it.messageId }.toHashSet()
            val messages = allMessages.filter { it.messageId !in timedIds }
            val reactions = if (includeMessages) {
                db.reactionDao().getAllReactions().filter { it.messageId !in timedIds }
            } else emptyList()
            // The chats' timer settings travel with the backup, messages included or not.
            val chatTimers = db.chatTimerDao().getAll()
            val blockedUsers = db.blockedUserDao().getAll()
            val clubs = db.clubDao().getAllClubs()

            val selfPicBase64 = readUriToBase64(context, MySelf.pictureUri())
            val selfPicMiniBase64 = readUriToBase64(context, getPreference(MySelf.PICTURE_KEY_MINI, context))

            val peerPics = mutableMapOf<String, String>()
            for (peer in peers) {
                val b64 = readUriToBase64(context, peer.picture)
                if (b64 != null) {
                    peerPics[peer.userId] = b64
                }
            }

            // Names only, never bytes: see BackupData.mediaFileNames.
            val mediaNames = mutableMapOf<String, String>()
            for (message in messages) {
                val uriValue = message.uri
                if (uriValue.isEmpty()) continue
                val names = if (message.type == Type.MULTIPLE_IMAGES) {
                    splitToList(uriValue).map { displayNameOfMediaUri(context, it) ?: "" }
                } else {
                    listOf(displayNameOfMediaUri(context, uriValue) ?: "")
                }
                if (names.any { it.isNotEmpty() }) {
                    mediaNames[message.messageId] = names.joinToString(",")
                }
            }

            val backupData = BackupData(
                userId = MySelf.userId() ?: "",
                privateId = MySelf.privateId(),
                name = MySelf.name(),
                bio = MySelf.bio(),
                pictureUri = MySelf.pictureUri(),
                pictureMiniUri = getPreference(MySelf.PICTURE_KEY_MINI, context),
                fcmToken = MySelf.fcmTokenGet(),
                peers = peers,
                messages = messages,
                reactions = reactions,
                blockedUsers = blockedUsers,
                clubs = clubs,
                selfPictureBase64 = selfPicBase64,
                selfPictureMiniBase64 = selfPicMiniBase64,
                peerPictures = peerPics,
                identityKeyset = KeyManager.exportIdentityKeyset(),
                mediaFileNames = mediaNames,
                trialStartedAt = TrialManager.startedAt(context),
                licenseCode = LicenseManager.code(context),
                callsOffMine = CallPermission.exportMineOff(),
                callsOffRemote = CallPermission.exportRemoteOff(),
                chatTimers = chatTimers,
            )

            val jsonBytes = json.encodeToString(BackupData.serializer(), backupData)
                .toByteArray(Charsets.UTF_8)

            val encrypted = encrypt(jsonBytes, password)

            context.contentResolver.openOutputStream(destinationUri)?.use { output ->
                output.write(encrypted)
            } ?: throw IllegalStateException("Cannot open output stream")

            val hasIdentity = backupData.identityKeyset != null
            debugLine(TAG, "Backup created: ${peers.size} peers, ${messages.size} messages, ${reactions.size} reactions, ${blockedUsers.size} blocked, identity=${if (hasIdentity) "YES (${KeyManager.getMyPublicKeyFingerprint()})" else "NO"}")
            true
        } catch (e: Exception) {
            debugLine(TAG, "Backup failed: ${e.message}")
            false
        }
    }

    suspend fun restoreBackup(
        context: Context,
        sourceUri: Uri,
        password: String
    ): String? {
        return try {
            val encryptedBytes = context.contentResolver.openInputStream(sourceUri)?.use { input ->
                val buffer = ByteArrayOutputStream()
                input.copyTo(buffer)
                buffer.toByteArray()
            } ?: throw IllegalStateException("Cannot open input stream")

            val decryptedBytes = decrypt(encryptedBytes, password)
                ?: throw SecurityException("Decryption failed — wrong password?")

            val jsonString = decryptedBytes.toString(Charsets.UTF_8)
            val backupData = json.decodeFromString(BackupData.serializer(), jsonString)

            // Captured before anything is written: it decides below whether this restore
            // CHANGES the phone's identity, so it must say who the phone WAS.
            val previousUserId = MySelf.userId()

            // Taking over ANOTHER identity on a phone that already has one is refused, and
            // the user is told to uninstall first. The FCM token belongs to the
            // installation, not to the identity, so a restore in place leaves the abandoned
            // identity's Firestore document holding a token that is still alive. Peers keep
            // waking a user that no longer exists, and the only signal they can read (the
            // callable answering not-found on a dead token) never fires. Uninstalling kills
            // the token, quindi that IS the signal, and the supported path gives a clean
            // handover with no server side bookkeeping.
            //
            // Decided on local state alone, nessuna lettura Firestore: a restore often runs
            // on a phone just set up and quite possibly offline, and a check that needs the
            // network would fail open precisely when it matters. Same identity over itself
            // and a fresh install with no identity yet are NOT affected.
            if (!previousUserId.isNullOrEmpty() &&
                backupData.userId.isNotEmpty() &&
                previousUserId != backupData.userId
            ) {
                debugLine(
                    TAG,
                    "Restore refused: this install holds $previousUserId, backup carries ${backupData.userId}"
                )
                return RESTORE_IDENTITY_CONFLICT
            }

            // Keyset FIRST, identity preferences second. The old order overwrote the
            // preferences before knowing whether the keyset import would succeed: a failed
            // import left a hybrid (the backup's userId over this phone's own keys) that no
            // contact could talk to. Now a failed import leaves the phone as it was.
            //
            // Restoring the keyset makes this phone BE the old one. The Firestore side
            // (publicKey, FCM token, installationId ownership marker) is claimed right after
            // by forceTokenSyncAfterRestore in the calling activity, which reads the CURRENT
            // Firestore token as ownership proof; publishing from here with this install's
            // own token would be rejected by the cloud function's oldToken check. Backups
            // from older app versions carry no keyset: data restores as before.
            var identityRestored = false
            backupData.identityKeyset?.let { keyset ->
                identityRestored = KeyManager.importIdentityKeyset(keyset, context)
                if (identityRestored) {
                    // This phone owns the identity now: lift any earlier pause.
                    InstallationIdentity.clearDeactivated(context)
                    debugLine(TAG, "Identity keyset restored")
                } else {
                    debugLine(TAG, "Identity keyset restore FAILED, this install keeps its own identity")
                }
            }

            // Adopt the backup's identity preferences when the keyset came in, or when the
            // backup predates keysets entirely (legacy, unchanged for old backups).
            val adoptIdentity = identityRestored || backupData.identityKeyset == null
            if (adoptIdentity) {
                if (backupData.userId.isNotEmpty()) {
                    setPreference(MySelf.USER_ID_KEY, backupData.userId, context)
                }
                backupData.privateId?.let { setPreference(MySelf.PRIVATE_ID_KEY, it, context) }
                backupData.name?.let { setPreference(MySelf.NAME_KEY, it, context) }
                backupData.bio?.let { setPreference("myBio", it, context) }

                // The trial clock belongs to the identity, not to the handset: a restore
                // carries it over, or changing phone (or just uninstall and restore) would
                // grant a fresh 30 days per sempre.
                TrialManager.adoptStartedAt(context, backupData.trialStartedAt)

                // The licence belongs to the identity too. Queued, not written in: the code
                // is still bound to the phone the backup came from, and only redeem moves it.
                LicenseManager.adoptRestoredCode(context, backupData.licenseCode)

                val restoredPicUri = saveBase64ToFile(context, backupData.selfPictureBase64, "restored_pic.jpg")
                if (restoredPicUri != null) {
                    setPreference(MySelf.PICTURE_KEY, restoredPicUri, context)
                }
                val restoredPicMiniUri = saveBase64ToFile(context, backupData.selfPictureMiniBase64, "restored_mini_pic.jpg")
                if (restoredPicMiniUri != null) {
                    setPreference(MySelf.PICTURE_KEY_MINI, restoredPicMiniUri, context)
                }
            }

            val db = DatabaseProvider.provideDatabase(context)

            // Restoring ANOTHER identity's backup means becoming that phone: the previous
            // identity's contacts and chats are somebody else's data and must go first, or
            // its rubrica row for the restored identity survives as a contact of oneself
            // (16 Aug: Black restored over Dooge, "Black" appeared in Black's own contact
            // list, seen notifications to self included) and the old chats stay mixed in.
            // Wiped only when the identity really changed hands: same identity, fresh
            // install and legacy keyset-less backups merge exactly as before, and a failed
            // keyset import never gets here because identityRestored is false.
            val changingIdentity = identityRestored &&
                !previousUserId.isNullOrEmpty() &&
                backupData.userId.isNotEmpty() &&
                previousUserId != backupData.userId
            if (changingIdentity) {
                withContext(Dispatchers.IO) { db.clearAllTables() }
                debugLine(TAG, "Identity changed ($previousUserId -> ${backupData.userId}), previous local data wiped")
            }

            for (peer in backupData.peers) {
                try {
                    if (!db.peerDao().exist(peer.userId)) {
                        val peerPicB64 = backupData.peerPictures[peer.userId]
                        val restoredPeerPicUri = saveBase64ToFile(
                            context, peerPicB64, "peer_${peer.userId}.jpg"
                        )
                        val restoredPeer = if (restoredPeerPicUri != null) {
                            peer.copy(uid = 0, picture = restoredPeerPicUri)
                        } else {
                            peer.copy(uid = 0)
                        }
                        db.peerDao().insert(restoredPeer)
                    }
                } catch (e: Exception) {
                    debugLine(TAG, "Peer restore skip: ${e.message}")
                }
            }

            var mediaReattached = 0
            for (message in backupData.messages) {
                try {
                    if (!db.messageDao().messageExists(message.messageId)) {
                        // Re-attach the media before inserting: the uri from the old phone
                        // points at a MediaStore row that does not exist here, while the
                        // file itself sits in the public folders under the same name (see
                        // mediaFileNames).
                        val rebuilt = reattachMedia(context, message, backupData.mediaFileNames)
                        if (rebuilt != message.uri) mediaReattached++
                        db.messageDao().insert(message.copy(uid = 0, uri = rebuilt))
                    }
                } catch (e: Exception) {
                    debugLine(TAG, "Message restore skip: ${e.message}")
                }
            }
            if (backupData.mediaFileNames.isNotEmpty()) {
                debugLine(TAG, "Media re-attached for $mediaReattached of ${backupData.mediaFileNames.size} media message(s)")
            }

            for (reaction in backupData.reactions) {
                // Backups written before reactions became per member carry no reactor, so
                // the row cannot be attributed and would read as an anonymous member.
                if (reaction.reactorUserId.isEmpty()) continue
                try {
                    db.reactionDao().insert(reaction.copy(uid = 0))
                } catch (e: Exception) {
                    debugLine(TAG, "Reaction restore skip: ${e.message}")
                }
            }

            // Disappearing messages: the chats' timer settings. Applied with the same rule as a
            // change received from a peer, so a newer setting already on this phone wins.
            // Empty in backups made before this field existed.
            for (timer in backupData.chatTimers) {
                DisappearingTimer.applyRemote(context, timer.chatId, timer.seconds, timer.since, timer.changedBy)
            }

            for (blocked in backupData.blockedUsers) {
                try {
                    db.blockedUserDao().insert(blocked.copy(uid = 0))
                } catch (e: Exception) {
                    debugLine(TAG, "BlockedUser restore skip: ${e.message}")
                }
            }

            for (club in backupData.clubs) {
                try {
                    if (!db.clubDao().exist(club.clubId)) {
                        db.clubDao().insert(club.copy(uid = 0))
                    }
                } catch (e: Exception) {
                    debugLine(TAG, "Club restore skip: ${e.message}")
                }
            }

            CallPermission.adoptRestored(backupData.callsOffMine, backupData.callsOffRemote)

            // The identity outcome is spelled out, not implied: a restore that silently
            // kept the phone's own identity is the failure that breaks every contact, and it
            // must be visible on screen without reading a log. Tre stati, mai ambigui.
            val identityNote = when {
                identityRestored -> "IDENTITY RESTORED (${KeyManager.getMyPublicKeyFingerprint()})"
                backupData.identityKeyset != null -> "IDENTITY RESTORE FAILED"
                else -> "NO IDENTITY IN BACKUP (made by an older version)"
            }
            val summary = "Restored: ${backupData.peers.size} contacts, " +
                    "${backupData.messages.size} messages\n$identityNote"

            debugLine(TAG, summary)
            summary
        } catch (e: SecurityException) {
            debugLine(TAG, "Restore failed: ${e.message}")
            null
        } catch (e: Exception) {
            debugLine(TAG, "Restore failed: ${e.message}")
            null
        }
    }

    /**
     * Returns the uri [message] should carry on THIS device, looking each of its media files
     * up by name in the public folders.
     *
     * Falls back to the original uri when the name is unknown or the file did not travel: a
     * bubble that still points at nothing is no worse than before, a wrong rewrite would be.
     * Same phone restores keep working because the lookup finds the very same file.
     */
    private fun reattachMedia(
        context: Context,
        message: com.bolimot.mindtheclub.database.message.Message,
        mediaFileNames: Map<String, String>
    ): String {
        val original = message.uri
        if (original.isEmpty()) return original
        val stored = mediaFileNames[message.messageId] ?: return original

        return if (message.type == Type.MULTIPLE_IMAGES) {
            val uris = splitToList(original)
            val names = splitToList(stored)
            if (names.size != uris.size) return original
            uris.mapIndexed { i, u ->
                names[i].takeIf { it.isNotEmpty() }
                    ?.let { findPublicMediaByName(context, it)?.toString() } ?: u
            }.joinToString(",")
        } else {
            stored.takeIf { it.isNotEmpty() }
                ?.let { findPublicMediaByName(context, it)?.toString() } ?: original
        }
    }

    private fun readUriToBase64(context: Context, uriString: String?): String? {
        if (uriString.isNullOrEmpty()) return null
        return try {
            val uri = uriString.toUri()
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null) Base64.encodeToString(bytes, Base64.NO_WRAP) else null
        } catch (e: Exception) {
            debugLine(TAG, "readUriToBase64 failed: ${e.message}")
            null
        }
    }

    private fun saveBase64ToFile(context: Context, base64: String?, filename: String): String? {
        if (base64.isNullOrEmpty()) return null
        return try {
            val bytes = Base64.decode(base64, Base64.NO_WRAP)
            val deviceContext = context.createDeviceProtectedStorageContext()
            val file = File(deviceContext.filesDir, filename)
            FileOutputStream(file).use { it.write(bytes) }
            Uri.fromFile(file).toString()
        } catch (e: Exception) {
            debugLine(TAG, "saveBase64ToFile failed: ${e.message}")
            null
        }
    }

    private fun encrypt(data: ByteArray, password: String): ByteArray {
        val salt = ByteArray(SALT_LENGTH).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LENGTH).also { SecureRandom().nextBytes(it) }

        val key = deriveKey(password, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH, iv))

        val ciphertext = cipher.doFinal(data)

        return salt + iv + ciphertext
    }

    private fun decrypt(data: ByteArray, password: String): ByteArray? {
        return try {
            if (data.size < SALT_LENGTH + IV_LENGTH + 1) return null

            val salt = data.copyOfRange(0, SALT_LENGTH)
            val iv = data.copyOfRange(SALT_LENGTH, SALT_LENGTH + IV_LENGTH)
            val ciphertext = data.copyOfRange(SALT_LENGTH + IV_LENGTH, data.size)

            val key = deriveKey(password, salt)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH, iv))

            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            debugLine(TAG, "Decryption error: ${e.message}")
            null
        }
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH)
        val secret = factory.generateSecret(spec)
        return SecretKeySpec(secret.encoded, "AES")
    }
}

