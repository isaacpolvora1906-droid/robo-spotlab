package br.robo.spotlab

import org.json.JSONArray
import org.json.JSONObject

/** Baixa os feeds de notícias (forex ou cripto, conforme o ativo) e pede a avaliação ao núcleo. */
object Noticias {
    suspend fun atualizar(nucleo: Nucleo, arm: Armazem, ativo: String, cfgTxt: String): JSONObject {
        val feeds = JSONArray(nucleo.valor("JSON.stringify(Nucleo.feedsPara(${JSONObject.quote(ativo)}))"))
        val lidos = JSONArray(); val falhas = mutableListOf<String>()
        for (i in 0 until feeds.length()) {
            val f = feeds.getJSONObject(i)
            try { lidos.put(JSONObject().put("fonte", f.getString("fonte")).put("xml", Web.baixar(f.getString("url")))) }
            catch (e: Exception) { falhas += f.getString("fonte") }
        }
        val r = nucleo.chamar("avaliarNoticias", lidos.toString(), JSONObject.quote(ativo), cfgTxt,
            System.currentTimeMillis().toString(), "null")
        r.put("falhas", JSONArray(falhas)); r.put("fontesLidas", lidos.length())
        arm.noticias = r.toString()
        return r
    }
}
