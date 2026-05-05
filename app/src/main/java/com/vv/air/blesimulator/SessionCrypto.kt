package com.vv.air.blesimulator

import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object SessionCrypto {
  class CryptoException(message: String, cause: Throwable? = null) : Exception(message, cause)

  fun generateEphemeralKeyPair(): KeyPair {
    val kpg = KeyPairGenerator.getInstance("EC")
    kpg.initialize(ECGenParameterSpec("secp256r1"))
    return kpg.generateKeyPair()
  }

  /**
   * iOS uses CryptoKit P-256 `x963Representation` (uncompressed point).
   * This parses that format into a Java PublicKey by wrapping into an X.509 SubjectPublicKeyInfo.
   */
  fun decodePeerPublicKeyX963Base64(b64: String): PublicKey {
    val x963 = try {
      Base64.decode(b64, Base64.DEFAULT)
    } catch (e: IllegalArgumentException) {
      throw CryptoException("Bad Base64 public key", e)
    }
    val spki = X963.wrapUncompressedSecp256r1ToSpki(x963)
    return try {
      val kf = KeyFactory.getInstance("EC")
      kf.generatePublic(X509EncodedKeySpec(spki))
    } catch (e: Exception) {
      throw CryptoException("Bad public key encoding", e)
    }
  }

  fun encodePublicKeyX963Base64(keyPair: KeyPair): String {
    val x963 = X963.extractUncompressedPointFromSpki(keyPair.public.encoded)
    return Base64.encodeToString(x963, Base64.NO_WRAP)
  }

  fun deriveSessionKey(nonceDevice: String, nonceApp: String, sharedSecretBytes: ByteArray): ByteArray {
    val prefix = nonceDevice.toByteArray(StandardCharsets.UTF_8) + nonceApp.toByteArray(StandardCharsets.UTF_8)
    val material = prefix + sharedSecretBytes
    return MessageDigest.getInstance("SHA-256").digest(material)
  }

  fun ecdhSharedSecret(privateKey: java.security.PrivateKey, peerPublicKey: PublicKey): ByteArray {
    return try {
      val ka = KeyAgreement.getInstance("ECDH")
      ka.init(privateKey)
      ka.doPhase(peerPublicKey, true)
      ka.generateSecret()
    } catch (e: Exception) {
      throw CryptoException("ECDH failed", e)
    }
  }

  fun aesCtrDecrypt(key32: ByteArray, iv16: ByteArray, ciphertext: ByteArray): ByteArray {
    return aesCtr(key32, iv16, ciphertext, Cipher.DECRYPT_MODE)
  }

  fun aesCtrEncrypt(key32: ByteArray, iv16: ByteArray, plaintext: ByteArray): ByteArray {
    return aesCtr(key32, iv16, plaintext, Cipher.ENCRYPT_MODE)
  }

  private fun aesCtr(key32: ByteArray, iv16: ByteArray, input: ByteArray, mode: Int): ByteArray {
    if (key32.size != 32) throw CryptoException("Bad key length: ${key32.size}")
    if (iv16.size != 16) throw CryptoException("Bad IV length: ${iv16.size}")
    return try {
      val cipher = Cipher.getInstance("AES/CTR/NoPadding")
      cipher.init(mode, SecretKeySpec(key32, "AES"), IvParameterSpec(iv16))
      cipher.doFinal(input)
    } catch (e: Exception) {
      throw CryptoException("AES-CTR failed", e)
    }
  }
}

