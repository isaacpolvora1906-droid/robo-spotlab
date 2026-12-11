package br.robo.spotlab

import android.content.Context
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** Roda o núcleo do Spot Lab (assets/nucleo.js) num motor JavaScript isolado. */
class Nucleo private constructor(private val ctx: Context) {
    companion object {
        @Volatile private var unico: Nucleo? = null
        /** O Android só deixa um motor JavaScript por app: tela e robô usam o mesmo. */
        fun de(ctx: Context): Nucleo = unico ?: synchronized(this) { unico ?: Nucleo(ctx.applicationContext).also { unico = it } }
    }

    private var sandbox: JavaScriptSandbox? = null
    private var isolate: JavaScriptIsolate? = null
    private val trava = Mutex()

    suspend fun abrir() = trava.withLock {
        if (isolate != null) return@withLock
        if (!JavaScriptSandbox.isSupported())
            throw RuntimeException("Atualize o Android System WebView pela Play Store para rodar o robô.")
        val sb = JavaScriptSandbox.createConnectedInstanceAsync(ctx).await()
        val iso = sb.createIsolate()
        iso.evaluateJavaScriptAsync(ctx.assets.open("nucleo.js").bufferedReader().readText() + "\n'ok'").await()
        sandbox = sb; isolate = iso
    }

    /** Só para recuperar de erro; com uso normal o motor fica aberto enquanto o app existir. */
    fun fechar() { runCatching { isolate?.close() }; runCatching { sandbox?.close() }; isolate = null; sandbox = null }

    /** Chama Nucleo.<funcao>(...args) com argumentos já em JSON e devolve o resultado como JSONObject. */
    suspend fun chamar(funcao: String, vararg argsJson: String): JSONObject {
        abrir()
        val codigo = "JSON.stringify(Nucleo.$funcao(${argsJson.joinToString(",")}))"
        return try {
            JSONObject(isolate!!.evaluateJavaScriptAsync(codigo).await())
        } catch (e: Exception) {
            fechar() // motor travou ou caiu: recria na próxima chamada
            throw RuntimeException("Núcleo: ${e.message}")
        }
    }

    suspend fun valor(codigo: String): String { abrir(); return isolate!!.evaluateJavaScriptAsync(codigo).await() }
}
