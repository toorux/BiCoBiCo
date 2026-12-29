package ink.tooru.bicobico.content

import androidx.compose.foundation.background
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
internal fun AccountSettings(account: Account, switch: () -> Unit) {
    val accounts = account.accounts
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var selected by remember(accounts.users.keys) { mutableStateOf(emptySet<Long>()) }
    var confirming by remember(accounts.users.keys) { mutableStateOf(false) }
    fun close() {
        picking = false
        confirming = false
        selected = emptySet()
    }
    fun submit(localOnly: Boolean) {
        if (busy) return
        busy = true
        notice = null
        val ids = selected
        scope.launch {
            try {
                if (account.canClear) account.clearBroken()
                else {
                    val failed = account.logoutAccounts(ids,localOnly)
                    if (failed.isNotEmpty()) notice = failed.joinToString("、") { accounts.users.getValue(it).profile.name } + " 退出登录失败"
                    if (failed.size == ids.size) return@launch
                }
                close()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { notice = e.readable() }
            finally { busy = false }
        }
    }
    Text("账号",color = secondary,fontSize = 16.sp)
    if (!picking && !confirming) {
        Row(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(22.dp)).padding(18.dp,10.dp),
            verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val user = account.user
            if (user != null) Avatar(user.face,user.name)
            Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(user?.name ?: "未登录",color = primary,fontSize = 17.sp,
                    maxLines = 1,overflow = TextOverflow.Ellipsis)
                if (user != null) Text("UID ${user.id}",color = secondary,fontSize = 13.sp)
            }
            if (account.canClear) Action("清除本机账号") { confirming = true }
            else {
                Action("切换账号") { switch() }
                if (accounts.users.isNotEmpty()) Action("退出登录") { picking = true; notice = null }
            }
        }
    } else {
        Column(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(22.dp)).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val title = when {
                account.canClear -> "确认清除本机账号？"
                confirming -> "确认退出登录？"
                else -> "选择要退出的账号"
            }
            Text(title,color = primary,fontSize = 18.sp)
            for ((id,item) in accounts.users) {
                val label = "${item.profile.name} · UID $id"
                if (!confirming) Action(label,id in selected,!busy) {
                    selected = if (id in selected) selected - id else selected + id
                } else if (id in selected) Text(label,color = primary,fontSize = 16.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action("取消",enabled = !busy) { close(); notice = null }
                if (!confirming) Action("确定",true,selected.isNotEmpty()) { confirming = true }
                else {
                    if (!account.canClear) Action("仅在本机退出",enabled = !busy) { submit(true) }
                    Action("确认",true,!busy) { submit(false) }
                }
            }
        }
    }
    (notice ?: account.problem)?.let { Text(it,color = secondary,fontSize = 15.sp) }
}

@Composable
internal fun QuickAccountMenu(account: Account, dismiss: () -> Unit, login: () -> Unit) {
    val accounts = account.accounts
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun select(id: Long) {
        if (busy) return
        if (id == accounts.activeId && !account.needsWebLogin(id)) return dismiss()
        busy = true
        error = null
        scope.launch {
            try {
                account.switchTo(id)
                dismiss()
            } catch (_: SignedOut) {
                dismiss()
                login()
            } catch (e: Exception) {
                error = e.readable()
            } finally { busy = false }
        }
    }
    PanelMenu({ if (!busy) dismiss() }) {
        Column(Modifier.width(258.dp).heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            Text(if (busy) "正在切换…" else "切换账号",Modifier.padding(14.dp,8.dp),color = secondary,fontSize = 15.sp)
            for ((id,item) in accounts.users) {
                val active = id == accounts.activeId
                Row(Modifier.fillMaxWidth().choiceTarget(active,RoundedCornerShape(14.dp)) { select(id) }
                    .padding(14.dp,9.dp),verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.profile.name,color = if (active) pink else primary,fontSize = 17.sp,
                            maxLines = 1,overflow = TextOverflow.Ellipsis)
                        Text("UID $id" + if (account.needsWebLogin(id)) " · 重新登录" else "",
                            color = secondary,fontSize = 13.sp)
                    }
                    if (active) Text("✓",color = pink,fontSize = 18.sp)
                }
            }
            if (accounts.users.isNotEmpty()) Choice("匿名",accounts.activeId == 0L) { select(0L) }
            Choice("添加账号",false) { if (!busy) { dismiss(); login() } }
            error?.let { Text(it,Modifier.padding(14.dp,8.dp),color = pink,fontSize = 15.sp) }
        }
    }
}

@Composable
internal fun AccountSwitcher(account: Account, close: () -> Unit, login: () -> Unit) {
    val accounts = account.accounts
    var selectedId by remember(accounts.activeId,accounts.users.keys) { mutableStateOf(accounts.activeId) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    @Composable fun option(id: Long, label: String) {
        Action(label,selectedId == id,!busy,modifier = Modifier.fillMaxWidth()) {
            selectedId = id
            error = null
        }
    }
    Box(Modifier.fillMaxSize().padding(24.dp),contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(24.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("账号切换",Modifier.weight(1f),color = primary,fontSize = 21.sp)
                Action("添加账号",enabled = !busy) { login() }
            }
            Column(Modifier.weight(1f,fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                option(0,"匿名")
                for ((id,item) in accounts.users) {
                    val name = item.profile.name
                    val label = if (accounts.users.values.count { it.profile.name == name } > 1) "$name · $id" else name
                    option(id,label + if (account.needsWebLogin(id)) " · 重新登录" else "")
                    if (account.needsLoginUpgrade(id)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("登录方式已升级",Modifier.weight(1f),color = loginUpgradeColor,fontSize = 15.sp)
                            Action("重新登录",enabled = !busy) { login() }
                        }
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
                                account.switchTo(selectedId)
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
