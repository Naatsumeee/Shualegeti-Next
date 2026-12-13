package top.naatsumeee.shua.next.plugin

import android.util.Base64
import com.google.crypto.tink.subtle.Ed25519Verify

object Ed25519Verifier {
    const val OFFICIAL_PUBLIC_KEY_BASE64 = "I60YJqwaSo8B+mZEFNtioo1FovNdPJdE506sH3pU5yY="

    fun verify(publicKeyBase64: String, payload: ByteArray, signatureBase64: String): Boolean = runCatching {
        val pubBytes = Base64.decode(publicKeyBase64.trim(), Base64.DEFAULT)
        val sigBytes = Base64.decode(signatureBase64.trim(), Base64.DEFAULT)
        if (pubBytes.size != 32 || sigBytes.size != 64) return false
        Ed25519Verify(pubBytes).verify(sigBytes, payload)
        true
    }.getOrDefault(false)

    fun verifyOfficial(payload: ByteArray, signatureBase64: String): Boolean =
        verify(OFFICIAL_PUBLIC_KEY_BASE64, payload, signatureBase64)
}
