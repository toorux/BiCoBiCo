package ink.tooru.bicobico.content

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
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
internal fun AccountSettings(account: Account, switch: () -> Unit, login: () -> Unit) {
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
    @Composable fun destructive(id: Long, label: String, action: suspend () -> Unit) {
        val key = id to label
        if (confirm == key) {
            Action("取消") { confirm = null }
            Action("确认$label",true) { runAction(action) }
        } else Action(label) { confirm = key }
    }

    Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("账号管理",Modifier.weight(1f),color = secondary,fontSize = 16.sp)
        if (accounts.users.isNotEmpty()) Action("账号切换") { if (!busy) switch() }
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

@Composable
internal fun AccountSwitcher(account: Account, close: () -> Unit, login: () -> Unit) {
    val accounts = account.accounts
    var draft by remember(accounts.choices,accounts.users.keys) { mutableStateOf(AccountSelection(accounts)) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    @Composable fun option(purpose: Purpose, id: Long, label: String) {
        val selected = draft.ids[purpose] == id
        Action(label,selected,!busy,modifier = if (draft.quick) Modifier.fillMaxWidth() else Modifier) {
            draft = draft.select(purpose,id)
            error = null
        }
    }
    @Composable fun options(purpose: Purpose) {
        option(purpose,0,"匿名")
        for ((id,item) in accounts.users) {
            val name = item.profile.name
            val label = if (accounts.users.values.count { it.profile.name == name } > 1) "$name · $id" else name
            option(purpose,id,label + if (account.needsWebLogin(id)) " · 重新登录" else "")
        }
    }
    Box(Modifier.fillMaxSize().padding(24.dp),contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(24.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("账号切换",Modifier.weight(1f),color = primary,fontSize = 21.sp)
                Action(if (draft.quick) "详细" else "快速",enabled = !busy) { draft = draft.copy(quick = !draft.quick) }
                Action("添加账号",enabled = !busy) { login() }
            }
            Column(Modifier.weight(1f,fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (draft.quick) options(Purpose.MAIN)
                else for (purpose in Purpose.entries) {
                    Text(purpose.title,color = secondary,fontSize = 16.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        options(purpose)
                    }
                }
            }
            error?.let { Text(it,color = pink,fontSize = 15.sp) }
            Row(Modifier.align(Alignment.End),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("取消",enabled = !busy) { close() }
                Action("确定",true,!busy) {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            try {
                                account.assign(draft)
                                close()
                            } catch (_: SignedOut) { login() }
                            catch (e: Exception) { error = e.readable() }
                            finally { busy = false }
                        }
                    }
                }
            }
        }
    }
}
