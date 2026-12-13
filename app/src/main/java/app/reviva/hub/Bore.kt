package app.reviva.hub

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Cliente do protocolo "bore" (github.com/ekzhang/bore) escrito em Kotlin, sem binário extra.
 * Abre uma porta TCP pública num servidor bore (padrão: bore.pub, gratuito e sem conta)
 * e encaminha as conexões para uma porta local. Mensagens são JSON terminadas em byte 0.
 */
class Bore(private val server: String, private val localPort: Int) {
    private val controlPort = 7835
    @Volatile private var control: Socket? = null
    @Volatile private var closed = false

    private fun open(): Socket {
        val s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(server, controlPort), 8000)
        return s
    }

    private fun send(s: Socket, json: String) {
        s.getOutputStream().write(json.toByteArray(Charsets.UTF_8) + 0)
        s.getOutputStream().flush()
    }

    private fun frame(ins: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = ins.read()
            if (b < 0) return null
            if (b == 0) return out.toString("UTF-8")
            out.write(b)
            if (out.size() > 256) throw IllegalStateException("resposta inválida do servidor")
        }
    }

    /** Conecta e devolve a porta pública. [wanted] = porta pedida (0 = qualquer). */
    fun connect(wanted: Int): Int {
        val s = open()
        control = s
        s.soTimeout = 8000
        send(s, JSONObject().put("Hello", wanted).toString())
        val ins = BufferedInputStream(s.getInputStream())
        val msg = frame(ins) ?: throw IllegalStateException("o servidor fechou a conexão")
        val o = try { JSONObject(msg) } catch (_: Exception) { throw IllegalStateException("resposta inesperada") }
        if (o.has("Error")) throw IllegalStateException(o.getString("Error"))
        if (o.has("Challenge")) throw IllegalStateException("este servidor exige senha")
        val port = o.optInt("Hello", -1)
        if (port <= 0) throw IllegalStateException("resposta inesperada")
        s.soTimeout = 15000 // o servidor manda heartbeat a cada 500 ms
        reader = ins
        return port
    }

    @Volatile private var reader: InputStream? = null

    /** Atende conexões até o túnel cair ou [close]. Bloqueia. */
    fun run() {
        val s = control ?: return
        val ins = reader ?: return
        while (!closed) {
            val msg = frame(ins) ?: return
            if (msg.startsWith("{")) {
                val o = JSONObject(msg)
                if (o.has("Connection")) {
                    val id = o.getString("Connection")
                    if (Regex("[0-9a-fA-F-]{32,40}").matches(id)) thread(isDaemon = true, name = "CellHost-Bore") { proxy(id) }
                } else if (o.has("Error")) throw IllegalStateException(o.getString("Error"))
            }
        }
        try { s.close() } catch (_: Exception) {}
    }

    private fun proxy(id: String) {
        var remote: Socket? = null
        var local: Socket? = null
        try {
            remote = open()
            send(remote, JSONObject().put("Accept", id).toString())
            local = Socket()
            local.tcpNoDelay = true
            local.connect(InetSocketAddress("127.0.0.1", localPort), 3000)
            val r = remote
            val l = local
            val t = thread(isDaemon = true) { pipe(r.getInputStream(), l.getOutputStream()); try { l.shutdownOutput() } catch (_: Exception) {} }
            pipe(l.getInputStream(), r.getOutputStream())
            try { r.shutdownOutput() } catch (_: Exception) {}
            t.join(2000)
        } catch (_: Exception) {
        } finally {
            try { remote?.close() } catch (_: Exception) {}
            try { local?.close() } catch (_: Exception) {}
        }
    }

    private fun pipe(i: InputStream, o: java.io.OutputStream) {
        val buf = ByteArray(16384)
        try {
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                o.write(buf, 0, n)
                o.flush()
            }
        } catch (_: Exception) {}
    }

    fun close() {
        closed = true
        try { control?.close() } catch (_: Exception) {}
    }
}
