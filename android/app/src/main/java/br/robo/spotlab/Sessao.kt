package br.robo.spotlab

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Abre a conexão com a IQ Option usando a sessão salva; se expirou, entra de novo com o e-mail e a senha. */
object Sessao {
    suspend fun abrir(arm: Armazem): IqOption {
        val ssid = arm.ssid ?: throw RuntimeException("Entre com a sua conta IQ Option em Ajustes.")
        val iq = IqOption(ssid)
        try { iq.conectar(); return iq } catch (e: IqOption.SessaoInvalida) { iq.fechar() }
        val email = arm.email; val senha = arm.senha
        if (email.isNullOrBlank() || senha.isNullOrBlank()) throw IqOption.SessaoInvalida()
        val (estado, valor) = withContext(Dispatchers.IO) { IqOption.entrar(email, senha) }
        if (estado != "ok") throw RuntimeException("A IQ Option pediu código de verificação. Entre de novo em Ajustes.")
        arm.salvarSsid(valor)
        val novo = IqOption(valor); novo.conectar(); return novo
    }
}
