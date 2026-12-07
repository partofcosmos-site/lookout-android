package com.partofcosmos.lookout.recall

import android.media.MediaDataSource
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM cipher for local-first Recall vault segments.
 *
 * Wire format:
 *   [0..3]   4-byte ASCII magic header "RCL1"
 *   [4..15]  12-byte GCM initialization vector (hardware-generated on AndroidKeyStore)
 *   [16..N]  AES-256-GCM ciphertext || 16-byte authentication tag
 *
 * Every segment binds its UTF-8 [segmentId] as GCM Additional Authenticated Data (AAD)
 * so ciphertext cannot be transplanted across segment records.
 */
class RecallVaultCrypto(
    private val keyProvider: () -> SecretKey = { getOrCreateHardwareKey() },
    private val secureRandom: SecureRandom = SecureRandom()
) {

    /**
     * Encrypts [sourceFile] into [destFile] using AES-256-GCM with AAD = [segmentId],
     * flushes and fsyncs the encrypted output atomically, then securely shreds [sourceFile].
     *
     * @return The size in bytes of the encrypted [destFile].
     */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun encryptFileAndShredSource(
        sourceFile: File,
        destFile: File,
        segmentId: String
    ): Long {
        require(segmentId.isNotBlank()) { "segmentId must not be blank" }
        require(sourceFile.isFile) { "Source file does not exist or is not a regular file: ${sourceFile.path}" }

        destFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs()) {
                throw IOException("Failed to create vault directory: ${parent.path}")
            }
        }

        val tempFile = File(destFile.parentFile, "${destFile.name}.tmp")
        val secretKey = keyProvider()
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        // AndroidKeyStore with randomized encryption enabled generates its own 12-byte IV.
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        if (iv == null || iv.size != IV_LENGTH_BYTES) {
            throw GeneralSecurityException("Unexpected GCM IV length: ${iv?.size ?: 0}")
        }
        cipher.updateAAD(segmentId.toByteArray(StandardCharsets.UTF_8))

        val readBuffer = ByteArray(STREAM_BUFFER_BYTES)
        var committed = false
        try {
            FileOutputStream(tempFile).use { fos ->
                BufferedOutputStream(fos, STREAM_BUFFER_BYTES).use { out ->
                    out.write(WIRE_MAGIC_BYTES)
                    out.write(iv)

                    BufferedInputStream(FileInputStream(sourceFile), STREAM_BUFFER_BYTES).use { input ->
                        while (true) {
                            val read = input.read(readBuffer)
                            if (read <= 0) break
                            val encryptedChunk = cipher.update(readBuffer, 0, read)
                            if (encryptedChunk != null && encryptedChunk.isNotEmpty()) {
                                out.write(encryptedChunk)
                            }
                        }
                    }

                    val finalBlock = cipher.doFinal()
                    if (finalBlock != null && finalBlock.isNotEmpty()) {
                        out.write(finalBlock)
                    }
                    out.flush()
                    fos.fd.sync()
                }
            }

            if (destFile.exists() && !destFile.delete()) {
                throw IOException("Failed to replace existing vault file: ${destFile.path}")
            }
            if (!tempFile.renameTo(destFile)) {
                throw IOException("Failed to atomically move temp vault file into place: ${destFile.path}")
            }
            committed = true
        } finally {
            readBuffer.fill(0)
            if (!committed && tempFile.exists()) {
                tempFile.delete()
            }
        }

        shredFile(sourceFile)
        return destFile.length()
    }

    /**
     * Decrypts an encrypted `"RCL1"` vault segment directly into a RAM [ByteArray],
     * verifying both the magic header and GCM authentication tag bound to [segmentId].
     *
     * Callers are responsible for zeroing the returned [ByteArray] when done (or wrapping it
     * in [RamMediaDataSource], which zeroes the buffer on [RamMediaDataSource.close]).
     */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun decryptToRam(encryptedFile: File, segmentId: String): ByteArray {
        require(segmentId.isNotBlank()) { "segmentId must not be blank" }
        require(encryptedFile.isFile) { "Encrypted segment does not exist: ${encryptedFile.path}" }

        val wireBytes = encryptedFile.readBytes()
        return decryptBytes(wireBytes, segmentId)
    }

    /**
     * Decrypts an encrypted `"RCL1"` vault segment into an off-heap [ByteBuffer.allocateDirect]
     * buffer so plaintext frames do not reside on the managed JVM heap during GC compaction,
     * and zeroes the transient heap array immediately.
     */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun decryptToDirectBuffer(encryptedFile: File, segmentId: String): ByteBuffer {
        val heapBytes = decryptToRam(encryptedFile, segmentId)
        try {
            val direct = ByteBuffer.allocateDirect(heapBytes.size)
            direct.put(heapBytes)
            direct.flip()
            return direct
        } finally {
            heapBytes.fill(0)
        }
    }

    /**
     * Encrypts an in-memory [plaintext] array into the `"RCL1"` wire format bound to [segmentId].
     */
    @Throws(GeneralSecurityException::class)
    fun encryptBytes(plaintext: ByteArray, segmentId: String): ByteArray {
        require(segmentId.isNotBlank()) { "segmentId must not be blank" }
        val secretKey = keyProvider()
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        if (iv == null || iv.size != IV_LENGTH_BYTES) {
            throw GeneralSecurityException("Unexpected GCM IV length: ${iv?.size ?: 0}")
        }
        cipher.updateAAD(segmentId.toByteArray(StandardCharsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext)

        val wire = ByteArray(HEADER_LENGTH_BYTES + ciphertext.size)
        System.arraycopy(WIRE_MAGIC_BYTES, 0, wire, 0, WIRE_MAGIC_BYTES.size)
        System.arraycopy(iv, 0, wire, WIRE_MAGIC_BYTES.size, IV_LENGTH_BYTES)
        System.arraycopy(ciphertext, 0, wire, HEADER_LENGTH_BYTES, ciphertext.size)
        return wire
    }

    /**
     * Decrypts an `"RCL1"` wire-format byte array into RAM, verifying magic header and AAD = [segmentId].
     */
    @Throws(GeneralSecurityException::class)
    fun decryptBytes(wireBytes: ByteArray, segmentId: String): ByteArray {
        require(segmentId.isNotBlank()) { "segmentId must not be blank" }
        val minLength = HEADER_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES
        if (wireBytes.size < minLength) {
            throw SecurityException("Encrypted segment is truncated (${wireBytes.size} bytes < $minLength)")
        }
        for (i in WIRE_MAGIC_BYTES.indices) {
            if (wireBytes[i] != WIRE_MAGIC_BYTES[i]) {
                throw SecurityException("Invalid Recall vault wire header (expected $WIRE_MAGIC)")
            }
        }

        val iv = wireBytes.copyOfRange(WIRE_MAGIC_BYTES.size, HEADER_LENGTH_BYTES)
        val secretKey = keyProvider()
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        cipher.updateAAD(segmentId.toByteArray(StandardCharsets.UTF_8))

        val ciphertextLength = wireBytes.size - HEADER_LENGTH_BYTES
        return cipher.doFinal(wireBytes, HEADER_LENGTH_BYTES, ciphertextLength)
    }

    /**
     * Overwrites [file] synchronously with random bytes, truncates to zero length, and unlinks it.
     */
    fun shredFile(file: File): Boolean {
        if (!file.exists()) return true
        val length = file.length()
        if (length > 0L) {
            val wipeBuffer = ByteArray(STREAM_BUFFER_BYTES)
            try {
                RandomAccessFile(file, "rws").use { raf ->
                    var remaining = length
                    raf.seek(0L)
                    while (remaining > 0L) {
                        val toWrite = minOf(remaining, wipeBuffer.size.toLong()).toInt()
                        secureRandom.nextBytes(wipeBuffer)
                        raf.write(wipeBuffer, 0, toWrite)
                        remaining -= toWrite
                    }
                    raf.setLength(0L)
                }
            } catch (_: IOException) {
                // Best-effort overwrite before unlink even on constrained flash storage.
            } finally {
                wipeBuffer.fill(0)
            }
        }
        return file.delete()
    }

    companion object {
        const val KEY_ALIAS: String = "lookout_v31_recall_aes_gcm_key"
        const val WIRE_MAGIC: String = "RCL1"
        const val IV_LENGTH_BYTES: Int = 12
        const val GCM_TAG_LENGTH_BITS: Int = 128
        const val GCM_TAG_LENGTH_BYTES: Int = GCM_TAG_LENGTH_BITS / 8
        const val HEADER_LENGTH_BYTES: Int = 4 + IV_LENGTH_BYTES

        private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES_KEY_SIZE_BITS = 256
        private const val STREAM_BUFFER_BYTES = 64 * 1024

        private val WIRE_MAGIC_BYTES: ByteArray = WIRE_MAGIC.toByteArray(StandardCharsets.US_ASCII)

        private val keyLock = Any()

        /**
         * Retrieves or creates the hardware-backed AES-256-GCM key in Android Keystore.
         * Prefers StrongBox on API 28+ and falls back transparently to TEE when StrongBox
         * is unavailable on the device.
         */
        @Throws(GeneralSecurityException::class)
        fun getOrCreateHardwareKey(alias: String = KEY_ALIAS): SecretKey = synchronized(keyLock) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(alias, null) as? SecretKey
            if (existing != null) return existing

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    return generateKeystoreKey(alias, requireStrongBox = true)
                } catch (_: StrongBoxUnavailableException) {
                    // Fall through to TEE-backed Keystore generation.
                } catch (_: ProviderException) {
                    // Some OEM HALs wrap StrongBox failures in ProviderException.
                }
            }
            return generateKeystoreKey(alias, requireStrongBox = false)
        }

        @Throws(GeneralSecurityException::class)
        private fun generateKeystoreKey(alias: String, requireStrongBox: Boolean): SecretKey {
            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE_PROVIDER
            )
            val builder = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(AES_KEY_SIZE_BITS)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)

            if (requireStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                builder.setIsStrongBoxBacked(true)
            }

            keyGenerator.init(builder.build())
            return keyGenerator.generateKey()
        }
    }
}

