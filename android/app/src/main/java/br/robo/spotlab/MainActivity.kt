package br.robo.spotlab

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Tela: uma página HTML (assets/ui.html) que conversa com o app pela ponte "App". */
class MainActivity : Activity() {
    private lateinit var arm: Armazem
    private lateinit var nucleo: Nucleo
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var estudo = "{}"
    @Volatile private var contaInfo = "{}"
    @Volatile private var login = "{}"
    @Volatile private var buscandoNoticias = false
    private var token2fa: String? = null
    private var loginPendente: Pair<String, String>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arm = Armazem(this); nucleo = Nucleo(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.allowFileAccess = false
        web.webChromeClient = WebChromeClient() // mostra as caixas de confirmação
        web.addJavascriptInterface(Ponte(), "App")
        web.loadUrl("file:///android_asset/ui.html")
        setContentView(web)
    }

    override fun onDestroy() { escopo.cancel(); nucleo.fechar(); super.onDestroy() }

    inner class Ponte {
        @JavascriptInterface fun config(): String = arm.config
        @JavascriptInterface fun salvarConfig(json: String): String {
            if (Painel.rodando) return "Pare o robô antes de mudar os ajustes."
            return try { JSONObject(json); arm.config = json; "" } catch (e: Exception) { "Ajustes inválidos." }
        }

        // ---------- login IQ Option ----------
        @JavascriptInterface fun logado(): String = JSONObject().put("ok", arm.ssid != null).put("email", arm.email ?: "").toString()
        @JavascriptInterface fun entrar(email: String, senha: String) {
            if (email.isBlank() || senha.isBlank()) { login = JSONObject().put("erro", "Preencha e-mail e senha.").toString(); return }
            login = JSONObject().put("buscando", true).toString()
            escopo.launch {
                login = try {
                    val (estado, valor) = withContext(Dispatchers.IO) { IqOption.entrar(email.trim(), senha) }
                    if (estado == "2fa") {
                        token2fa = valor; loginPendente = email.trim() to senha
                        JSONObject().put("pedeCodigo", true).toString()
                    } else { arm.salvarLogin(email, senha, valor); JSONObject().put("ok", true).toString() }
                } catch (e: Exception) { JSONObject().put("erro", e.message ?: e.toString()).toString() }
            }
        }
        @JavascriptInterface fun confirmarCodigo(codigo: String) {
            val p = loginPendente; val tk = token2fa
            if (p == null || tk == null) { login = JSONObject().put("erro", "Entre de novo com e-mail e senha.").toString(); return }
            login = JSONObject().put("buscando", true).toString()
            escopo.launch {
                login = try {
                    val ssid = withContext(Dispatchers.IO) { IqOption.confirmarCodigo(p.first, p.second, codigo, tk) }
                    arm.salvarLogin(p.first, p.second, ssid); loginPendente = null; token2fa = null
                    JSONObject().put("ok", true).toString()
                } catch (e: Exception) { JSONObject().put("erro", e.message ?: e.toString()).put("pedeCodigo", true).toString() }
            }
        }
        @JavascriptInterface fun estadoLogin(): String = login
        @JavascriptInterface fun sair(): String {
            if (Painel.rodando) return "Pare o robô antes de sair."
            arm.sair(); login = "{}"; contaInfo = "{}"; return ""
        }

        // ---------- conta ----------
        @JavascriptInterface fun consultarConta() {
            if (Painel.rodando) { contaInfo = Painel.saldos; return } // usa a conexão do robô
            if (JSONObject(contaInfo).optBoolean("buscando")) return
            contaInfo = JSONObject().put("buscando", true).toString()
            escopo.launch {
                contaInfo = try {
                    val iq = Sessao.abrir(arm)
                    try {
                        val s = iq.saldos(); val out = JSONObject()
                        for (i in 0 until s.length()) {
                            val b = s.getJSONObject(i)
                            when (b.optInt("type")) {
                                1 -> out.put("real", b.getDouble("amount")).put("moeda", b.optString("currency"))
                                4 -> out.put("treino", b.getDouble("amount"))
                            }
                        }
                        out.put("em", System.currentTimeMillis()).toString()
                    } finally { iq.fechar() }
                } catch (e: Exception) { JSONObject().put("erro", e.message ?: e.toString()).toString() }
            }
        }
        @JavascriptInterface fun conta(): String = if (Painel.rodando && Painel.saldos != "{}") Painel.saldos else contaInfo

        // ---------- robô ----------
        @JavascriptInterface fun iniciar() { startForegroundService(Intent(this@MainActivity, RoboService::class.java)) }
        @JavascriptInterface fun parar() {
            if (Painel.rodando) startService(Intent(this@MainActivity, RoboService::class.java).setAction(RoboService.ACAO_PARAR))
            else arm.ligado = false
        }
        @JavascriptInterface fun zerarHistorico(): String {
            if (Painel.rodando) return "Pare o robô antes."
            val e = arm.estado?.let { JSONObject(it) }
            if (e != null && !e.isNull("operacao")) return "Existe operação aberta. Espere ela expirar."
            arm.estado = null; return ""
        }
        @JavascriptInterface fun status(): String = JSONObject()
            .put("rodando", Painel.rodando).put("erro", Painel.erro).put("atualizadoEm", Painel.atualizadoEm)
            .put("estado", arm.estado?.let { JSONObject(it) } ?: JSONObject.NULL)
            .put("log", JSONArray(arm.ultimasLinhas(80))).toString()

        // ---------- Time Machine ----------
        @JavascriptInterface fun testarEstrategias() {
            if (JSONObject(estudo).optBoolean("rodando")) return
            estudo = JSONObject().put("rodando", true).toString()
            escopo.launch {
                estudo = try {
                    val cfgTxt = arm.config; val cfg = JSONObject(cfgTxt); val id = cfg.getInt("ativoId")
                    val tam = mapOf("1m" to 60, "5m" to 300, "15m" to 900).getValue(cfg.getString("tempoGrafico"))
                    val iq = Sessao.abrir(arm)
                    val (velas, sessao, payout) = try {
                        Triple(iq.velas(id, tam, 1000), iq.velas(id, 300, 1000), iq.payout(id, cfg.getString("ativo")).first)
                    } finally { iq.fechar() }
                    val p = if (payout > 0) payout else 0.85
                    nucleo.chamar("estudar", velas, sessao, cfgTxt, p.toString()).put("rodando", false).toString()
                } catch (e: Exception) { JSONObject().put("rodando", false).put("erro", e.message ?: e.toString()).toString() }
            }
        }
        @JavascriptInterface fun estudo(): String = estudo
        @JavascriptInterface fun usarEstrategia(id: String): String {
            if (Painel.rodando) return "Pare o robô antes de trocar a estratégia."
            val c = JSONObject(arm.config); c.put("estrategia", id); arm.config = c.toString(); return ""
        }

        // ---------- notícias ----------
        @JavascriptInterface fun noticias(): String = JSONObject()
            .put("buscando", buscandoNoticias).put("dados", arm.noticias?.let { JSONObject(it) } ?: JSONObject.NULL).toString()
        @JavascriptInterface fun atualizarNoticias() {
            if (buscandoNoticias) return
            buscandoNoticias = true
            escopo.launch {
                try {
                    val cfgTxt = arm.config
                    withContext(Dispatchers.IO) { Noticias.atualizar(nucleo, arm, JSONObject(cfgTxt).getString("ativo"), cfgTxt) }
                } catch (e: Exception) { arm.log("Notícias indisponíveis: ${e.message}") }
                finally { buscandoNoticias = false }
            }
        }

        // ---------- sistema ----------
        @JavascriptInterface fun bateriaLiberada(): Boolean =
            (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        @SuppressLint("BatteryLife")
        @JavascriptInterface fun liberarBateria() {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        @JavascriptInterface fun abrirLink(url: String) {
            if (url.startsWith("https://")) startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }
}
