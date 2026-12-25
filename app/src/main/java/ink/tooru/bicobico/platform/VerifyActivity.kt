package ink.tooru.bicobico.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.*
import android.view.WindowManager
import ink.tooru.bicobico.data.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

// Only retry the widget after an explicit action. No passport request is made here.
internal suspend fun verifyWithRetry(open: suspend () -> Proof, retry: suspend () -> Boolean): Proof {
    try { return open() }
    catch (e: AuthFailure) {
        if (e.stage != AuthStage.HUMAN_VERIFY || e.kind != AuthKind.SERVICE || !retry()) throw e
    }
    return open()
}

internal class Verification {
    val result = CompletableDeferred<Proof?>()
    fun close() { result.complete(null) }
    fun failed() {
        result.completeExceptionally(AuthFailure.create(AuthStage.HUMAN_VERIFY,AuthKind.SERVICE,
            "验证加载失败，请重新验证"))
    }
    suspend fun await(timeout: Long = 120000): Proof {
        val completed = withTimeoutOrNull(timeout) { Result.success(result.await()) }
            ?: throw AuthFailure.create(AuthStage.HUMAN_VERIFY,AuthKind.TIMEOUT,"验证超时，请重新验证")
        return completed.getOrNull() ?: throw AuthFailure.create(
            AuthStage.HUMAN_VERIFY,AuthKind.STATE,"已取消验证，可重新获取验证码")
    }
}

/** The challenge runs in an isolated page with no login cookies, phone number or JS bridge. */
internal class VerifyActivity : Activity() {
    companion object {
        private class Attempt(val data: Challenge, val id: String = java.util.UUID.randomUUID().toString()) {
            val verification = Verification()
            val result get() = verification.result
        }
        private var pending: Attempt? = null
        suspend fun verify(context: Context, data: Challenge): Proof {
            val request = Attempt(data)
            pending = request
            try {
                context.startActivity(Intent(context, VerifyActivity::class.java).putExtra("attempt",request.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return request.verification.await()
            } finally {
                if (pending === request) pending = null
                request.result.cancel()
            }
        }
    }

    private var view: WebView? = null
    private val attempt by lazy { pending?.takeIf { it.id == intent.getStringExtra("attempt") } }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTaskDescription(android.app.ActivityManager.TaskDescription.Builder().setLabel(title.toString()).build())
        val request = attempt ?: return finish()
        val data = request.data
        if (!listOf(data.gt,data.challenge).all { it.matches(Regex("[a-zA-Z0-9_-]{8,128}")) }) return finish()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val web = WebView(this)
        view = web
        setContentView(web)
        request.result.invokeOnCompletion { runOnUiThread { if (!isFinishing) finish() } }
        web.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = true
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val url = r.url
                if (r.isForMainFrame && url.scheme == "bicobico" && url.host == "proof") {
                    val fields = listOf("challenge","validate","seccode").map { url.getQueryParameter(it).orEmpty() }
                    if (fields.all { it.length in 1..512 })
                        request.result.complete(Proof(data.token, fields[0], fields[1], fields[2]))
                    finish()
                }
                if (r.isForMainFrame && url.scheme == "bicobico") {
                    when (url.host) {
                        "close" -> request.verification.close()
                        "error" -> request.verification.failed()
                    }
                }
                return r.isForMainFrame || url.scheme != "https"
            }
        }
        web.loadDataWithBaseURL("https://verify.bicobico.invalid/", """
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>body{font:22px sans-serif;text-align:center;padding-top:10vh}button{font-size:20px;margin:20px;padding:14px 28px;border:0;border-radius:32px}</style>
            <p id="hint">正在加载安全验证…</p><div id="gt"></div>
            <button onclick="location.href='bicobico://close'">取消</button>
            <script>function failed(){location.href='bicobico://error'} window.onerror=failed;</script>
            <script src="https://static.geetest.com/static/tools/gt.js" onerror="failed()"></script>
            <script>
            initGeetest({gt:"${data.gt}",challenge:"${data.challenge}",offline:false,new_captcha:true,
              product:"embed",https:true,lang:"zh-cn"}, function(cap){
              cap.appendTo('#gt').onReady(function(){document.getElementById('hint').innerText="请完成安全验证"})
                .onError(failed).onClose(function(){location.href="bicobico://close"})
                .onSuccess(function(){var p=cap.getValidate(); if(p)location.href="bicobico://proof?challenge="+
                encodeURIComponent(p.geetest_challenge)+"&validate="+encodeURIComponent(p.geetest_validate)+
                "&seccode="+encodeURIComponent(p.geetest_seccode)});
            });
            </script>""", "text/html", "UTF-8", null)
    }
    override fun onDestroy() {
        if (!isChangingConfigurations) attempt?.verification?.close()
        view?.destroy()
        super.onDestroy()
    }
}
