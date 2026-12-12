package com.pebbletvremote

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * The certificate this phone shows to TVs. TVs remember it when you pair, so it is made once and kept.
 */
object Identity {
    private const val ALIAS = "remote"
    private const val DAY = 24 * 60 * 60 * 1000L

    private var key: PrivateKey? = null
    private var cert: X509Certificate? = null
    private var sslContext: SSLContext? = null

    @Synchronized
    fun cert(context: Context): X509Certificate {
        load(context)
        return cert!!
    }

    @Synchronized
    fun sslContext(context: Context): SSLContext {
        sslContext?.let { return it }
        load(context)
        val keyManager = SingleKeyManager(key!!, cert!!)
        return SSLContext.getInstance("TLS").apply { init(arrayOf(keyManager), arrayOf(TrustAll), null) }
            .also { sslContext = it }
    }

    private fun load(context: Context) {
        if (key != null) return
        val prefs = context.getSharedPreferences("identity", Context.MODE_PRIVATE)
        val savedKey = prefs.getString("key", null)
        val savedCert = prefs.getString("cert", null)
        if (savedKey != null && savedCert != null) {
            key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(decode(savedKey)))
            cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(decode(savedCert).inputStream()) as X509Certificate
            return
        }

        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=Pebble Android TV remote")
        val now = System.currentTimeMillis()
        // Same extensions as the androidtvremote2 Python client, which is known to work with these TVs.
        val builder = JcaX509v3CertificateBuilder(
            name, BigInteger.valueOf(now), Date(now - DAY), Date(now + 20 * 365 * DAY), name, keys.public
        )
            .addExtension(Extension.basicConstraints, false, BasicConstraints(0))
            .addExtension(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.dNSName, "atvremote")))
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keys.private)
        key = keys.private
        cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        prefs.edit()
            .putString("key", encode(key!!.encoded))
            .putString("cert", encode(cert!!.encoded))
            .apply()
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(text: String) = Base64.decode(text, Base64.NO_WRAP)

    private class SingleKeyManager(val key: PrivateKey, val cert: X509Certificate) : X509ExtendedKeyManager() {
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun getCertificateChain(alias: String?) = arrayOf(cert)
        override fun getPrivateKey(alias: String?) = key
    }

    // TVs use self-signed certificates, so there is nothing to check them against.
    // Pairing is still safe: the code shown on the TV is tied to both certificates.
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private object TrustAll : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }
}
