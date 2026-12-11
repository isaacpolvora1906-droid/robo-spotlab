package br.robo.spotlab

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Cliente da IQ Option pelo mesmo protocolo do site (não existe API oficial).
 * Baseado nas bibliotecas da comunidade (iqoptionapi). Pode parar de funcionar
 * se a IQ Option mudar o site.
 */
class IqOption(private val ssid: String) {
    private val http = OkHttpClient.Builder() // sem ping: a IQ Option não responde pong e derrubava a conexão
        .readTimeout(0, TimeUnit.MILLISECONDS).build()
    private var ws: WebSocket? = null
    private val esperando = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val contador = AtomicLong(System.currentTimeMillis() % 100000)
    @Volatile var conectado = false; private set
    @Volatile var horaServidorMs = 0L; private set
    @Volatile private var diferencaRelogio = 0L
    @Volatile var motivoQueda = ""; private set

    fun agoraServidorSeg(): Long = (System.currentTimeMillis() + diferencaRelogio) / 1000

    /** Abre o WebSocket e autentica com o ssid. Devolve o perfil. */
    suspend fun conectar(): JSONObject {
        val pronto = CompletableDeferred<Unit>()
        val perfil = CompletableDeferred<JSONObject>()
        esperando["profile"] = perfil
        val req = Request.Builder().url("wss://iqoption.com/echo/websocket")
            .header("User-Agent", AGENTE).header("Origin", "https://iqoption.com").build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { pronto.complete(Unit) }
            override fun onMessage(webSocket: WebSocket, text: String) { receber(text) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                conectado = false; motivoQueda = t.message ?: "falha de conexão"
                pronto.completeExceptionally(t); esperando.values.forEach { it.completeExceptionally(t) }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { conectado = false; motivoQueda = "fechado ($code)" }
        })
        withTimeout(15000) { pronto.await() }
        enviar("ssid", JSONObject.quote(ssid))
        val p = withTimeout(15000) { perfil.await() }
        if (p.optBoolean("_falso")) throw SessaoInvalida()
        conectado = true
        return p
    }

    fun fechar() { conectado = false; runCatching { ws?.close(1000, "fim") }; ws = null }

    private fun enviar(nome: String, msgJson: String, requestId: String = "") {
        val txt = """{"name":"$nome","msg":$msgJson,"request_id":"$requestId"}"""
        if (ws?.send(txt) != true) throw RuntimeException("Sem conexão com a IQ Option.")
    }

    private fun receber(texto: String) {
        val m = runCatching { JSONObject(texto) }.getOrNull() ?: return
        val nome = m.optString("name"); val rid = m.optString("request_id")
        when (nome) {
            "timeSync" -> { horaServidorMs = m.optLong("msg"); diferencaRelogio = horaServidorMs - System.currentTimeMillis() }
            "heartbeat" -> runCatching {
                enviar("heartbeat", JSONObject().put("heartbeatTime", m.opt("msg")).put("userTime", System.currentTimeMillis() + diferencaRelogio).toString())
            }
            "profile" -> {
                val msg = m.opt("msg")
                val p = if (msg is JSONObject) msg else JSONObject().put("_falso", true)
                esperando.remove("profile")?.complete(p)
            }
            else -> {
                // respostas a pedidos: primeiro pelo request_id, depois pelo nome
                if (rid.isNotEmpty()) esperando.remove("rid:$rid")?.complete(m)
                esperando.remove("nome:$nome")?.complete(m)
            }
        }
    }

    private suspend fun pedir(corpo: JSONObject, nomeResposta: String? = null, tempo: Long = 15000): JSONObject {
        val rid = contador.incrementAndGet().toString()
        val d = CompletableDeferred<JSONObject>()
        val chave = if (nomeResposta != null) "nome:$nomeResposta" else "rid:$rid"
        esperando[chave] = d
        try {
            enviar("sendMessage", corpo.toString(), rid)
            return withTimeout(tempo) { d.await() }
        } finally { esperando.remove(chave) }
    }

    /** Saldos: type 1 = real, 4 = treino. */
    suspend fun saldos(): JSONArray {
        val r = pedir(JSONObject().put("name", "get-balances").put("version", "1.0"), nomeResposta = "balances")
        return r.optJSONArray("msg") ?: throw RuntimeException("Resposta de saldo inesperada.")
    }

    suspend fun saldo(conta: String): Pair<Long, Double> {
        val tipo = if (conta == "real") 1 else 4
        val s = saldos()
        for (i in 0 until s.length()) {
            val b = s.getJSONObject(i)
            if (b.optInt("type") == tipo) return b.getLong("id") to b.getDouble("amount")
        }
        throw RuntimeException("Conta ${if (tipo == 1) "real" else "de treino"} não encontrada na IQ Option.")
    }

    /** Velas como a IQ Option devolve (lista de {from,to,open,close,min,max,volume}). */
    suspend fun velas(ativoId: Int, tamanhoSeg: Int, quantidade: Int): String {
        val corpo = JSONObject().put("name", "get-candles").put("version", "2.0").put("body",
            JSONObject().put("active_id", ativoId).put("size", tamanhoSeg).put("to", agoraServidorSeg()).put("count", quantidade))
        val r = pedir(corpo, nomeResposta = "candles", tempo = 20000)
        val lista = r.optJSONObject("msg")?.optJSONArray("candles") ?: throw RuntimeException("A IQ Option não devolveu velas (${r.optString("name")}).")
        return lista.toString()
    }

    /**
     * Payout turbo do ativo (0..1), se está aberto e um diagnóstico curto.
     * Usa o pedido novo (get-initialization-data); se falhar, tenta o antigo.
     */
    suspend fun payout(ativoId: Int, nomeAtivo: String): Triple<Double, Boolean, String> {
        var diag = ""
        val dados: JSONObject? = try {
            val r = pedir(JSONObject().put("name", "get-initialization-data").put("version", "3.0").put("body", JSONObject()),
                nomeResposta = "initialization-data", tempo = 20000)
            r.optJSONObject("msg")
        } catch (e: Exception) { diag += "v3: ${e.message}; "; null }
        val turbo = dados?.optJSONObject("turbo")?.optJSONObject("actives") ?: try {
            val d = CompletableDeferred<JSONObject>(); esperando["nome:api_option_init_all_result"] = d
            enviar("api_option_init_all", "\"\"")
            withTimeout(20000) { d.await() }.optJSONObject("msg")?.optJSONObject("result")?.optJSONObject("turbo")?.optJSONObject("actives")
        } catch (e: Exception) { diag += "v1: ${e.message}; "; null }
        if (turbo == null) return Triple(0.0, false, diag + "sem lista de ativos turbo")
        // procura pelo código e pelo nome normalizado ("front.EURUSD", "EUR/USD", "EURUSD-OTC"...)
        fun norm(x: String) = x.substringAfterLast(".").uppercase().replace(Regex("[^A-Z0-9]"), "")
        val alvo = norm(nomeAtivo)
        var ativo = turbo.optJSONObject(ativoId.toString())?.takeIf { norm(it.optString("name")) == alvo || it.optString("name").isBlank() }
        val amostra = mutableListOf<String>()
        if (ativo == null) {
            val chaves = turbo.keys()
            while (chaves.hasNext()) {
                val k = chaves.next(); val a = turbo.optJSONObject(k) ?: continue
                val nomes = listOf(a.optString("name"), a.optString("ticker"), a.optString("description"), a.optString("symbol"))
                if (amostra.size < 6) amostra += "$k=" + nomes.filter { it.isNotBlank() }.joinToString("|")
                if (nomes.any { it.isNotBlank() && norm(it) == alvo }) { ativo = a; break }
            }
        }
        if (ativo == null) return Triple(0.0, false, diag + "ativo $nomeAtivo ($ativoId) não está na lista turbo (${turbo.length()} ativos). Exemplos: ${amostra.joinToString("; ")}")
        val comissao = ativo.optJSONObject("option")?.optJSONObject("profit")?.optDouble("commission", Double.NaN) ?: Double.NaN
        val habilitado = ativo.optBoolean("enabled", false); val suspenso = ativo.optBoolean("is_suspended", false)
        diag += "enabled=$habilitado suspended=$suspenso commission=$comissao"
        val p = if (comissao.isNaN()) 0.0 else (100.0 - comissao) / 100.0
        return Triple(p, habilitado && !suspenso, diag)
    }

    /** Abre uma opção turbo. Devolve o id da operação. */
    suspend fun abrirTurbo(ativoId: Int, direcao: String, valor: Double, expiraSeg: Long, balanceId: Long): Long {
        val corpo = JSONObject().put("name", "binary-options.open-option").put("version", "1.0").put("body",
            JSONObject().put("price", valor).put("active_id", ativoId).put("expired", expiraSeg)
                .put("direction", direcao).put("option_type_id", 3).put("user_balance_id", balanceId))
        val r = pedir(corpo, tempo = 10000)
        val msg = r.optJSONObject("msg") ?: throw RuntimeException("Resposta inesperada ao abrir a operação.")
        if (msg.has("id")) return msg.getLong("id")
        throw RuntimeException("IQ Option recusou: " + msg.optString("message", msg.toString()))
    }

    class SessaoInvalida : RuntimeException("Sessão da IQ Option expirou. Entre de novo em Ajustes.")

    companion object {
        const val AGENTE = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
        private val cliente = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()
        private val tipoJson = "application/json".toMediaType()

        /**
         * Login. Devolve ("ok", ssid) ou ("2fa", token) quando a IQ Option pede código.
         */
        fun entrar(email: String, senha: String, tokenLogin: String? = null): Pair<String, String> {
            val form = FormBody.Builder().add("identifier", email).add("password", senha)
            if (tokenLogin != null) form.add("token", tokenLogin)
            val req = Request.Builder().url("https://auth.iqoption.com/api/v2/login").post(form.build())
                .header("User-Agent", AGENTE).header("Referer", "https://iqoption.com/pt/login").build()
            cliente.newCall(req).execute().use { r ->
                val corpo = r.body?.string() ?: ""
                val j = runCatching { JSONObject(corpo) }.getOrNull() ?: JSONObject()
                val ssid = r.headers("Set-Cookie").firstNotNullOfOrNull { c ->
                    c.split(";").firstOrNull()?.trim()?.takeIf { it.startsWith("ssid=") }?.removePrefix("ssid=")
                } ?: j.optString("ssid").takeIf { it.isNotBlank() }
                if (ssid != null && r.isSuccessful) return "ok" to ssid
                if (j.optString("code") == "verify") {
                    // pede o envio do código e devolve o token para a confirmação
                    val t = verificar(JSONObject().put("method", "sms").put("token", j.getString("token")))
                    return "2fa" to (t.optString("token").ifBlank { j.getString("token") })
                }
                throw RuntimeException(mensagemErro(j, r.code))
            }
        }

        /** Confirma o código de verificação; devolve o ssid. */
        fun confirmarCodigo(email: String, senha: String, codigo: String, token: String): String {
            val v = verificar(JSONObject().put("code", codigo.trim()).put("token", token))
            val tokenLogin = v.optString("token").ifBlank { throw RuntimeException(mensagemErro(v, 0)) }
            val (estado, valor) = entrar(email, senha, tokenLogin)
            if (estado != "ok") throw RuntimeException("A IQ Option pediu outro código. Tente de novo.")
            return valor
        }

        private fun verificar(corpo: JSONObject): JSONObject {
            val req = Request.Builder().url("https://auth.iqoption.com/api/v2/verify/2fa")
                .post(corpo.toString().toRequestBody(tipoJson)).header("User-Agent", AGENTE)
                .header("Accept", "application/json").header("Referer", "https://iqoption.com/pt/login").build()
            cliente.newCall(req).execute().use { r ->
                val j = runCatching { JSONObject(r.body?.string() ?: "") }.getOrNull() ?: JSONObject()
                if (!r.isSuccessful && !j.has("token")) throw RuntimeException(mensagemErro(j, r.code))
                return j
            }
        }

        private fun mensagemErro(j: JSONObject, codigo: Int): String {
            val m = j.optString("message").ifBlank { j.optJSONArray("errors")?.optJSONObject(0)?.optString("title") ?: "" }
            return when {
                m.isNotBlank() -> "IQ Option: $m"
                codigo == 403 -> "IQ Option bloqueou o acesso (403). Pode ser restrição da região ou do aplicativo."
                else -> "Não foi possível entrar na IQ Option (código $codigo)."
            }
        }

    }
}
