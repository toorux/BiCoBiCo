package ink.tooru.bicobico.content

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.data.*
import kotlinx.coroutines.launch

@Composable
internal fun AccountSettings(account: Account, login: () -> Unit) {
    val accounts = account.accounts
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Pair<Long,String>?>(null) }
    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try { action() }
            catch (e: Exception) { notice = e.readable() }
            finally { busy = false; confirm = null }
        }
    }
    fun select(purpose: Purpose, id: Long?) {
        runAction {
            try { account.assign(purpose,id) }
            catch (_: SignedOut) { login() }
        }
    }
    @Composable fun destructive(id: Long, label: String, action: suspend () -> Unit) {
        val key = id to label
        if (confirm == key) {
            Action("取消") { confirm = null }
            Action("确认$label",true) { runAction(action) }
        } else Action(label) { confirm = key }
    }

    Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("账号与用途",Modifier.weight(1f),color = secondary,fontSize = 16.sp)
        if (account.canClear) destructive(0,"清除本机账号") { account.clearBroken() }
        else Action("添加或重新登录",true) { if (!busy) login() }
    }
    (notice ?: account.problem)?.let { Text(it,color = secondary,fontSize = 15.sp) }
    if (busy) Text("正在处理…",color = secondary,fontSize = 15.sp)
    Column(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(22.dp)).padding(18.dp,10.dp)) {
        Setting("移动端推荐",account.mobileFeed,available = account.supportsMobile,
            hint = "使用推荐账号的移动授权获取首页推荐，无授权时使用网页推荐。",
            change = account::enableMobileFeed)
        Spacer(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(primary.copy(.07f)))
        Setting("移动端弹幕身份",account.mobileDm,available = account.supportsMobile,
            hint = "读取移动端弹幕时使用视频账号的移动授权，关闭后以游客身份读取。",
            change = account::enableMobileDm)
        if (!account.supportsMobile) SettingHint(ink.tooru.bicobico.data.LOGIN_UNAVAILABLE)
    }
    if (accounts.users.isEmpty()) return
    Column(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(22.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (purpose in Purpose.entries) {
            val selected = accounts.choices[purpose]
            val current = accounts.users[accounts.id(purpose)]
            Text(purpose.title + " · " + (current?.profile?.name ?: if (purpose == Purpose.MAIN && selected == null) "未设置" else "匿名"),color = primary,fontSize = 17.sp)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (purpose != Purpose.MAIN) Action("跟随主账号",selected == null) {
                    select(purpose,null)
                }
                Action("匿名",selected == 0L) {
                    select(purpose,0)
                }
                for ((id,item) in accounts.users) {
                    val suffix = if (account.needsWebLogin(id)) " · 重新登录" else ""
                    Action(item.profile.name.take(10) + " · " + id.toString().takeLast(4) + suffix,selected == id) {
                        select(purpose,id)
                    }
                }
            }
        }
        Text("切换用途会结束当前播放。历史账号决定本机进度。匿名不上传心跳。",color = secondary,fontSize = 14.sp)
    }

    for ((id,item) in accounts.users) {
        Column(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(22.dp)).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val web = if (account.needsWebLogin(id)) "网页需登录" else "网页已登录"
            val mobile = when {
                item.mobile == null -> "无移动授权"
                !account.matches(item.mobile) -> "本版本未启用此移动授权"
                item.mobile.refreshPending -> "移动续期待确认，若持续未恢复请重新登录"
                item.mobile.expiresAt <= System.currentTimeMillis() -> "移动授权已过期"
                else -> "已保存移动授权"
            }
            Text("${item.profile.name} · UID $id",color = primary,fontSize = 17.sp,
                maxLines = 1,overflow = TextOverflow.Ellipsis)
            Text("$web · $mobile",color = secondary,fontSize = 14.sp)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (account.needsWebLogin(id)) Action("重新登录") { if (!busy) login() }
                else Action("检查网页登录") {
                    runAction { account.verifyWeb(id); notice = "网页登录有效" }
                }
                if (item.cookies.isNotEmpty()) destructive(id,"退出网页") { account.logout(id,false) }
                if (account.canRevoke(id)) destructive(id,"撤销移动授权") { account.logout(id,true) }
                destructive(id,"本机移除") { account.remove(id) }
            }
        }
    }
    Text("本机移除只删除登录凭据，保留本地观看记录。网页退出不撤销移动授权。未提供撤销入口时，请到官方账号设置管理授权。",
        color = secondary,fontSize = 14.sp)
}