/**
 * In-memory [MediaDataSource] for zero-disk playback of decrypted Recall vault segments.
 * Overwrites the backing [ByteArray] with zeroes immediately when [close] is invoked.
 */
class RamMediaDataSource(
    private val decryptedBytes: ByteArray
) : MediaDataSource() {

    private val lock = Any()

    @Volatile
    private var closed: Boolean = false

    fun isClosed(): Boolean = closed

    override fun getSize(): Long = synchronized(lock) {
        if (closed) -1L else decryptedBytes.size.toLong()
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int = synchronized(lock) {
        if (closed) return -1
        if (position < 0L || position >= decryptedBytes.size) return -1
        if (size <= 0) return 0

        val available = decryptedBytes.size.toLong() - position
        val toRead = minOf(size.toLong(), available).toInt()
        System.arraycopy(decryptedBytes, position.toInt(), buffer, offset, toRead)
        return toRead
    }

    override fun close() {
        synchronized(lock) {
            if (!closed) {
                closed = true
                decryptedBytes.fill(0)
            }
        }
    }
}

/**
 * Off-heap [MediaDataSource] backed by a direct [ByteBuffer] (`ByteBuffer.allocateDirect`)
 * so decrypted Recall segment bytes are not copied by Android GC heap compaction.
 * Overwrites the entire direct buffer with zeroes when [close] is invoked.
 */
class DirectBufferMediaDataSource(
    private val directBuffer: ByteBuffer
) : MediaDataSource() {

    private val lock = Any()

    @Volatile
    private var closed: Boolean = false

    fun isClosed(): Boolean = closed

    override fun getSize(): Long = synchronized(lock) {
        if (closed) -1L else directBuffer.limit().toLong()
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int = synchronized(lock) {
        if (closed) return -1
        val cap = directBuffer.limit()
        if (position < 0L || position >= cap) return -1
        if (size <= 0) return 0

        val available = cap.toLong() - position
        val toRead = minOf(size.toLong(), available).toInt()
        val slice = directBuffer.duplicate()
        slice.position(position.toInt())
        slice.limit(position.toInt() + toRead)
        slice.get(buffer, offset, toRead)
        return toRead
    }

    override fun close() {
        synchronized(lock) {
            if (!closed) {
                closed = true
                val wipe = directBuffer.duplicate()
                wipe.clear()
                val zeros = ByteArray(minOf(4096, wipe.remaining()))
                while (wipe.hasRemaining()) {
                    val chunk = minOf(zeros.size, wipe.remaining())
                    wipe.put(zeros, 0, chunk)
                }
            }
        }
    }
}
