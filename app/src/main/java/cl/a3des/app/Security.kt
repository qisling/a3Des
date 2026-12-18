package cl.a3des.app

import android.app.Activity
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import android.view.WindowManager
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

const val APP_VERSION = "0.9"

/**
 * Preferencias de seguridad (no son secretas: solo dicen qué protecciones están activas).
 */
object Sec {
    private const val P = "a3des_sec"
    private fun sp(c: Context) = c.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun lock(c: Context) = sp(c).getBoolean("lock", false)
    fun secure(c: Context) = sp(c).getBoolean("secure", false)
    fun timeoutS(c: Context) = sp(c).getInt("timeout", 60)
    fun debug(c: Context) = sp(c).getBoolean("debug", false)

    fun set(c: Context, lock: Boolean? = null, secure: Boolean? = null, timeoutS: Int? = null, debug: Boolean? = null) {
        val e = sp(c).edit()
        lock?.let { e.putBoolean("lock", it) }
        secure?.let { e.putBoolean("secure", it) }
        timeoutS?.let { e.putInt("timeout", it.coerceIn(0, 3600)) }
        debug?.let { e.putBoolean("debug", it) }
        e.apply()
    }

    /** FLAG_SECURE: impide capturas de pantalla, grabación y la miniatura en "Recientes". */
    fun applyWindow(a: Activity) {
        if (secure(a)) a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

/**
 * Cifrado en reposo de los metadatos (fichas .json de las capturas, casos y bitácoras) con
 * AES-256-GCM. La clave se genera dentro del Android Keystore y nunca sale del equipo.
 *
 * Los archivos de evidencia originales (JPG, MP4, ZIP) NO se cifran: su huella SHA-256 debe
 * poder verificarse byte a byte, también fuera de la app.
 *
 * Formatos:
 *  - archivo completo: "A3E1" + IV (12 bytes) + texto cifrado con etiqueta GCM
 *  - línea de bitácora: "A3E1:" + Base64(IV + texto cifrado)
 * Los archivos y líneas en texto plano (versiones ≤ 0.4.1) se siguen leyendo y se migran.
 */
object Vault {
    private const val ALIAS = "a3des_vault_v1"
    private val MAGIC = "A3E1".toByteArray()
    private const val LINE = "A3E1:"
    private const val TAG = "a3Des.Vault"

    @Volatile private var cached: SecretKey? = null
    @Volatile var error: String? = null; private set
    @Volatile var hardware: String = "desconocido"; private set

    private fun key(): SecretKey? {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            return try {
                val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                val k = (ks.getKey(ALIAS, null) as? SecretKey) ?: generate()
                hardware = describe(k)
                cached = k; error = null; k
            } catch (e: Exception) {
                Log.e(TAG, "Keystore no disponible", e); error = e.javaClass.simpleName + ": " + (e.message ?: ""); null
            }
        }
    }

    private fun generate(): SecretKey {
        fun spec(strongBox: Boolean) = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .apply { if (strongBox && Build.VERSION.SDK_INT >= 28) setIsStrongBoxBacked(true) }
            .build()
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        if (Build.VERSION.SDK_INT >= 28) {
            try { kg.init(spec(true)); return kg.generateKey() } catch (_: Exception) { /* sin StrongBox */ }
        }
        kg.init(spec(false)); return kg.generateKey()
    }

    private fun describe(k: SecretKey): String = try {
        val f = javax.crypto.SecretKeyFactory.getInstance(k.algorithm, "AndroidKeyStore")
        val info = f.getKeySpec(k, android.security.keystore.KeyInfo::class.java) as android.security.keystore.KeyInfo
        @Suppress("DEPRECATION") val inside = info.isInsideSecureHardware
        when {
            Build.VERSION.SDK_INT >= 31 && info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox"
            Build.VERSION.SDK_INT >= 31 && info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE (hardware)"
            inside -> "hardware seguro"
            else -> "software"
        }
    } catch (_: Exception) { "desconocido" }

    val available: Boolean get() = key() != null

    fun encrypt(plain: ByteArray): ByteArray? {
        val k = key() ?: return null
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, k)
        return MAGIC + c.iv + c.doFinal(plain)
    }

    fun decrypt(blob: ByteArray): ByteArray {
        val k = key() ?: throw IllegalStateException("Clave del Keystore no disponible")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, blob, MAGIC.size, 12))
        return c.doFinal(blob, MAGIC.size + 12, blob.size - MAGIC.size - 12)
    }

    fun isEncrypted(b: ByteArray) = b.size > MAGIC.size + 12 && b.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    /** Lee un archivo cifrado o en texto plano (compatibilidad con versiones anteriores). */
    fun readText(f: File): String {
        val b = f.readBytes()
        return if (isEncrypted(b)) String(decrypt(b), Charsets.UTF_8) else String(b, Charsets.UTF_8)
    }

    /** Escribe de forma atómica; si el Keystore falla, guarda en texto plano antes que perder datos. */
    fun writeText(f: File, text: String) {
        val plain = text.toByteArray(Charsets.UTF_8)
        val data = try { encrypt(plain) } catch (e: Exception) { Log.e(TAG, "cifrado falló", e); null } ?: plain
        val tmp = File(f.parentFile, f.name + ".tmp")
        java.io.FileOutputStream(tmp).use { it.write(data); it.fd.sync() }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    fun encLine(line: String): String = try {
        encrypt(line.toByteArray(Charsets.UTF_8))?.let { LINE + Base64.encodeToString(it.copyOfRange(MAGIC.size, it.size), Base64.NO_WRAP) } ?: line
    } catch (e: Exception) { Log.e(TAG, "cifrado de línea falló", e); line }

    /** Devuelve la línea en claro; lanza excepción si está cifrada y no se puede descifrar. */
    fun decLine(line: String): String {
        if (!line.startsWith(LINE)) return line
        val raw = Base64.decode(line.substring(LINE.length), Base64.NO_WRAP)
        return String(decrypt(MAGIC + raw), Charsets.UTF_8)
    }

    /**
     * Migra a cifrado los metadatos en texto plano. Es idempotente: lo ya cifrado no se toca.
     * Si una línea o archivo no se puede leer, se deja exactamente como estaba.
     */
    fun migrate(capDir: File, dataDir: File): Int {
        if (!available) return 0
        var n = 0
        val jsons = (capDir.listFiles { f -> f.name.endsWith(".json") }?.toList() ?: emptyList()) +
            listOfNotNull(File(dataDir, "cases.json").takeIf { it.exists() })
        for (f in jsons) try {
            val b = f.readBytes()
            if (!isEncrypted(b)) { writeText(f, String(b, Charsets.UTF_8)); n++ }
        } catch (e: Exception) { Log.e(TAG, "migración ${f.name}", e) }
        dataDir.listFiles { f -> f.name.startsWith("log_") && f.name.endsWith(".jsonl") }?.forEach { f ->
            try {
                val lines = f.readLines()
                if (lines.any { it.isNotBlank() && !it.startsWith(LINE) }) {
                    val out = lines.filter { it.isNotBlank() }.joinToString("") { (if (it.startsWith(LINE)) it else encLine(it)) + "\n" }
                    val tmp = File(dataDir, f.name + ".tmp")
                    java.io.FileOutputStream(tmp).use { it.write(out.toByteArray()); it.fd.sync() }
                    if (tmp.renameTo(f)) n++
                }
            } catch (e: Exception) { Log.e(TAG, "migración ${f.name}", e) }
        }
        return n
    }
}
