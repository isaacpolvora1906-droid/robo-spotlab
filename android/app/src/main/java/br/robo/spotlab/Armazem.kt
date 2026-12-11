package br.robo.spotlab

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Guarda config, estado, log e chaves (as chaves ficam criptografadas). */
class Armazem(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("robo", Context.MODE_PRIVATE)
    private val seguro: SharedPreferences by lazy {
        val chave = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(ctx, "chaves", chave,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }
    private val arqEstado = File(ctx.filesDir, "estado-iq.json")
    private val arqLog = File(ctx.filesDir, "log.txt")

    var config: String
        get() = prefs.getString("config", null)?.takeIf { it.contains("\"ativoId\"") } ?: CONFIG_PADRAO // config antiga (Binance) volta ao padrão
        set(v) = prefs.edit().putString("config", v).apply()

    /** Ligado = o usuário quer o robô rodando (usado para religar após o sistema matar o serviço). */
    var ligado: Boolean
        get() = prefs.getBoolean("ligado", false)
        set(v) = prefs.edit().putBoolean("ligado", v).apply()

    /** Login da IQ Option, guardado criptografado no celular. */
    fun salvarLogin(email: String, senha: String, ssid: String) =
        seguro.edit().putString("email", email.trim()).putString("senha", senha).putString("ssid", ssid).apply()
    fun salvarSsid(ssid: String) = seguro.edit().putString("ssid", ssid).apply()
    val email: String? get() = seguro.getString("email", null)
    val senha: String? get() = seguro.getString("senha", null)
    val ssid: String? get() = seguro.getString("ssid", null)?.takeIf { it.isNotBlank() }
    fun sair() = seguro.edit().clear().apply()

    var estado: String?
        get() = if (arqEstado.exists()) arqEstado.readText() else null
        set(v) {
            if (v == null) { arqEstado.delete(); return }
            val tmp = File(ctx.filesDir, "estado.tmp"); tmp.writeText(v); tmp.renameTo(arqEstado)
        }

    private val arqNoticias = File(ctx.filesDir, "noticias.json")
    var noticias: String?
        get() = if (arqNoticias.exists()) arqNoticias.readText() else null
        set(v) { if (v == null) arqNoticias.delete() else arqNoticias.writeText(v) }

    @Synchronized
    fun log(texto: String) {
        val hora = SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR")).format(Date())
        arqLog.appendText("$hora • $texto\n")
        if (arqLog.length() > 300_000) arqLog.writeText(arqLog.readLines().takeLast(1500).joinToString("\n") + "\n")
    }

    fun ultimasLinhas(n: Int): List<String> = if (arqLog.exists()) arqLog.readLines().takeLast(n).reversed() else emptyList()

    companion object {
        const val CONFIG_PADRAO = """{"conta":"treino","confirmoReal":false,"ativo":"EURUSD-OTC","ativoId":76,"tempoGrafico":"1m","expiracaoMin":3,"valorOperacao":2,"payoutMinimo":0.75,"estrategia":"structure","travas":{"perdaMaximaPorDia":10,"valorMaximoPorOrdem":5,"maximoTradesPorDia":20},"pausaEntreTradesSeg":60,"intervaloChecagemSeg":3,"noticias":{"modo":"bloquear","janelaMin":30}}"""
    }
}
