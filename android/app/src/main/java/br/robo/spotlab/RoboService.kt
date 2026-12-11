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
    @Volatile var saldos = "{}"
}

/**
 * Serviço em primeiro plano: mantém o robô vivo com a tela apagada.
 * A cada ciclo: busca velas e payout, pergunta ao núcleo o que fazer, abre
 * as operações na IQ Option sem pedir confirmação, dentro das travas.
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
        var iq: IqOption? = null
        try {
            val cfgTxt = arm.config; val cfg = JSONObject(cfgTxt)
            val erros = JSONArray(nucleo.valor("JSON.stringify(Nucleo.validarConfig($cfgTxt))"))
            if (erros.length() > 0) throw RuntimeException(erros.getString(0))
            val conta = cfg.getString("conta"); val ativo = cfg.getString("ativo"); val ativoId = cfg.getInt("ativoId")
            val tamanho = mapOf("1m" to 60, "5m" to 300, "15m" to 900).getValue(cfg.getString("tempoGrafico"))
            var estado = arm.estado ?: nucleo.valor("JSON.stringify(Nucleo.estadoNovo())")
            val t = cfg.getJSONObject("travas")
            iq = Sessao.abrir(arm)
            val (balanceId, saldoInicial) = iq.saldo(conta)
            avisar("Robô LIGADO • conta ${if (conta == "real") "REAL" else "TREINO"} (saldo %.2f) • $ativo • velas ${cfg.getString("tempoGrafico")} • expiração ${cfg.getInt("expiracaoMin")} min • %s por operação • perda máx. dia %s".format(
                saldoInicial, cfg.get("valorOperacao").toString(), t.get("perdaMaximaPorDia").toString()), false)

            var noticias: JSONObject? = null; var ultimaNoticia = 0L; var alertaAvisado = 0L
            val modoNoticias = cfg.optJSONObject("noticias")?.optString("modo", "bloquear") ?: "bloquear"
            var payout = 0.0; var aberto = false; var ultimoPayout = 0L; var ultimoSaldo = 0L

            while (escopo.isActive) {
                try {
                    if (iq == null || !iq!!.conectado) { iq?.fechar(); arm.log("Reconectando à IQ Option…"); iq = Sessao.abrir(arm) }
                    val cli = iq!!
                    val agora = System.currentTimeMillis()
                    val op = JSONObject(estado).optJSONObject("operacao")

                    if (pararPedido && op == null) { avisar("Robô PARADO pelo botão de parada.", true); break }

                    // operação aberta: espera expirar e lê o resultado pelo saldo
                    if (op != null) {
                        val expira = op.getLong("expiraEm")
                        if (agora < expira + 6000) {
                            atualizarFixa("EM OPERAÇÃO • ${op.getString("direcao").uppercase()} ${op.get("valor")} • expira ${java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date(expira))}" + if (pararPedido) " • para depois disso" else "")
                            delay(1000); continue
                        }
                        val (_, saldoDepois) = cli.saldo(conta)
                        val r = nucleo.chamar("aposFechar", estado, saldoDepois.toString(), cfgTxt, agora.toString())
                        estado = r.getJSONObject("estado").toString(); arm.estado = estado
                        avisar(r.getString("msg"), true)
                        runCatching { publicarSaldos(cli) }
                        continue
                    }
                    if (pararPedido) { avisar("Robô PARADO pelo botão de parada.", true); break }

                    if (modoNoticias != "desligado" && agora - ultimaNoticia > 5 * 60_000) {
                        ultimaNoticia = agora
                        try {
                            val n = Noticias.atualizar(nucleo, arm, ativo, cfgTxt); n.remove("itens"); noticias = n
                            val em = n.optLong("alertaEm")
                            if (n.optBoolean("bloquear") && em != alertaAvisado) { alertaAvisado = em; avisar("Entradas pausadas: " + n.optString("motivo"), true) }
                        } catch (e: Exception) { arm.log("Notícias indisponíveis: ${e.message}") }
                    }
                    if (agora - ultimoPayout > (if (aberto) 10 * 60_000 else 60_000)) {
                        val p = cli.payout(ativoId, ativo); payout = p.first; aberto = p.second; ultimoPayout = agora
                        if (!aberto || payout <= 0) arm.log("Payout/abertura de $ativo: ${p.third}")
                    }
                    if (agora - ultimoSaldo > 60_000) { publicarSaldos(cli); ultimoSaldo = agora }

                    val velas = cli.velas(ativoId, tamanho, 300)
                    val sessao = cli.velas(ativoId, 300, 300)
                    val mercado = "{velas:$velas,sessao:$sessao,payout:$payout,aberto:$aberto,noticias:${noticias ?: "null"}}"
                    val r = nucleo.chamar("ciclo", estado, mercado, cfgTxt, (cli.agoraServidorSeg() * 1000).toString())
                    estado = r.getJSONObject("estado").toString()
                    val acoes = r.getJSONArray("acoes")
                    for (i in 0 until acoes.length()) {
                        val a = acoes.getJSONObject(i)
                        try {
                            val (bid, saldoAntes) = cli.saldo(conta)
                            if (bid != balanceId) throw RuntimeException("A conta mudou; reinicie o robô.")
                            val expira = nucleo.valor("Nucleo.expiracaoTurbo(${cli.agoraServidorSeg()},${a.getInt("expiracaoMin")})").toDouble().toLong()
                            val id = cli.abrirTurbo(ativoId, a.getString("direcao"), a.getDouble("valor"), expira, balanceId)
                            val info = JSONObject().put("id", id).put("expiraSeg", expira).put("saldoAntes", saldoAntes)
                                .put("preco", JSONObject(estado).optDouble("preco", 0.0))
                            val c = nucleo.chamar("aposAbrir", estado, info.toString(), System.currentTimeMillis().toString())
                            estado = c.getJSONObject("estado").toString()
                            avisar(c.getString("msg"), true)
                        } catch (e: Exception) {
                            estado = nucleo.chamar("aberturaFalhou", estado).getJSONObject("estado").toString()
                            throw e
                        }
                    }
                    arm.estado = estado; Painel.erro = ""; Painel.atualizadoEm = System.currentTimeMillis()
                    val e = JSONObject(estado)
                    atualizarFixa("${if (conta == "real") "REAL" else "TREINO"} • $ativo ${e.optDouble("preco")} • payout ${(payout * 100).toInt()}% • ${e.optString("ultimoMotivo")}")
                    delay(cfg.optLong("intervaloChecagemSeg", 3).coerceIn(2, 60) * 1000)
                } catch (e: IqOption.SessaoInvalida) {
                    throw e
                } catch (e: Exception) {
                    arm.estado = estado
                    Painel.erro = e.message ?: e.toString(); arm.log("Erro: ${Painel.erro}")
                    atualizarFixa("Erro, tentando de novo: ${Painel.erro}")
                    if (iq?.conectado != true) { iq?.fechar(); iq = null }
                    delay(10000)
                }
            }
        } catch (e: Exception) {
            Painel.erro = e.message ?: e.toString(); avisar("Robô parou: ${Painel.erro}", true)
        } finally {
            iq?.fechar(); arm.ligado = false; Painel.rodando = false; encerrar()
        }
    }

    /** Guarda os saldos para a tela mostrar sem abrir outra conexão. */
    private suspend fun publicarSaldos(cli: IqOption) {
        val s = cli.saldos(); val out = JSONObject()
        for (i in 0 until s.length()) {
            val b = s.getJSONObject(i)
            when (b.optInt("type")) {
                1 -> out.put("real", b.getDouble("amount")).put("moeda", b.optString("currency"))
                4 -> out.put("treino", b.getDouble("amount"))
            }
        }
        Painel.saldos = out.put("em", System.currentTimeMillis()).toString()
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
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "PARAR", parar).build()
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
