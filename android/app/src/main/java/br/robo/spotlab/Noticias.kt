package br.robo.spotlab

import org.json.JSONArray
import org.json.JSONObject

/** Baixa os feeds de notícias e o índice de medo e ganância, e pede a avaliação ao núcleo. */
object Noticias {
    suspend fun atualizar(nucleo: Nucleo, arm: Armazem, base: String, cfgTxt: String): JSONObject {
        val feeds = JSONArray(nucleo.valor("JSON.stringify(Nucleo.feeds())"))
        val lidos = JSONArray(); val falhas = mutableListOf<String>()
        for (i in 0 until feeds.length()) {
            val f = feeds.getJSONObject(i)
            try { lidos.put(JSONObject().put("fonte", f.getString("fonte")).put("xml", Web.baixar(f.getString("url")))) }
            catch (e: Exception) { falhas += f.getString("fonte") }
        }
        val medo = try {
            val d = JSONObject(Web.baixar("https://api.alternative.me/fng/?limit=1")).getJSONArray("data").getJSONObject(0)
            JSONObject().put("valor", d.getString("value").toInt()).put("rotulo", traduzir(d.getString("value_classification")))
        } catch (e: Exception) { null }
        val r = nucleo.chamar("avaliarNoticias", lidos.toString(), JSONObject.quote(base), cfgTxt,
            System.currentTimeMillis().toString(), medo?.toString() ?: "null")
        r.put("falhas", JSONArray(falhas)); r.put("fontesLidas", lidos.length())
        arm.noticias = r.toString()
        return r
    }

    private fun traduzir(s: String) = when (s.lowercase()) {
        "extreme fear" -> "Medo extremo"; "fear" -> "Medo"; "neutral" -> "Neutro"
        "greed" -> "Ganância"; "extreme greed" -> "Ganância extrema"; else -> s
    }
}
