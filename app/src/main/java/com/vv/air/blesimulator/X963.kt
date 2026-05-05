package com.vv.air.blesimulator

import java.util.Arrays

/**
 * Utilities to convert between:
 * - CryptoKit P-256 x9.63 uncompressed public key (65 bytes: 0x04 || X(32) || Y(32))
 * - Java EC PublicKey in X.509 SubjectPublicKeyInfo (SPKI)
 *
 * This keeps interoperability with the iOS simulator's `x963Representation`.
 */
object X963 {
  private val P256_SPKI_PREFIX: ByteArray = byteArrayOf(
    0x30, 0x59, // SEQUENCE (len 0x59)
    0x30, 0x13, // SEQUENCE (len 0x13)
    0x06, 0x07, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01, // OID 1.2.840.10045.2.1 (ecPublicKey)
    0x06, 0x08, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07, // OID 1.2.840.10045.3.1.7 (prime256v1)
    0x03, 0x42, 0x00, // BIT STRING (len 0x42) with 0 unused bits
    0x04, // uncompressed point marker
  )

  fun wrapUncompressedSecp256r1ToSpki(x963: ByteArray): ByteArray {
    require(x963.size == 65) { "Expected 65 bytes x9.63 key, got ${x963.size}" }
    require(x963[0] == 0x04.toByte()) { "Expected uncompressed point (0x04)" }
    val out = ByteArray(P256_SPKI_PREFIX.size - 1 + x963.size)
    // Prefix already contains one 0x04; drop it and use actual point from x963
    System.arraycopy(P256_SPKI_PREFIX, 0, out, 0, P256_SPKI_PREFIX.size - 1)
    System.arraycopy(x963, 0, out, P256_SPKI_PREFIX.size - 1, x963.size)
    return out
  }

  fun extractUncompressedPointFromSpki(spki: ByteArray): ByteArray {
    // Find last 65 bytes; SPKI format here is fixed-length for P-256, but we avoid hardcoding offsets.
    if (spki.size < 65) throw IllegalArgumentException("SPKI too short")
    val tail = Arrays.copyOfRange(spki, spki.size - 65, spki.size)
    require(tail[0] == 0x04.toByte()) { "SPKI does not end with an uncompressed point" }
    return tail
  }
}

