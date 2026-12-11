package br.robo.spotlab

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Religa o robô depois que o celular reinicia, se ele estava ligado. */
class AoLigar : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!Armazem(ctx).ligado) return
        runCatching { ctx.startForegroundService(Intent(ctx, RoboService::class.java)) }
            .onFailure { Armazem(ctx).log("Não consegui religar após reiniciar: ${it.message}. Abra o app e ligue de novo.") }
    }
}
