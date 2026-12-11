package br.robo.spotlab

import java.net.HttpURLConnection
import java.net.URL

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
}
