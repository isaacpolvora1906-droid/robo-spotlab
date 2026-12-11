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
import org.json.JSONArray
import org.json.JSONObject

/** Tela: uma página HTML (assets/ui.html) que conversa com o app pela ponte "App". */
class MainActivity : Activity() {
    private lateinit var arm: Armazem

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arm = Armazem(this)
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
