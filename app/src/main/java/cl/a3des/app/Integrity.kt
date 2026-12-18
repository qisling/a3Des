package cl.a3des.app

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Funciones de integridad puras (sin dependencias de Android), compartidas por la app y
 * cubiertas por pruebas unitarias JVM (app/src/test). Cualquier cambio aquí que altere un
 * resultado rompe la verificación de evidencia ya guardada: las pruebas lo detectan.
 *
 *  - Huella SHA-256 de archivos originales (fotos, videos, paquetes de escaneo).
 *  - Huella encadenada de la bitácora, idéntica a la que calcula la interfaz web:
 *    SHA-256( JSON.stringify([i, ts, caseId, action, detail, prev]) ).
 *  - Mensaje firmado de cada registro de bitácora (ver docs/firma-digital.md).
 *  - Formato de cifrado en reposo "A3E1" + IV (12 bytes) + AES-GCM (ver docs/seguridad.md).
 */
object Integrity {
    val MAGIC: ByteArray = "A3E1".toByteArray(Charsets.US_ASCII)
    const val IV_LEN = 12
    const val TAG_BITS = 128
    const val ZERO_HASH = "0000000000000000000000000000000000000000000000000000000000000000"

    fun hex(b: ByteArray): String {
        val d = "0123456789abcdef"
        val sb = StringBuilder(b.size * 2)
        for (x in b) { val v = x.toInt() and 0xff; sb.append(d[v ushr 4]).append(d[v and 15]) }
        return sb.toString()
    }

    fun sha256(ins: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 16)
        while (true) { val n = ins.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
        return hex(md.digest())
    }

    fun sha256(f: File): String = f.inputStream().use { sha256(it) }

    fun sha256(b: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(b))

    fun sha256(s: String): String = sha256(s.toByteArray(Charsets.UTF_8))

    /** Cadena JSON tal como la produce JSON.stringify de JavaScript (ES2019). */
    fun jsString(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        var k = 0
        while (k < s.length) {
            val c = s[k]
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\b' -> sb.append("\\b")
                c == '\u000C' -> sb.append("\\f")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u").append(String.format("%04x", c.code))
                Character.isHighSurrogate(c) && k + 1 < s.length && Character.isLowSurrogate(s[k + 1]) -> { sb.append(c).append(s[k + 1]); k++ }
                Character.isSurrogate(c) -> sb.append("\\u").append(String.format("%04x", c.code))
                else -> sb.append(c)
            }
            k++
        }
        return sb.append('"').toString()
    }

    /** Texto canónico de un registro de bitácora (el que se resume con SHA-256). */
    fun logCanon(i: Int, ts: String, caseId: String, action: String, detail: String, prev: String): String =
        "[" + i + "," + jsString(ts) + "," + jsString(caseId) + "," + jsString(action) + "," + jsString(detail) + "," + jsString(prev) + "]"

    fun logHash(i: Int, ts: String, caseId: String, action: String, detail: String, prev: String): String =
        sha256(logCanon(i, ts, caseId, action, detail, prev))

    data class LogEntry(val i: Int, val ts: String, val caseId: String, val action: String, val detail: String, val prev: String, val hash: String)

    /** Devuelve -1 si la cadena es íntegra, o la posición (desde 0) del primer registro que falla. */
    fun verifyChain(entries: List<LogEntry>): Int {
        var prev = ZERO_HASH
        entries.forEachIndexed { k, e ->
            if (e.i != k || e.prev != prev) return k
            if (logHash(e.i, e.ts, e.caseId, e.action, e.detail, e.prev) != e.hash) return k
            prev = e.hash
        }
        return -1
    }

    /** Mensaje que se firma por cada registro de bitácora. */
    fun logMsg(caseId: String, i: Int, hash: String) = "a3Des-bitacora-v1\n$caseId\n$i\n$hash"

    /** Cifra con AES-GCM: "A3E1" + IV + texto cifrado con etiqueta. */
    fun seal(key: SecretKey, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        val iv = c.iv
        require(iv.size == IV_LEN) { "IV inesperado" }
        return MAGIC + iv + c.doFinal(plain)
    }

    /** Descifra un bloque "A3E1"; lanza excepción si fue alterado o la clave no corresponde. */
    fun open(key: SecretKey, blob: ByteArray): ByteArray {
        require(isSealed(blob)) { "No es un bloque A3E1" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, blob, MAGIC.size, IV_LEN))
        return c.doFinal(blob, MAGIC.size + IV_LEN, blob.size - MAGIC.size - IV_LEN)
    }

    fun isSealed(b: ByteArray): Boolean =
        b.size > MAGIC.size + IV_LEN && b.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)
}
