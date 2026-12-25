package ink.tooru.bicobico.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.net.Uri
import android.window.OnBackInvokedDispatcher
import org.json.JSONObject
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
    fun receive(token: String, message: String) {
        if (result.isCompleted) return
        val event = runCatching { JSONObject(message) }.getOrNull() ?: return incomplete()
        when (event.optString("type")) {
            "success" -> {
                val fields = listOf("geetest_challenge","geetest_validate","geetest_seccode").map {
                    (event.opt(it) as? String)?.takeIf(String::isNotBlank) ?: return incomplete()
                }
                result.complete(Proof(token,fields[0],fields[1],fields[2]))
            }
            "close" -> close()
            "error" -> failed()
            else -> incomplete()
        }
    }
    private fun incomplete() {
        result.completeExceptionally(AuthFailure.create(AuthStage.HUMAN_VERIFY,AuthKind.INCOMPLETE,
            "验证结果不完整，请重新验证"))
    }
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

// The main frame receives a single message port. No credential, phone or native object is exposed.
private const val VERIFY_ORIGIN = "https://verify.bicobico.invalid"
internal fun verificationPage(gt: String, challenge: String, timestamp: Long): String = """
<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{font:20px sans-serif;text-align:center;padding-top:10vh}button{font-size:20px;padding:12px 24px}</style>
</head><body><p id="hint">正在加载安全验证…</p><button id="cancel">取消</button>
<script>
window.addEventListener("message", function start(event) {
  if (event.data !== "verify" || event.ports.length !== 1) return;
  window.removeEventListener("message",start);
  const port = event.ports[0];
  let done = false, config, loaded = false, widget;
  function send(type, data) {
    if (done) return;
    done = true;
    port.postMessage(JSON.stringify({type:type,geetest_challenge:data?.geetest_challenge,
      geetest_validate:data?.geetest_validate,geetest_seccode:data?.geetest_seccode}));
  }
  function failed() { send("error"); }
  document.getElementById("cancel").onclick = () => send("close");
  function startWidget() {
    if (!loaded || !config || widget || done) return;
    try {
      widget = Geetest(config);
      function deliver(closing) {
        if (done) return;
        try {
          const result = widget.getValidate();
          if (closing && !result) send("close");
          else send("success",result);
        } catch (_) { failed(); }
      }
      widget.onSuccess(() => deliver(false))
        .onError(failed)
        .onClose(() => deliver(true));
      widget.onReady(() => {
        document.getElementById("hint").textContent = "请完成安全验证";
        widget.verify();
      });
    } catch (_) { failed(); }
  }
  window.geetest_$timestamp = response => {
    if (!response || response.status !== "success") return failed();
    config = Object.assign({gt:"$gt",challenge:"$challenge",offline:false,new_captcha:true,
      product:"bind",width:"100%",https:true,protocol:"https://"},response.data);
    startWidget();
  };
  function load(url,ready) {
    const script = document.createElement("script");
    script.onerror = failed;
    script.onload = ready;
    script.src = url;
    document.head.appendChild(script);
  }
  load("https://static.geetest.com/static/js/fullpage.0.0.0.js",() => {loaded = true; startWidget();});
  load("https://api.geetest.com/gettype.php?gt=$gt&callback=geetest_$timestamp",null);
});
</script></body></html>
""".trimIndent()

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
    private var receiver: WebMessagePort? = null
    private val attempt by lazy { pending?.takeIf { it.id == intent.getStringExtra("attempt") } }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTaskDescription(android.app.ActivityManager.TaskDescription.Builder().setLabel(title.toString()).build())
        val request = attempt ?: return finish()
        val data = request.data
        if (!listOf(data.gt,data.challenge).all { it.matches(Regex("[a-zA-Z0-9_-]{8,128}")) }) { request.verification.failed(); return finish() }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val web = WebView(this)
        view = web
        setContentView(web)
        request.result.invokeOnCompletion { runOnUiThread { if (!isFinishing) finish() } }
        web.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,false)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            request.verification.close()
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) =
                r.isForMainFrame || r.url.scheme != "https"

            override fun onPageFinished(v: WebView, url: String) {
                if (v !== view || receiver != null || request.result.isCompleted ||
                    url.trimEnd('/') != VERIFY_ORIGIN) return
                val ports = v.createWebMessageChannel()
                receiver = ports[0]
                ports[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(port: WebMessagePort, message: WebMessage) {
                        if (receiver !== ports[0] || pending !== request || request.result.isCompleted) return
                        val payload = message.data.orEmpty()
                        val event = runCatching { JSONObject(payload).optString("type") }.getOrNull()
                        android.util.Log.d("SmsVerification",when (event) {
                            "success" -> "widget success"
                            "close" -> "widget closed"
                            else -> "widget error"
                        })
                        request.verification.receive(data.token,payload)
                    }
                })
                v.postWebMessage(WebMessage("verify",arrayOf(ports[1])),Uri.parse(VERIFY_ORIGIN))
            }
        }
        web.loadDataWithBaseURL("$VERIFY_ORIGIN/",verificationPage(data.gt,data.challenge,System.currentTimeMillis()),
            "text/html","UTF-8",null)
    }
    override fun onDestroy() {
        receiver?.close()
        receiver = null
        view?.destroy()
        view = null
        if (!isChangingConfigurations && attempt?.result?.isCompleted == false) attempt?.verification?.failed()
        super.onDestroy()
    }
}
