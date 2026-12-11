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
    private val arqEstado = File(ctx.filesDir, "estado.json")
    private val arqLog = File(ctx.filesDir, "log.txt")

    var config: String
        get() = prefs.getString("config", CONFIG_PADRAO) ?: CONFIG_PADRAO
        set(v) = prefs.edit().putString("config", v).apply()

    /** Ligado = o usuário quer o robô rodando (usado para religar após o sistema matar o serviço). */
    var ligado: Boolean
        get() = prefs.getBoolean("ligado", false)
        set(v) = prefs.edit().putBoolean("ligado", v).apply()

    fun salvarChaves(conta: String, key: String, secret: String) =
        seguro.edit().putString("key_$conta", key.trim()).putString("secret_$conta", secret.trim()).apply()

    fun chaves(conta: String): Pair<String, String>? {
        val k = seguro.getString("key_$conta", null); val s = seguro.getString("secret_$conta", null)
        return if (k.isNullOrBlank() || s.isNullOrBlank()) null else k to s
    }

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
        const val CONFIG_PADRAO = """{"conta":"testnet","confirmoReal":false,"simbolo":"BTCUSDT","tempoGrafico":"5m","estrategia":"structure","travas":{"perdaMaximaPorTrade":5,"perdaMaximaPorDia":20,"valorMaximoPorOrdem":50,"maximoTradesPorDia":10},"pausaEntreTradesSeg":300,"tempoMaximoPosicaoSeg":3600,"intervaloChecagemSeg":5,"noticias":{"modo":"bloquear","janelaMin":60}}"""
    }
}
