package cl.a3des.app

import cl.a3des.app.Integrity.LogEntry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import javax.crypto.KeyGenerator

/**
 * Pruebas de los algoritmos de integridad. Los valores esperados se calcularon con
 * Node.js (crypto + JSON.stringify), es decir, con el mismo algoritmo que usa la interfaz:
 * si una prueba falla, la app dejaría de verificar evidencia ya registrada.
 */
class IntegrityTest {
    private val raw = listOf(
        listOf("0", "2026-12-18T03:10:00-03:00", "c1", "Caso creado", "Apertura del registro digital en a3Des 0.9"),
        listOf("1", "2026-12-18T03:11:05-03:00", "c1", "Datos del caso",
            "Título: «Homicidio \"La Pintana\"» → «Ñuñoa\\\\sitio»\nlínea\ttab\u0001\u000b \uD83D\uDCF7"),
        listOf("2", "2026-12-18T03:12:00-03:00", "c1", "Captura", "IMG_1.jpg sha256 abc"),
    )
    private val expected = listOf(
        "94047536e1c737f9e1c7aa7655cacc760b12895cad201f9ce9f00bf801c3b947",
        "2b9bd551f116b85586867498f1634b208f227b88511213e85da3b6b8120124d1",
        "db26f7b4f4d1edb806bfff5a7971161230f58ebf123336dd183021aca53c9534",
    )

    private fun chain(): List<LogEntry> {
        var prev = Integrity.ZERO_HASH
        return raw.map { r ->
            val h = Integrity.logHash(r[0].toInt(), r[1], r[2], r[3], r[4], prev)
            LogEntry(r[0].toInt(), r[1], r[2], r[3], r[4], prev, h).also { prev = h }
        }
    }

    @Test fun sha256VectoresConocidos() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Integrity.sha256(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Integrity.sha256("abc"))
    }

    @Test fun sha256DeArchivoGrandeIgualAlDeMemoria() {
        val data = ByteArray(300_000) { (it * 31 + 7).toByte() }
        val f = File.createTempFile("a3des", ".bin")
        try {
            f.writeBytes(data)
            assertEquals(Integrity.sha256(data), Integrity.sha256(f))
        } finally { f.delete() }
    }

    @Test fun jsStringComoJavaScript() {
        assertEquals("\"a\\\"b\\\\c\\n\\t\\u0001\\u001f\"", Integrity.jsString("a\"b\\c\n\t\u0001\u001f"))
        assertEquals("\"Ñ → 📷\"", Integrity.jsString("Ñ → \uD83D\uDCF7"))
        assertEquals("\"\\ud800x\"", Integrity.jsString("\uD800x"))
        assertEquals("\"/\"", Integrity.jsString("/"))
    }

    @Test fun huellaEncadenadaIgualALaInterfaz() {
        assertEquals(expected, chain().map { it.hash })
        assertEquals(-1, Integrity.verifyChain(chain()))
    }

    @Test fun detectaAlteraciones() {
        val c = chain()
        assertEquals(1, Integrity.verifyChain(c.toMutableList().also { it[1] = it[1].copy(detail = "otro") }))
        assertEquals(1, Integrity.verifyChain(c.toMutableList().also { it.removeAt(1) }))
        assertEquals(2, Integrity.verifyChain(c.toMutableList().also { it[2] = it[2].copy(prev = Integrity.ZERO_HASH) }))
        assertEquals(0, Integrity.verifyChain(c.toMutableList().also { it[0] = it[0].copy(ts = "2026-12-18T03:10:01-03:00") }))
        assertEquals(-1, Integrity.verifyChain(emptyList()))
    }

    @Test fun mensajeFirmadoDeBitacora() {
        assertEquals("a3Des-bitacora-v1\nc1\n2\n" + expected[2], Integrity.logMsg("c1", 2, expected[2]))
    }

    @Test fun cifradoA3E1IdaYVuelta() {
        val k = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val plain = "{\"sha256\":\"abc\",\"caso\":\"Ñuñoa\"}".toByteArray(Charsets.UTF_8)
        val b = Integrity.seal(k, plain)
        assertTrue(Integrity.isSealed(b))
        assertFalse(Integrity.isSealed(plain))
        assertEquals("A3E1", String(b, 0, 4, Charsets.US_ASCII))
        assertEquals(4 + 12 + plain.size + 16, b.size)
        assertArrayEquals(plain, Integrity.open(k, b))
        val b2 = Integrity.seal(k, plain)
        assertFalse("el IV debe ser distinto en cada cifrado", b.copyOfRange(4, 16).contentEquals(b2.copyOfRange(4, 16)))
    }

    @Test fun cifradoDetectaManipulacionYClaveIncorrecta() {
        val gen = KeyGenerator.getInstance("AES").apply { init(256) }
        val k = gen.generateKey()
        val b = Integrity.seal(k, "ficha".toByteArray())
        val t = b.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        try { Integrity.open(k, t); fail("debió rechazar el bloque alterado") } catch (_: Exception) {}
        try { Integrity.open(gen.generateKey(), b); fail("debió rechazar otra clave") } catch (_: Exception) {}
    }
}
