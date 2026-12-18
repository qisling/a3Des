package cl.a3des.app

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec

/**
 * Firma digital del equipo: ECDSA P-256 con SHA-256 (esquema "a3Des-firma-v1").
 *
 * La clave privada se genera dentro del Android Keystore (StrongBox si existe, si no el TEE)
 * y nunca sale del teléfono. No exige huella en cada uso (la app firma al capturar y al anotar
 * en la bitácora); el acceso a la app ya está protegido por el bloqueo con huella/PIN.
 *
 * Qué se firma (los bytes exactos, en UTF-8):
 *  - Captura: el texto JSON de la ficha tal como quedó al capturar, sin el campo "firma".
 *    Ese texto se guarda dentro de firma.msg, de modo que un tercero verifica la firma sobre
 *    msg y luego comprueba que el "sha256" de msg es la huella del archivo original.
 *  - Bitácora: "a3Des-bitacora-v1\n" + caseId + "\n" + i + "\n" + hash, donde hash es la
 *    huella encadenada del registro (cubre el contenido del registro y todos los anteriores).
 *
 * La firma se guarda en formato DER (ASN.1) codificada en Base64. El identificador de la clave
 * es el SHA-256 de la clave pública en formato SubjectPublicKeyInfo (DER), en hexadecimal.
 */
object Signer {
    private const val ALIAS = "a3des_sign_v1"
    private const val TAG = "a3Des.Signer"
    const val ALG = "ECDSA-P256-SHA256"
    const val SCHEME = "a3Des-firma-v1"

    @Volatile private var priv: PrivateKey? = null
    @Volatile private var pubKey: PublicKey? = null
    @Volatile var keyId: String = ""; private set
    @Volatile var hardware: String = "desconocido"; private set
    @Volatile var attested: Boolean = false; private set
    @Volatile var error: String? = null; private set

