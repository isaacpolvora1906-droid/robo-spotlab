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
    @Volatile private var estudo: String = "{}"
    @Volatile private var contaInfo: String = "{}"
    @Volatile private var buscandoNoticias = false

    override fun onDestroy() { escopo.cancel(); nucleo.fechar(); super.onDestroy() }

    private fun moedaBase(simbolo: String): String {
        for (q in listOf("FDUSD", "USDT", "USDC", "BUSD", "BRL", "EUR", "TRY", "BTC", "ETH", "BNB"))
            if (simbolo.endsWith(q) && simbolo.length > q.length) return simbolo.removeSuffix(q)
        return simbolo
    }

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

    inner class Ponte {
        @JavascriptInterface fun config(): String = arm.config
        @JavascriptInterface fun salvarConfig(json: String): String {
            if (Painel.rodando) return "Pare o robô antes de mudar os ajustes."
            return try { JSONObject(json); arm.config = json; "" } catch (e: Exception) { "Ajustes inválidos." }
        }
        @JavascriptInterface fun salvarChaves(conta: String, key: String, secret: String): String {
            if (key.length < 20 || secret.length < 20) return "Chave ou segredo curto demais."
            arm.salvarChaves(conta, key, secret); return ""
        }
        @JavascriptInterface fun temChaves(conta: String): Boolean = arm.chaves(conta) != null

        @JavascriptInterface fun iniciar() {
            startForegroundService(Intent(this@MainActivity, RoboService::class.java))
        }
        @JavascriptInterface fun parar() {
            if (Painel.rodando) startService(Intent(this@MainActivity, RoboService::class.java).setAction(RoboService.ACAO_PARAR))
            else arm.ligado = false
        }
        @JavascriptInterface fun zerarHistorico(): String {
            if (Painel.rodando) return "Pare o robô antes."
            val e = arm.estado?.let { JSONObject(it) }
            if (e != null && !e.isNull("posicao")) return "Existe posição aberta. Pare o robô (ele vende) antes de zerar."
            arm.estado = null; return ""
        }

        @JavascriptInterface fun status(): String = JSONObject()
            .put("rodando", Painel.rodando).put("erro", Painel.erro).put("atualizadoEm", Painel.atualizadoEm)
            .put("estado", arm.estado?.let { JSONObject(it) } ?: JSONObject.NULL)
            .put("log", JSONArray(arm.ultimasLinhas(80))).toString()

        /** Time Machine: baixa ~3,5 dias (5m) de velas reais e testa as 7 estratégias. */
        @JavascriptInterface fun testarEstrategias() {
            if (JSONObject(estudo).optBoolean("rodando")) return
            estudo = JSONObject().put("rodando", true).toString()
            escopo.launch {
                estudo = try {
                    val cfgTxt = arm.config; val cfg = JSONObject(cfgTxt); val sim = cfg.getString("simbolo")
                    val (velas, velas5m) = withContext(Dispatchers.IO) {
                        Web.velasPublicas(sim, cfg.getString("tempoGrafico")) to Web.velasPublicas(sim, "5m")
                    }
                    val r = nucleo.chamar("estudar", velas, velas5m, cfgTxt, System.currentTimeMillis().toString())
                    r.put("rodando", false).toString()
                } catch (e: Exception) {
                    JSONObject().put("rodando", false).put("erro", e.message ?: e.toString()).toString()
                }
            }
        }
        @JavascriptInterface fun estudo(): String = estudo

        /** Consulta a conta Binance das chaves cadastradas: tipo, saldos e permissão de negociar. */
        @JavascriptInterface fun consultarConta() {
            if (JSONObject(contaInfo).optBoolean("buscando")) return
            contaInfo = JSONObject().put("buscando", true).toString()
            escopo.launch {
                contaInfo = try {
                    val cfg = JSONObject(arm.config); val conta = cfg.getString("conta"); val sim = cfg.getString("simbolo")
                    val (k, sec) = arm.chaves(conta) ?: throw RuntimeException("Nenhuma chave cadastrada para a conta $conta.")
                    val base = moedaBase(sim); val cot = sim.removePrefix(base)
                    val r = withContext(Dispatchers.IO) { Binance(conta, k, sec).saldos(listOf(base, cot)) }
                    r.put("conta", conta).put("base", base).put("cotacao", cot).put("em", System.currentTimeMillis()).toString()
                } catch (e: Exception) { JSONObject().put("erro", e.message ?: e.toString()).toString() }
            }
        }
        @JavascriptInterface fun conta(): String = contaInfo
        @JavascriptInterface fun usarEstrategia(id: String): String {
            if (Painel.rodando) return "Pare o robô antes de trocar a estratégia."
            val c = JSONObject(arm.config); c.put("estrategia", id); arm.config = c.toString(); return ""
        }

        @JavascriptInterface fun noticias(): String = JSONObject()
            .put("buscando", buscandoNoticias).put("dados", arm.noticias?.let { JSONObject(it) } ?: JSONObject.NULL).toString()
        @JavascriptInterface fun atualizarNoticias() {
            if (buscandoNoticias) return
            buscandoNoticias = true
            escopo.launch {
                try {
                    val cfgTxt = arm.config
                    val base = moedaBase(JSONObject(cfgTxt).getString("simbolo"))
                    withContext(Dispatchers.IO) { Noticias.atualizar(nucleo, arm, base, cfgTxt) }
                } catch (e: Exception) { arm.log("Notícias indisponíveis: ${e.message}") }
                finally { buscandoNoticias = false }
            }
        }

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
