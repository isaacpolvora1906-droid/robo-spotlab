package br.robo.spotlab

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class Regras(val base: String, val cotacao: String, val passo: Double, val qtdMin: Double, val minimo: Double) {
    fun json(): String = JSONObject().put("passo", passo).put("qtdMin", qtdMin).put("minimo", minimo).toString()
}

/** Download simples (feeds de notícias, índice de medo e dados públicos). */
object Web {
    fun baixar(url: String, limite: Int = 800_000): String {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10000; con.readTimeout = 15000; con.instanceFollowRedirects = true
        con.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) RoboSpotLab")
        try {
            if (con.responseCode !in 200..299) throw RuntimeException("HTTP ${con.responseCode} em $url")
            val txt = con.inputStream.bufferedReader().readText()
            return if (txt.length > limite) txt.substring(0, limite) else txt
        } finally { con.disconnect() }
    }
    /** Velas do mercado real, sem chave (usadas no teste de estratégias). */
    fun velasPublicas(simbolo: String, intervalo: String, limite: Int = 1000): String =
        baixar("https://data-api.binance.vision/api/v3/klines?symbol=$simbolo&interval=$intervalo&limit=$limite", 2_000_000)
}

/** Cliente mínimo da API Spot da Binance (testnet ou real). */
class Binance(conta: String, private val chave: String, private val segredo: String) {
    private val base = if (conta == "real") "https://api.binance.com" else "https://testnet.binance.vision"

    private fun chamar(metodo: String, rota: String, params: Map<String, String> = emptyMap(), assinado: Boolean = false): String {
        val p = LinkedHashMap(params)
        if (assinado) { p["timestamp"] = System.currentTimeMillis().toString(); p["recvWindow"] = "5000" }
        var query = p.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        if (assinado) query += "&signature=" + hmac(query)
        val con = URL("$base$rota?$query").openConnection() as HttpURLConnection
        con.requestMethod = metodo; con.connectTimeout = 10000; con.readTimeout = 10000
        if (assinado) con.setRequestProperty("X-MBX-APIKEY", chave)
        try {
            val ok = con.responseCode in 200..299
            val corpo = (if (ok) con.inputStream else con.errorStream)?.bufferedReader()?.readText() ?: ""
            if (!ok) {
                val msg = runCatching { JSONObject(corpo).optString("msg") }.getOrNull() ?: corpo
                throw RuntimeException("Binance ${con.responseCode}: $msg")
            }
            return corpo
        } finally { con.disconnect() }
    }

    private fun hmac(texto: String): String {
        val mac = Mac.getInstance("HmacSHA256"); mac.init(SecretKeySpec(segredo.toByteArray(), "HmacSHA256"))
        return mac.doFinal(texto.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** Linhas cruas das velas, em JSON, prontas para o núcleo. */
    fun velas(simbolo: String, intervalo: String, limite: Int = 500): String =
        chamar("GET", "/api/v3/klines", mapOf("symbol" to simbolo, "interval" to intervalo, "limit" to limite.toString()))

    fun preco(simbolo: String): Double =
        JSONObject(chamar("GET", "/api/v3/ticker/price", mapOf("symbol" to simbolo))).getString("price").toDouble()

    fun regras(simbolo: String): Regras {
        val s = JSONObject(chamar("GET", "/api/v3/exchangeInfo", mapOf("symbol" to simbolo))).getJSONArray("symbols").optJSONObject(0)
            ?: throw RuntimeException("Par $simbolo não existe nesta conta.")
        var passo = 0.00001; var qtdMin = 0.0; var minimo = 0.0
        val f: JSONArray = s.getJSONArray("filters")
        for (i in 0 until f.length()) {
            val x = f.getJSONObject(i)
            when (x.getString("filterType")) {
                "LOT_SIZE" -> { passo = x.getString("stepSize").toDouble(); qtdMin = x.getString("minQty").toDouble() }
                "NOTIONAL" -> minimo = x.optString("minNotional", "0").toDouble()
                "MIN_NOTIONAL" -> if (minimo == 0.0) minimo = x.optString("minNotional", "0").toDouble()
            }
        }
        return Regras(s.getString("baseAsset"), s.getString("quoteAsset"), passo, qtdMin, minimo)
    }

    fun saldoLivre(ativo: String): Double {
        val b = JSONObject(chamar("GET", "/api/v3/account", mapOf("omitZeroBalances" to "true"), true)).getJSONArray("balances")
        for (i in 0 until b.length()) { val x = b.getJSONObject(i); if (x.getString("asset") == ativo) return x.getString("free").toDouble() }
        return 0.0
    }

    /** Saldos (livre + bloqueado) dos ativos pedidos; confirma também que a chave funciona. */
    fun saldos(ativos: List<String>): JSONObject {
        val conta = JSONObject(chamar("GET", "/api/v3/account", mapOf("omitZeroBalances" to "true"), true))
        val b = conta.getJSONArray("balances"); val out = JSONObject()
        for (a in ativos) out.put(a, 0.0)
        for (i in 0 until b.length()) {
            val x = b.getJSONObject(i); val a = x.getString("asset")
            if (a in ativos) out.put(a, x.getString("free").toDouble() + x.getString("locked").toDouble())
        }
        return JSONObject().put("saldos", out).put("podeNegociar", conta.optBoolean("canTrade", false))
    }

    /** Ordem a mercado. Devolve a resposta completa (executedQty, cummulativeQuoteQty). */
    fun ordemMercado(simbolo: String, lado: String, quantidade: Double): String =
        chamar("POST", "/api/v3/order", mapOf("symbol" to simbolo, "side" to lado, "type" to "MARKET",
            "quantity" to BigDecimal.valueOf(quantidade).stripTrailingZeros().toPlainString(),
            "newOrderRespType" to "FULL"), true)
}