    private fun load(): Boolean {
        if (priv != null) return true
        synchronized(this) {
            if (priv != null) return true
            return try {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                if (!ks.containsAlias(ALIAS)) generate()
                val p = ks.getKey(ALIAS, null) as PrivateKey
                val cert = ks.getCertificate(ALIAS)
                pubKey = cert.publicKey
                keyId = hex(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded))
                attested = (ks.getCertificateChain(ALIAS)?.size ?: 0) > 1
                hardware = describe(p)
                priv = p; error = null; true
            } catch (e: Exception) {
                Log.e(TAG, "clave de firma no disponible", e)
                error = e.javaClass.simpleName + ": " + (e.message ?: ""); false
            }
        }
    }

    private fun generate() {
        // Se intenta, en orden: StrongBox + atestación, TEE + atestación, TEE sin atestación.
        fun spec(strongBox: Boolean, attest: Boolean) =
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .apply {
                    if (attest) setAttestationChallenge(("a3Des:" + System.currentTimeMillis()).toByteArray())
                    if (strongBox && Build.VERSION.SDK_INT >= 28) setIsStrongBoxBacked(true)
                }
                .build()
        val tries = buildList {
            if (Build.VERSION.SDK_INT >= 28) add(true to true)
            add(false to true); add(false to false)
        }
        var last: Exception? = null
        for ((sb, at) in tries) {
            try {
                val g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
                g.initialize(spec(sb, at)); g.generateKeyPair(); return
            } catch (e: Exception) { last = e; Log.w(TAG, "generación sb=$sb at=$at falló: ${e.message}") }
        }
        throw last ?: IllegalStateException("No se pudo generar la clave")
    }

    private fun describe(k: PrivateKey): String = try {
        val info = KeyFactory.getInstance(k.algorithm, "AndroidKeyStore").getKeySpec(k, KeyInfo::class.java)
        @Suppress("DEPRECATION") val inside = info.isInsideSecureHardware
        when {
            Build.VERSION.SDK_INT >= 31 && info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox"
            Build.VERSION.SDK_INT >= 31 && info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE (hardware)"
            inside -> "hardware seguro"
            else -> "software"
        }
    } catch (_: Exception) { "desconocido" }

    val available: Boolean get() = load()

    /** Firma los bytes UTF-8 de msg; devuelve la firma DER en Base64 o null si no hay clave. */
    fun sign(msg: String): String? {
        if (!load()) return null
        return try {
            val s = Signature.getInstance("SHA256withECDSA")
            s.initSign(priv); s.update(msg.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(s.sign(), Base64.NO_WRAP)
        } catch (e: Exception) { Log.e(TAG, "firma falló", e); error = e.message; null }
    }

    /** Verifica con la clave pública indicada (PEM o Base64 DER) o, si es null, con la del equipo. */
    fun verify(msg: String, sigB64: String, pub: PublicKey? = null): Boolean {
        val k = pub ?: (if (load()) pubKey else null) ?: return false
        return try {
            val s = Signature.getInstance("SHA256withECDSA")
            s.initVerify(k); s.update(msg.toByteArray(Charsets.UTF_8))
            s.verify(Base64.decode(sigB64, Base64.NO_WRAP))
        } catch (_: Exception) { false }
    }

    fun parsePub(b64: String): PublicKey? = try {
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(b64, Base64.DEFAULT)))
    } catch (_: Exception) { null }

    fun pubB64(): String = if (load()) Base64.encodeToString(pubKey!!.encoded, Base64.NO_WRAP) else ""

    fun pubPem(): String = pem("PUBLIC KEY", pubKey?.encoded ?: ByteArray(0))

    private fun pem(type: String, der: ByteArray) =
        "-----BEGIN $type-----\n" + Base64.encodeToString(der, Base64.NO_WRAP).chunked(64).joinToString("\n") + "\n-----END $type-----\n"

    /** Objeto "firma" que se agrega a la ficha de una captura. */
    fun signCapture(sidecarText: String, at: String): JSONObject? {
        val sig = sign(sidecarText) ?: return null
        return JSONObject().put("esquema", SCHEME).put("alg", ALG).put("clave", keyId)
            .put("pub", pubB64()).put("firmadoEn", at).put("msg", sidecarText).put("sig", sig)
    }

    fun logMsg(caseId: String, i: Int, hash: String) = "a3Des-bitacora-v1\n$caseId\n$i\n$hash"

    /** Estado de la firma de una ficha (ya descifrada). */
    fun checkCapture(side: JSONObject, fileHash: String?): JSONObject {
        val r = JSONObject()
        val f = side.optJSONObject("firma") ?: return r.put("estado", "sin_firma")
            .put("texto", "Sin firma digital (capturada con una versión anterior a la 0.6 o sin clave disponible).")
        val msg = f.optString("msg"); val sig = f.optString("sig")
        val own = f.optString("clave") == keyId && available
        val pub = if (own) null else parsePub(f.optString("pub"))
        val okSig = verify(msg, sig, pub)
        val signedHash = try { JSONObject(msg).optString("sha256") } catch (_: Exception) { "" }
        val okHash = signedHash.isNotEmpty() && signedHash == side.optString("sha256") && (fileHash == null || fileHash == signedHash)
        r.put("clave", f.optString("clave")).put("propia", own).put("firmadoEn", f.optString("firmadoEn"))
        return when {
            !okSig -> r.put("estado", "invalida").put("texto", "FIRMA NO VÁLIDA: los datos firmados fueron alterados o la firma no corresponde a la clave.")
            !okHash -> r.put("estado", "no_coincide").put("texto", "La firma es válida, pero la huella firmada no coincide con el archivo actual.")
            own -> r.put("estado", "valida").put("texto", "Firma válida de este equipo (clave ${keyId.take(16)}…).")
            else -> r.put("estado", "valida_otra").put("texto", "Firma válida de OTRO equipo (clave ${f.optString("clave").take(16)}…); confirma esa clave pública por separado.")
        }
    }

    /** Ficha pública de la clave: PEM, identificador, nivel de hardware y cadena de atestación. */
    fun publicInfo(device: String): JSONObject {
        val o = JSONObject().put("esquema", SCHEME).put("alg", ALG).put("equipo", device).put("app", "a3Des $APP_VERSION")
        if (!load()) return o.put("error", error ?: "sin clave")
        o.put("clave", keyId).put("hardware", hardware).put("pem", pubPem())
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val chain = ks.getCertificateChain(ALIAS)
            if (chain != null && chain.size > 1) o.put("atestacion", JSONArray().apply { chain.forEach { put(pem("CERTIFICATE", it.encoded)) } })
        } catch (_: Exception) { }
        return o
    }

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
