package br.robo.spotlab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Situação atual, lida pela tela a cada 2 segundos. */
object Painel {
    @Volatile var rodando = false
    @Volatile var erro = ""
    @Volatile var atualizadoEm = 0L
}

/**
 * Serviço em primeiro plano: mantém o robô vivo com a tela apagada.
 * A cada ciclo: busca velas e preço, pergunta ao núcleo o que fazer, executa
 * as ordens na Binance sem pedir confirmação, dentro das travas.
 */
class RoboService : Service() {
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var laco: Job? = null
    private var trava: PowerManager.WakeLock? = null
    @Volatile private var pararPedido = false
    private lateinit var arm: Armazem
    private lateinit var nucleo: Nucleo

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate(); arm = Armazem(this); nucleo = Nucleo(this); criarCanais()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACAO_PARAR) {
            pararPedido = true
            if (laco?.isActive != true) { arm.ligado = false; encerrar() }
            return START_NOT_STICKY
        }
        // intent nulo = o sistema religou o serviço; só volta se o usuário deixou ligado
        if (intent == null && !arm.ligado) { stopSelf(); return START_NOT_STICKY }
        val tipo = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, ID_FIXA, notificacaoFixa("Iniciando…"), tipo)
        if (laco?.isActive != true) {
            pararPedido = false; arm.ligado = true
            trava = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "robo:laco").apply { acquire() }
            laco = escopo.launch { executar() }
        }
        return START_STICKY
    }

    private suspend fun executar() {
        Painel.rodando = true; Painel.erro = ""
        try {
            val cfgTxt = arm.config; val cfg = JSONObject(cfgTxt)
            val erros = JSONArray(nucleo.valor("JSON.stringify(Nucleo.validarConfig($cfgTxt))"))
            if (erros.length() > 0) throw RuntimeException(erros.getString(0))
            val conta = cfg.getString("conta"); val simbolo = cfg.getString("simbolo")
            val (key, secret) = arm.chaves(conta) ?: throw RuntimeException("Cadastre as chaves da conta $conta em Ajustes.")
            val bx = Binance(conta, key, secret)
            val regras = bx.regras(simbolo)
            val travas = cfg.getJSONObject("travas").toString()
            var estado = arm.estado ?: nucleo.valor("JSON.stringify(Nucleo.estadoNovo())")
            val t = cfg.getJSONObject("travas")
            avisar("Robô LIGADO • ${conta.uppercase()} • $simbolo • ${cfg.getString("tempoGrafico")} • travas ${t.get("perdaMaximaPorTrade")}/trade, ${t.get("perdaMaximaPorDia")}/dia, ${t.get("valorMaximoPorOrdem")}/ordem", false)

            suspend fun vender(motivo: String) {
                val livre = bx.saldoLivre(regras.base)
                val qtd = nucleo.valor("Nucleo.qtdVenda($estado,$livre,${regras.passo})").toDouble()
                if (qtd <= 0) {
                    estado = nucleo.chamar("semPosicao", estado).getJSONObject("estado").toString()
                    avisar("Posição não encontrada no saldo; registro limpo.", true); return
                }
                val fill = bx.ordemMercado(simbolo, "SELL", qtd)
                val r = nucleo.chamar("aposVenda", estado, fill, JSONObject.quote(motivo), travas, System.currentTimeMillis().toString())
                estado = r.getJSONObject("estado").toString(); arm.estado = estado
                avisar(r.getString("msg"), true)
            }

            var noticias: JSONObject? = null; var ultimaNoticia = 0L; var alertaAvisado = 0L
            val modoNoticias = cfg.optJSONObject("noticias")?.optString("modo", "bloquear") ?: "bloquear"

            while (escopo.isActive) {
                try {
                    if (pararPedido) {
                        if (!JSONObject(estado).isNull("posicao")) vender("Botão de parada")
                        avisar("Robô PARADO pelo botão de parada.", true); break
                    }
                    val agora = System.currentTimeMillis()
                    if (modoNoticias != "desligado" && agora - ultimaNoticia > 5 * 60_000) {
                        ultimaNoticia = agora
                        try {
                            val n = Noticias.atualizar(nucleo, arm, regras.base, cfgTxt)
                            n.remove("itens"); noticias = n
                            val em = n.optLong("alertaEm")
                            if (n.optBoolean("bloquear") && em != alertaAvisado) {
                                alertaAvisado = em
                                avisar((if (n.optBoolean("sair")) "Notícia negativa: posição será encerrada e entradas pausadas. " else "Notícia negativa: entradas pausadas. ") + n.optString("alertaTitulo"), true)
                            }
                        } catch (e: Exception) { arm.log("Notícias indisponíveis: ${e.message}") }
                    }
                    val velas = bx.velas(simbolo, cfg.getString("tempoGrafico"))
                    val velas5m = bx.velas(simbolo, "5m")
                    val preco = bx.preco(simbolo)
                    val mercado = "{velas:$velas,velas5m:$velas5m,preco:$preco,regras:${regras.json()},noticias:${noticias ?: "null"}}"
                    val r = nucleo.chamar("ciclo", estado, mercado, cfgTxt, agora.toString())
                    estado = r.getJSONObject("estado").toString()
                    val acoes = r.getJSONArray("acoes")
                    for (i in 0 until acoes.length()) {
                        val a = acoes.getJSONObject(i)
                        if (a.getString("tipo") == "COMPRAR") {
                            try {
                                val fill = bx.ordemMercado(simbolo, "BUY", a.getDouble("qtd"))
                                val c = nucleo.chamar("aposCompra", estado, fill, System.currentTimeMillis().toString())
                                estado = c.getJSONObject("estado").toString()
                                avisar(c.getString("msg") + " • perda no stop ≈ %.2f".format(a.getDouble("perdaNoStop")), true)
                            } catch (e: Exception) {
                                estado = nucleo.chamar("compraFalhou", estado).getJSONObject("estado").toString()
                                throw e
                            }
                        } else vender(a.getString("motivo"))
                    }
                    arm.estado = estado; Painel.erro = ""; Painel.atualizadoEm = System.currentTimeMillis()
                    val e = JSONObject(estado)
                    atualizarFixa(if (e.isNull("posicao")) "Sem posição • $preco • ${e.optString("ultimoMotivo")}"
                        else "EM POSIÇÃO • preço $preco • ${e.optString("ultimoMotivo")}")
                    delay(cfg.optLong("intervaloChecagemSeg", 5).coerceIn(2, 60) * 1000)
                } catch (e: Exception) {
                    arm.estado = estado
                    Painel.erro = e.message ?: e.toString(); arm.log("Erro: ${Painel.erro}")
                    atualizarFixa("Erro, tentando de novo: ${Painel.erro}")
                    delay(15000)
                }
            }
        } catch (e: Exception) {
            Painel.erro = e.message ?: e.toString(); avisar("Robô não iniciou: ${Painel.erro}", true)
        } finally {
            arm.ligado = false; Painel.rodando = false; encerrar()
        }
    }

    private fun encerrar() {
        runCatching { trava?.release() }; trava = null
        nucleo.fechar()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() { escopo.cancel(); runCatching { trava?.release() }; Painel.rodando = false; super.onDestroy() }

    // ---------- notificações ----------
    private fun criarCanais() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CANAL_FIXO, "Robô em execução", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CANAL_ORDENS, "Ordens e alertas", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun abrirApp() = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun notificacaoFixa(texto: String): Notification {
        val parar = PendingIntent.getService(this, 1, Intent(this, RoboService::class.java).setAction(ACAO_PARAR), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CANAL_FIXO).setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Robô Spot Lab ligado").setContentText(texto).setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(abrirApp())
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "PARAR (vende e desliga)", parar).build()
    }

    private fun atualizarFixa(texto: String) = getSystemService(NotificationManager::class.java).notify(ID_FIXA, notificacaoFixa(texto))

    private fun avisar(texto: String, notificar: Boolean) {
        arm.log(texto)
        if (notificar) getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis() % 100000).toInt() + 10,
            NotificationCompat.Builder(this, CANAL_ORDENS).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Robô Spot Lab").setContentText(texto).setStyle(NotificationCompat.BigTextStyle().bigText(texto))
                .setContentIntent(abrirApp()).setAutoCancel(true).build())
    }

    companion object {
        const val ACAO_PARAR = "br.robo.spotlab.PARAR"
        private const val CANAL_FIXO = "fixo"; private const val CANAL_ORDENS = "ordens"; private const val ID_FIXA = 1
    }
}
