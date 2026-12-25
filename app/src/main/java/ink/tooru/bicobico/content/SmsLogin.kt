package ink.tooru.bicobico.content

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import ink.tooru.bicobico.data.Account
import ink.tooru.bicobico.data.AuthFailure
import ink.tooru.bicobico.data.AuthStage
import ink.tooru.bicobico.data.AuthKind
import ink.tooru.bicobico.data.smsWaitHint
import ink.tooru.bicobico.data.SmsTicket
import ink.tooru.bicobico.data.DialPrefix
import ink.tooru.bicobico.data.dialPrefixes
import ink.tooru.bicobico.platform.VerifyActivity
import ink.tooru.bicobico.platform.verifyWithRetry
import kotlinx.coroutines.*

@Composable
internal fun SmsLogin(account: Account, cancel: () -> Unit) {
    val context = LocalContext.current
    val prefixes = remember(context) { dialPrefixes { context.assets.open("dial-prefixes.txt") } }
    var prefix by remember { mutableStateOf(prefixes.first()) }
    var picking by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var ticket by remember { mutableStateOf<SmsTicket?>(null) }
    var remaining by remember { mutableIntStateOf(account.smsWaitSeconds()) }
    var submitWait by remember { mutableIntStateOf(account.smsSubmitWaitSeconds()) }
    var limitedStage by remember { mutableStateOf<AuthStage?>(null) }
    var retryVerification by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    DisposableEffect(account) { onDispose { account.cancelSms() } }
    fun updateWait() {
        remaining = account.smsWaitSeconds()
        submitWait = account.smsSubmitWaitSeconds()
    }
    LaunchedEffect(busy) {
        while (!busy && remaining > 0) {
            delay(1000)
            updateWait()
        }
    }
    fun reset() {
        account.cancelSms()
        ticket = null
        code = ""
        message = ""
        limitedStage = null
    }
    LaunchedEffect(ticket,busy) {
        val current = ticket ?: return@LaunchedEffect
        if (busy) return@LaunchedEffect
        while (account.validSms(current)) delay(500)
        if (ticket === current && !busy) {
            reset()
            message = "短信验证码已过期，请重新获取"
        }
    }
    fun submit(stage: AuthStage, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        limitedStage = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = AuthFailure.wrap(stage,e)
                limitedStage = failure.stage.takeIf { failure.kind == AuthKind.RATE_LIMIT }
                message = failure.message.orEmpty()
                if (ticket?.let(account::validSms) == false) { ticket = null; code = "" }
            }
            finally { updateWait(); busy = false }
        }
    }
    Column(Modifier.width(560.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
        if (picking) {
            PrefixList(prefixes,prefix) {
                if (it != prefix) { prefix = it; phone = ""; reset() }
                picking = false
            }
            return@Column
        }
        val number = prefix.number(phone)
        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Action("+${prefix.cid} ▾",enabled = !busy) { picking = true }
            TextField(value = phone, onValueChange = {
                if (it != phone && it.length <= 24) { phone = it; reset() }
            }, modifier = Modifier.weight(1f), enabled = !busy,
                placeholder = { Text("${prefix.name}手机号") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextField(value = code, onValueChange = { code = it.filter { c -> c in '0'..'9' }.take(8) },
                modifier = Modifier.weight(1f), enabled = !busy, placeholder = { Text("短信验证码") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            Action(if (remaining > 0) "${remaining} 秒后重发" else "获取验证码",
                enabled = !busy && remaining == 0 && number != null) {
                submit(AuthStage.SEND_SMS) {
                    message = "正在申请验证码…"
                    ticket = account.requestSms(requireNotNull(number)) { challenge ->
                        verifyWithRetry(open = {
                            message = "请完成安全验证"
                            VerifyActivity.verify(context,challenge)
                        },retry = {
                            message = "验证加载失败，可重试当前验证"
                            val choice = CompletableDeferred<Boolean>()
                            retryVerification = choice
                            try { withTimeoutOrNull(30_000) { choice.await() } == true }
                            finally { retryVerification = null }
                        }).also { message = "正在提交验证…" }
                    }
                    code = ""
                    message = "验证码已发送，请在本机输入"
                }
            }
        }
        val status = when {
            phone.isNotEmpty() && number == null -> "请填写${prefix.name}的有效手机号，无需输入区号"
            busy -> message
            else -> smsWaitHint(limitedStage,remaining,submitWait,ticket != null) ?: message
        }
        if (status.isNotBlank()) Text(status, color = secondary, fontSize = 17.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Action("取消", onClick = cancel)
            retryVerification?.let { choice -> Action("重新验证") { choice.complete(true) } }
            Action(if (submitWait > 0) "$submitWait 秒后登录" else "登录", true,
                submitWait == 0 && account.canSubmitSms(ticket,code,busy)) {
                ticket?.let { current -> submit(AuthStage.LOGIN_RESPONSE) {
                    try { account.login(current,code) }
                    finally { if (current.submitted || !account.validSms(current)) { ticket = null; code = "" } }
                } }
            }
        }
    }
}

@Composable
private fun ColumnScope.PrefixList(prefixes: List<DialPrefix>, current: DialPrefix, choose: (DialPrefix) -> Unit) {
    var search by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextField(search,{ search = it },Modifier.weight(1f),placeholder = { Text("搜索国家、地区或区号") })
        Action("返回") { choose(current) }
    }
    val query = search.trim().removePrefix("+")
    val matches = prefixes.filter { query in it.name || it.cid.startsWith(query) }
    if (matches.isEmpty()) Text("没有匹配的区号",color = secondary,fontSize = 16.sp)
    LazyColumn(Modifier.fillMaxWidth().weight(1f),verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(matches) { item ->
            Action("${item.name}  +${item.cid}",item == current) { choose(item) }
        }
    }
}
