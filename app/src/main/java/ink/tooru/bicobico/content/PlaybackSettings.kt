package ink.tooru.bicobico.content

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.clip
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.tooltip
import com.pico.spatial.ui.graphics.TooltipDirection
import kotlinx.coroutines.delay
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import ink.tooru.bicobico.player.StereoTuning
import ink.tooru.bicobico.data.Stream
import ink.tooru.bicobico.player.Mirror
import ink.tooru.bicobico.player.cdnTargets
import ink.tooru.bicobico.player.CdnSample
import ink.tooru.bicobico.player.fastest
import ink.tooru.bicobico.player.measureLines
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ink.tooru.bicobico.player.CDN_AUTO
import ink.tooru.bicobico.player.CDN_ORIGINAL
import ink.tooru.bicobico.player.cdnHost
import ink.tooru.bicobico.player.cdnLabel
import ink.tooru.bicobico.player.testCdn
import ink.tooru.bicobico.player.Playback
import ink.tooru.bicobico.player.AudioMode
import ink.tooru.bicobico.data.AudioQuality
import ink.tooru.bicobico.data.audioOptions
import ink.tooru.bicobico.data.audioSelection
import ink.tooru.bicobico.data.audioStatus
import ink.tooru.bicobico.player.AudioBalance
import ink.tooru.bicobico.player.SoundPreset
import ink.tooru.bicobico.player.PictureRatio
import ink.tooru.bicobico.player.PictureFit
import ink.tooru.bicobico.player.SkipPolicy
import ink.tooru.bicobico.player.SkipMode
import ink.tooru.bicobico.player.TimelineOptions
import ink.tooru.bicobico.player.TopBarMode
import ink.tooru.bicobico.data.CommunitySource
import ink.tooru.bicobico.data.MarkKind
import ink.tooru.bicobico.data.sourceEndpoint
import com.pico.spatial.ui.design.menu.Menu

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.PicoTheme
import kotlin.math.roundToInt

internal const val STEREO_TEST_HINT = "测试功能，如有不适请关闭。"

@Composable
internal fun Group(title: String,hint: String? = null,content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(),verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotEmpty()) SettingLabel(title,hint,heading = true)
        Column(Modifier.fillMaxWidth().background(Color.White.copy(if (primary.red > .5f) .08f else .24f),
            RoundedCornerShape(19.dp)).padding(horizontal = 12.dp,vertical = 5.dp),content = content)
    }
}

@Composable
private fun Separator() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(primary.copy(.065f)))

@Composable
internal fun SettingHint(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Text(text,modifier,color = primary.copy(alpha = .52f),fontSize = 13.sp,lineHeight = 19.sp,
        maxLines = maxLines,overflow = TextOverflow.Ellipsis)
}

// Only the label and its hint mark own the hover target. The control remains independent.
@Composable
internal fun SettingLabel(name: String, hint: String?, modifier: Modifier = Modifier, heading: Boolean = false,
                          hintMark: String = "?") {
    val color = if (heading) secondary else primary
    val size = if (heading) 15.sp else 16.sp
    if (hint.isNullOrBlank()) {
        Text(name,modifier,color = color,fontSize = size)
        return
    }
    Row(modifier.heightIn(min = 38.dp)
        .tooltip(text = name,description = hint,direction = TooltipDirection.Left)
        .semantics(mergeDescendants = true) { stateDescription = hint },
        verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(name,Modifier.weight(1f,fill = false),fontSize = size,color = color)
        Box(Modifier.size(16.dp).border(1.dp,secondary.copy(alpha = .65f),CircleShape)
            .clearAndSetSemantics {},contentAlignment = Alignment.Center) {
            Text(hintMark,color = secondary,fontSize = 12.sp,lineHeight = 14.sp,fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun Setting(name: String,enabled: Boolean,available: Boolean = true,hint: String? = null,change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 49.dp).then(if (available) Modifier.target { change(!enabled) } else Modifier).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SettingLabel(name,hint,Modifier.weight(1f))
        Switch(checked = enabled,enabled = available,onCheckedChange = change,modifier = Modifier.size(48.dp,40.dp))
    }
}

@Composable
internal fun OptionGrid(labels: List<String>,current: Int,columns: Int,group: String = "",choose: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().background(primary.copy(.06f),RoundedCornerShape(16.dp)).padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        labels.indices.chunked(columns).forEach { indices ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                indices.forEach { i ->
                    val active = i == current
                    val shape = RoundedCornerShape(13.dp)
                    Box(Modifier.weight(1f).height(40.dp)
                        .semantics {
                            selected = active
                            if (group.isNotEmpty()) contentDescription = "$group ${labels[i]} 档"
                        }.choiceTarget(active,shape) { choose(i) },contentAlignment = Alignment.Center) {
                        Text(labels[i],color = if (active) primary else secondary,fontSize = 15.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                    }
                }
                repeat(columns-indices.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
internal fun <T> DropdownSetting(name: String, current: T, options: List<T>, label: (T) -> String,
                                 hint: String? = null, hintMark: String = "?", change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(50.dp).padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SettingLabel(name,hint,Modifier.weight(1f),hintMark = hintMark)
        Box {
            Row(Modifier.height(38.dp).widthIn(min = 94.dp,max = 152.dp)
                .background(primary.copy(.065f),RoundedCornerShape(11.dp))
                .semantics { contentDescription = "选择$name" }
                .target(RoundedCornerShape(11.dp)) { expanded = true }.padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp,Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                Text(label(current),Modifier.weight(1f,fill = false),fontSize = 15.sp,color = primary,
                    maxLines = 1,overflow = TextOverflow.Ellipsis)
                DropdownArrow(expanded)
            }
            if (expanded) PlayerPopup {
                Menu(modifier = Modifier.menuSurface(), positionProvider = if (LocalPlayerBar.current) toolbarMenuPosition() else panelMenuPosition(),
                    onDismissRequest = { expanded = false }) {
                    Column(Modifier.width(158.dp).heightIn(max = 308.dp).verticalScroll(rememberScrollState())) {
                        options.forEach { option ->
                            Choice(label(option),current == option,compact = LocalPlayerBar.current) {
                                expanded = false
                                change(option)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun toolbarMenuPosition(): PopupPositionProvider {
    val gap = with(LocalDensity.current) { 42.dp.roundToPx() }
    return remember(gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                IntOffset(anchorBounds.right + gap,anchorBounds.bottom - popupContentSize.height)
        }
    }
}

@Composable
private fun ModeSetting(name: String, hint: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp),verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingLabel(name,hint,Modifier.padding(start = 4.dp))
        content()
    }
}

@Composable
internal fun StereoDanmakuSetting(opts: PlaybackOptions) {
    ModeSetting("转 3D 时的弹幕") {
        StereoDanmakuSelector(opts,compact = false)
    }
}

@Composable
internal fun StereoDanmakuSelector(opts: PlaybackOptions, compact: Boolean) {
    val labels = StereoDanmaku.entries.map {
        if (!compact) it.label else when (it) {
            StereoDanmaku.KEEP -> "原样"
            StereoDanmaku.DIM -> "减淡"
            StereoDanmaku.HIDE -> "隐藏"
        }
    }
    OptionGrid(labels,opts.stereoDanmaku.ordinal,3,"转 3D 时的弹幕") {
        opts.stereoDanmaku = StereoDanmaku.entries[it]
    }
}

@Composable
internal fun SliderSetting(name: String,value: Float,range: ClosedFloatingPointRange<Float>,
                          label: String = "${(value*100).roundToInt()}%",nameWidth: Dp = 46.dp,
                          labelWidth: Dp = 48.dp,hint: String? = null,default: Float,
                          defaultLabel: String = "${(default*100).roundToInt()}%",change: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().height(50.dp),verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingLabel(name,hint,Modifier.width(nameWidth))
        SettingsSlider(name,value,range,label,Modifier.weight(1f).height(38.dp),default,change)
        SliderReading(name,label,value,default,defaultLabel,Modifier.width(labelWidth),reset = change)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.stepTarget(shape: RoundedCornerShape, advance: () -> Unit): Modifier {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val latestAdvance by rememberUpdatedState(advance)
    var repeating by remember { mutableStateOf(false) }
    LaunchedEffect(pressed,repeating) {
        if (!pressed) repeating = false
        else if (repeating) {
            while (true) {
                delay(100)
                latestAdvance()
            }
        }
    }
    // A recognized long press consumes the click, including the final release.
    return clip(shape).spatialHoverEffect().combinedClickable(
        interactionSource = interactions,indication = LocalIndication.current,role = Role.Button,
        onLongClick = { advance(); repeating = true },onClick = advance)
}

@Composable
private fun StepSetting(name: String,value: Int,range: IntRange,step: Int,label: String,change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(if (LocalPlayerBar.current) 46.dp else 53.dp),verticalAlignment = Alignment.CenterVertically) {
        Text(name,Modifier.weight(1f),color = primary,fontSize = 16.sp)
        Row(Modifier.width(151.dp).height(40.dp).background(primary.copy(.065f),RoundedCornerShape(11.dp))
            .padding(2.dp),verticalAlignment = Alignment.CenterVertically) {
            @Composable fun adjust(direction: Int) {
                val next = (value + direction*step).coerceIn(range)
                val enabled = value != next
                val shape = RoundedCornerShape(9.dp)
                Box(Modifier.size(38.dp,36.dp).background(if (enabled) Color.White.copy(.18f) else Color.Transparent,shape)
                    .semantics { contentDescription = (if (direction < 0) "减小" else "增大")+name }
                    .then(if (enabled) Modifier.stepTarget(shape) { change(next) } else Modifier),
                    contentAlignment = Alignment.Center) {
                    Text(if (direction < 0) "−" else "+",color = primary.copy(if (enabled) .86f else .28f),fontSize = 21.sp)
                }
            }
            adjust(-1)
            Text(label,Modifier.weight(1f),textAlign = TextAlign.Center,fontSize = 15.sp,color = primary,maxLines = 1)
            adjust(1)
        }
    }
}

@Composable
private fun SkipSettings(title: String, policy: SkipPolicy, change: (SkipPolicy) -> Unit) {
    Setting(title,policy.enabled,hint = if (policy.enabled && policy.mode == SkipMode.NONE)
        "仅显示标注，可点击标签手动跳转。" else null) { change(policy.copy(enabled = it)) }
    if (!policy.enabled) return
    val modes = SkipMode.entries
    OptionGrid(modes.map { it.label },modes.indexOf(policy.mode),modes.size,title) {
        change(policy.copy(mode = modes[it]))
    }
    if (policy.mode == SkipMode.NONE) return
    Setting("提前提醒",policy.early) { change(policy.copy(early = it)) }
    if (policy.early) StepSetting("提前秒数",policy.seconds,1..15,1,"${policy.seconds} 秒") {
        change(policy.copy(seconds = it))
    }
}

@Composable
private fun SourceEditor(sources: List<CommunitySource>, index: Int, cancel: () -> Unit,
                         save: (CommunitySource) -> Unit) {
    val source = sources.getOrNull(index)
    var name by remember { mutableStateOf(source?.name.orEmpty()) }
    var address by remember { mutableStateOf(source?.endpoint?.toString().orEmpty()) }
    var enabled by remember { mutableStateOf(source?.enabled ?: true) }
    val focus = LocalFocusManager.current
    val endpoint = remember(address) { sourceEndpoint(address) }
    val duplicate = sources.indices.any { it != index && sources[it].endpoint == endpoint }
    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingLabel(if (source == null) "添加来源" else "编辑来源",
            "填写兼容空降助手的服务地址或 /api/skipSegments 接口地址。")
        TextField(value = name,onValueChange = { name = it.lineSequence().first().take(40) },
            modifier = Modifier.fillMaxWidth(),placeholder = { Text("来源名称（可选）") })
        TextField(value = address,onValueChange = { address = it.trim() },
            modifier = Modifier.fillMaxWidth().heightIn(max = 108.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            placeholder = { Text("https://bsb.prts.cc") })
        val error = when {
            address.isNotEmpty() && endpoint == null -> "请填写 HTTPS 地址，不能包含账号、参数或片段。"
            duplicate -> "这个地址已添加，可在来源列表中启用。"
            else -> null
        }
        if (error != null) Text(error,color = PicoTheme.colorScheme.error,fontSize = 14.sp)
        Setting("启用此来源",enabled) { enabled = it }
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(8.dp,Alignment.End)) {
            Action("取消") { focus.clearFocus(); cancel() }
            Action("保存",selected = true,enabled = endpoint != null && !duplicate) {
                if (endpoint != null && !duplicate) {
                    focus.clearFocus()
                    save(CommunitySource(name.trim().ifBlank { endpoint.host },endpoint,enabled))
                }
            }
        }
    }
}

@Composable
private fun SourceSettings(opts: PlaybackOptions) {
    val sources = opts.communitySources
    var editing by remember { mutableStateOf<Int?>(null) }
    fun replace(index: Int, source: CommunitySource) {
        opts.changeCommunitySources(sources.toMutableList().apply { set(index,source) })
    }
    val hasBackup = sources.any { it.enabled && it.endpoint == CommunitySource.default.endpoint } &&
        sources.any { it.enabled && it.endpoint == CommunitySource.backup.endpoint }
    val help = "空降助手仅查询已启用的来源，不携带登录信息。" +
        if (hasBackup) "主站查询失败时自动切换到备用站，其他来源独立查询。" else ""
    Group("来源",help) {
        sources.forEachIndexed { index, source ->
            if (index > 0) Separator()
            if (editing == index) {
                key(index) {
                    SourceEditor(sources,index,{ editing = null }) {
                        replace(index,it)
                        editing = null
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingLabel(source.name,source.endpoint.toString(),Modifier.weight(1f))
                    Action("编辑",enabled = editing == null,
                        modifier = Modifier.semantics { contentDescription = "编辑来源 ${source.name}" }) { editing = index }
                    Switch(checked = source.enabled,onCheckedChange = { replace(index,source.copy(enabled = it)) },
                        modifier = Modifier.size(48.dp,40.dp).semantics { contentDescription = "启用来源 ${source.name}" })
                }
            }
        }
        if (sources.isNotEmpty()) Separator()
        if (editing == -1) {
            SourceEditor(sources,-1,{ editing = null }) {
                opts.changeCommunitySources(sources + it)
                editing = null
            }
        } else if (editing == null) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),verticalAlignment = Alignment.CenterVertically) {
                val status = when {
                    !opts.timeline.community.enabled -> "空降助手已关闭"
                    sources.none { it.enabled } -> "未启用任何来源"
                    else -> "已启用 ${sources.count { it.enabled }} 个来源"
                }
                Text(status,Modifier.weight(1f),fontSize = 14.sp,color = secondary)
                Action("添加来源",selected = true) { editing = -1 }
            }
        }
    }
}

@Composable
private fun TimelineSettings(opts: PlaybackOptions, openCommunitySettings: () -> Unit) {
    val options = opts.timeline
    Group("章节与进度") {
        Setting("视频章节",options.chapters) { opts.timeline = options.copy(chapters = it) }
        Separator()
        DropdownSetting("顶部进度条",options.top,TopBarMode.entries,{ it.label }) {
            opts.timeline = options.copy(top = it)
        }
        Separator()
        Setting("显示顶部标签",opts.showTopLabels,change = opts::changeTopLabels)
    }
    Group("官方") {
        SkipSettings("跳过片头片尾",options.official) { opts.timeline = options.copy(official = it) }
    }
    Group("社区标注") {
        SkipSettings("空降助手",options.community) { opts.timeline = options.copy(community = it) }
        if (options.showSourcePreference && opts.communitySources.any { it.enabled }) {
            Separator()
            Setting("优先使用空降助手的片头片尾数据",options.preferCommunity,
                hint = "片头和片尾分别选择，缺少时使用另一来源。") {
                opts.timeline = options.copy(preferCommunity = it)
            }
        }
        Separator()
        val count = opts.communitySources.count { it.enabled }
        SettingsLink("来源与类型","${count} 个来源 · ${options.categories.size} 种类型",openCommunitySettings)
    }
}

@Composable
private fun SettingsLink(title: String, summary: String, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(49.dp).target(open).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title,Modifier.weight(1f),color = primary,fontSize = 16.sp)
        Text(summary,color = secondary,fontSize = 14.sp,maxLines = 1)
        Box(Modifier.rotate(-90f)) { DropdownArrow(false) }
    }
}

@Composable
internal fun CommunitySettings(opts: PlaybackOptions) {
    val options = opts.timeline
    SourceSettings(opts)
    Group("类型") {
        TimelineOptions().categories.forEach { kind ->
            Setting(if (kind == MarkKind.HIGHLIGHT) "高光 · 仅定位" else kind.label,
                kind in options.categories) { on ->
                opts.timeline = options.copy(categories = if (on) options.categories + kind else options.categories - kind)
            }
        }
    }
}

@Composable
private fun DanmakuColorSetting(name: String, current: DanmakuColor, select: (DanmakuColor) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            Text(name,Modifier.weight(1f),color = primary,fontSize = 16.sp)
            Text(current.label,color = secondary,fontSize = 14.sp)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            DanmakuColor.entries.forEach { color ->
                val active = current == color
                Box(Modifier.weight(1f).height(40.dp)
                    .semantics { contentDescription = "$name ${color.label}"; selected = active }
                    .target(CircleShape) { select(color) },contentAlignment = Alignment.Center) {
                    Box(Modifier.size(32.dp)
                        .then(if (active) Modifier.border(2.dp,pink,CircleShape) else Modifier)
                        .padding(4.dp).background(Color(color.argb),CircleShape)
                        .border(1.dp,primary.copy(.18f),CircleShape))
                }
            }
        }
    }
}

@Composable
internal fun DanmakuSettings(opts: PlaybackOptions, stereo: Boolean, popup: Boolean = false) {
    val alpha by opts.alpha
    val font by opts.font
    val lines by opts.lines
    val style = opts.danStyle
    val controls: @Composable ColumnScope.() -> Unit = {
        Setting("显示弹幕",opts.dan.value,hint = opts.danmakuMode(stereo).hint) { opts.dan.value = it }
        Separator()
        Setting("空间弹幕",opts.spatialDan) { opts.spatialDan = it }
        Separator()
        StepSetting("不透明度",(alpha*100).roundToInt(),15..100,5,"${(alpha*100).roundToInt()}%") { opts.alpha.floatValue = it/100f }
        Separator()
        StepSetting("字号",font.roundToInt(),14..34,1,"${font.roundToInt()} sp") { opts.font.floatValue = it.toFloat() }
        Separator()
        StepSetting("显示区域",lines,1..10,1,"$lines 行") { opts.lines.intValue = it }
        Separator()
        StepSetting("滚动时长",opts.danDuration,4000..14000,500,"${opts.danDuration/1000f} 秒") { opts.danDuration = it }
        Separator()
        StepSetting("弹幕行间距",style.spacing,DanmakuStyle.spacingRange,1,"${style.spacing} dp") {
            opts.danStyle = style.copy(spacing = it)
        }
        Box(Modifier.fillMaxWidth().background(Color(0xFF565A63),RoundedCornerShape(12.dp))
            .padding(vertical = 10.dp),contentAlignment = Alignment.Center) {
            BulletText("弹幕效果预览",font,alpha,style)
        }
        DanmakuColorSetting("填充颜色",style.fill) { opts.danStyle = style.copy(fill = it) }
        Separator()
        DanmakuColorSetting("描边颜色",style.outline) { opts.danStyle = style.copy(outline = it) }
        Separator()
        StepSetting("描边粗细",style.strokeHalfDp,DanmakuStyle.strokeRange,1,
            if (style.strokeHalfDp == 0) "关闭" else "${style.strokeDp} dp") {
            opts.danStyle = style.copy(strokeHalfDp = it)
        }
    }
    if (popup) Column(Modifier.fillMaxWidth(),content = controls) else Group("",content = controls)
    SettingsReset {
        opts.dan.value = true
        opts.alpha.floatValue = DanmakuDefaults.OPACITY
        opts.font.floatValue = DanmakuDefaults.FONT
        opts.lines.intValue = DanmakuDefaults.LINES
        opts.danDuration = DanmakuDefaults.DURATION
        opts.danStyle = DanmakuStyle()
        opts.spatialDan = DanmakuDefaults.SPATIAL
    }
}

@Composable
internal fun CdnSettings(player: Playback?, stream: Stream?, ordinary: Boolean, selected: Int,
                         select: (Int) -> Unit, openSpeedTest: (() -> Unit)? = null) {
    val urls = remember(stream) { stream?.let { listOf(it.url) + it.videoBackup }.orEmpty() }
    val labels = remember(urls) { urls.mapIndexed { i,url -> cdnLabel(i,cdnHost(url)) } }
    val targets = remember(urls,ordinary) { cdnTargets(urls,ordinary) }
    val providers = if (ordinary) Mirror.entries.map { it.id } else emptyList()
    val options = listOf(CDN_AUTO,CDN_ORIGINAL) + providers + urls.indices.drop(1)
    fun label(index: Int) = when (index) {
        CDN_ORIGINAL -> "原始主线"
        CDN_AUTO -> "自动优选"
        else -> Mirror.find(index)?.label ?: labels.getOrNull(index) ?: "原始主线"
    }
    if (openSpeedTest != null) {
        Group("CDN 线路") {
            DropdownSetting("视频线路",selected,options,::label,hint = when (selected) {
                CDN_AUTO -> "缓冲不足时自动尝试更快的同画质线路。"
                CDN_ORIGINAL -> "优先使用原始地址，连接失败时重试备用线路。"
                in providers -> "视频和声音优先使用此线路，失败时使用原始或备用地址。"
                else -> "优先使用所选备用线路，仅对当前视频生效。"
            }) { if (it != selected) select(it) }
            if (urls.isNotEmpty()) {
                Separator()
                SettingsLink("线路测速","${targets.count { it.url != null }} 条可测",openSpeedTest)
            }
        }
        return
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var current by remember { mutableIntStateOf(-1) }
    var cancelled by remember { mutableStateOf(false) }
    val results = remember { mutableStateMapOf<Int,CdnSample>() }
    fun cancel() {
        job?.cancel() ?: return
        cancelled = true
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _,event -> if (event == Lifecycle.Event.ON_PAUSE) cancel() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Do not compete with a rebuffer. A fresh test can still be started while paused.
    LaunchedEffect(player?.playing,player?.waitingSince) {
        if (player?.playing != true || player.waitingSince != null) cancel()
    }
    fun toggleTest() {
        if (job != null) return cancel()
        if (player?.waitingSince != null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        results.clear()
        current = -1
        cancelled = false
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                measureLines(targets,{ testCdn(it) }) { index,result ->
                    current = index
                    if (result != null) results[index] = result
                }
            } finally { job = null }
        }.takeIf { it.isActive }
    }
    fun choose(line: Int) {
        if (line == selected) return
        cancel()
        select(line)
    }
    Group("") {
        val testing = job != null
        val waiting = player?.waitingSince != null
        val button = if (testing) "停止测速" else if (waiting) "缓冲中" else if (results.isEmpty()) "开始测速" else "重新测速"
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp),verticalAlignment = Alignment.CenterVertically) {
            SettingLabel("线路测速","每条最多下载 1 MiB。首字节表示开始响应的耗时，均速包含连接时间。点击可用线路切换。",
                Modifier.weight(1f))
            Action(button,selected = !testing,enabled = testing || !waiting) { toggleTest() }
        }
        val best = if (testing || cancelled) null else fastest(results)
        targets.forEachIndexed { index,target ->
            val sample = results[index]
            val available = sample?.success == true
            val status = when {
                target.url == null -> "当前视频不支持"
                available -> (if (index == best) "最快 · " else "可用 · ") + sample.metrics
                sample != null -> when (sample.status) {
                    -4L -> "连接超时"
                    -6L -> "片段不完整或响应异常"
                    in 300L..599L -> "连接失败 · HTTP ${sample.status}"
                    else -> "连接失败"
                }
                index == current && cancelled -> "已取消"
                index == current && testing -> "测试中…"
                else -> "未测"
            }
            target.lines.forEach { line ->
                Separator()
                val name = if (line == CDN_ORIGINAL) labels.first() else label(line)
                val action = if (available && line != selected) Modifier.target { choose(line) } else Modifier
                Row(Modifier.fillMaxWidth().then(action).padding(horizontal = 4.dp,vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(name,color = primary,fontSize = 15.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
                        Text(status,color = if (index == best) pink else secondary,fontSize = 13.sp)
                    }
                    if (line == selected || available) Text(if (line == selected) "已选" else "切换",
                        color = if (line == selected) secondary else pink,fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
internal fun PlaybackSettings(panels: PlayerPanels,category: Int,framing: VideoFraming,p: Playback?,live: Boolean,opts: PlaybackOptions,videoSpeed: VideoSpeed,stereo: Boolean,
    active: Boolean, changeStereo: (Boolean) -> Unit, changeAudio: (AudioMode) -> Unit,
    changeQuality: (AudioQuality) -> Unit, preserveAudioPosition: () -> Unit,
    stream: Stream?, ordinary: Boolean, cdnPreference: Int, selectLine: (Int) -> Unit,
    feed: WatchFeed?,barOverhangs: Boolean,openDetail: (SettingsDetail) -> Unit,practiceWheel: (() -> Unit)?) {
    if (category == 1) {
        DanmakuSettings(opts,stereo)
        return
    }
    when (category) {
        0 -> {
            Group("画面与播放") {
                if (!live) {
                    DropdownSetting("播放控制栏模式",opts.autoHideControls,listOf(false,true),
                        { if (it) "自动隐藏" else "常驻" },
                        "自动隐藏时，单击画面切换显隐，3 秒无操作后自动隐藏。",change = opts::changeAutoHideControls)
                    Separator()
                }
                SettingsLink(SettingsDetail.SHORTCUTS.title,"排列与增删") { openDetail(SettingsDetail.SHORTCUTS) }
                if (live || !opts.autoHideControls) {
                    Separator()
                    DropdownSetting("侧栏高度",opts.matchPictureHeight,listOf(true,false),
                        { if (it) "半高" else "全高" },
                        if (barOverhangs && !opts.matchPictureHeight) "控制栏超出窗口宽度，侧栏暂时与画面等高。" else null,
                        change = opts::changeSidePanelHeight)
                }
                Separator()
                DropdownSetting("画面比例",framing.ratio,PictureRatio.entries,{ it.label }) { framing.ratio = it }
                Separator()
                ModeSetting("显示方式") {
                    OptionGrid(PictureFit.entries.map { it.label },framing.fit.ordinal,3) {
                        framing.changeFit(PictureFit.entries[it])
                    }
                }
                Separator()
                SliderSetting("亮度",opts.brightness,MIN_BRIGHTNESS..1f,default = 1f) { opts.brightness = it }
                Separator()
                Setting("评论和弹幕输入时自动暂停",opts.pauseOnInput) { opts.pauseOnInput = it }
                if (!live && feed == null) {
                    Separator()
                    Setting("自动播放下一条",opts.autoNext) { opts.autoNext = it }
                }
            }
            Group("音量与音效") {
                if (p != null) {
                    SliderSetting("音量",if (p.muted) 0f else p.volume,0f..AudioMode.MAX_VOLUME,default = 1f) { p.adjustVolume(it) }
                    Separator()
                }
                val modeSound = opts.sound
                DropdownSetting("音量均衡",modeSound.balance,AudioBalance.entries,{ it.label },hint = when (opts.balance) {
                    AudioBalance.OFF -> "超过 100% 时自动限幅，减少破音"
                    AudioBalance.DYNAMIC -> "减小对白和响亮片段之间的音量差"
                    AudioBalance.NORMALIZE -> if (stream?.measuredI != null) "按片源响度调整，目标 −16 LUFS"
                        else "片源未提供响度，按播放时的平均音量缓慢调整"
                }) { modeSound.balance = it }
                Separator()
                if (!live) {
                    val qualityHint = when {
                        stream == null -> "正在获取音轨"
                        p?.error != null -> "音轨加载中断，等待恢复播放"
                        else -> stream.audioStatus(active)
                    }
                    if (stream != null && stream.audioTracks.isNotEmpty()) {
                        DropdownSetting("音频质量",stream.audioSelection(opts.audioQuality),
                            stream.audioOptions,{ it.label },qualityHint,change = changeQuality)
                    } else {
                        SettingLabel("音频质量",qualityHint,Modifier.fillMaxWidth().padding(start = 4.dp))
                    }
                    Separator()
                }
                val modeHint = when {
                    opts.audioMode == AudioMode.NATIVE -> "空间化由系统决定。使用原声、关闭均衡且音量不超过 100% 时，保留解码后的原始音频。"
                    !opts.audioMode.spatial -> null
                    p?.audioMode == AudioMode.OFF -> "当前使用普通音频，重新选择可重试。"
                    modeSound.cinema.enabled && p?.theater == false -> "当前设备未启用影院，已恢复原有音频模式。"
                    modeSound.cinema.enabled && opts.audioMode == AudioMode.AMBIENT -> "以头部为中心，窗口为前方。拉远窗口可扩大声场。"
                    modeSound.cinema.enabled -> "以空间定位中心为圆心，窗口为前方。拉远窗口可扩大声场。"
                    opts.audioMode == AudioMode.AMBIENT -> "转头时，声场保持在原来的方向。"
                    else -> "声音跟随播放窗口的位置。"
                }
                DropdownSetting("音频模式",opts.audioMode,AudioMode.entries,{ it.label },modeHint,change = changeAudio)
                key(opts.audioMode) {
                    DropdownSetting("音效预设",modeSound.preset,SoundPreset.entries,{ it.label },
                        modeSound.preset.hint,change = modeSound::select)
                    SettingsLink(SettingsDetail.TUNING.title,"音色与均衡器") { openDetail(SettingsDetail.TUNING) }
                    if (opts.audioMode.spatial) {
                        Separator()
                        val mix = modeSound.cinema
                        Setting("虚拟家庭影院",mix.enabled) {
                            preserveAudioPosition()
                            modeSound.cinema = modeSound.cinema.copy(enabled = it)
                        }
                        if (mix.enabled) {
                            CinemaSliders(opts)
                            Separator()
                            Setting("前后定位增强",mix.contrast,hint = "转头时根据声源相对位置调整频谱。") {
                                modeSound.cinema = modeSound.cinema.copy(contrast = it)
                            }
                            Setting("影院低频增强",mix.bass,hint = "在调音基础上增强整个声场的低频。") {
                                modeSound.cinema = modeSound.cinema.copy(bass = it)
                            }
                            Setting("音量补偿",mix.compensate) { modeSound.cinema = modeSound.cinema.copy(compensate = it) }
                            Separator()
                            ResetCinema(modeSound)
                        }
                    }
                }
            }
            if (live && stream != null && stream.liveLines.isNotEmpty()) Group("直播线路") {
                DropdownSetting("视频线路",stream.liveIndex,stream.liveLines.indices.toList(),
                    { "线路 ${it+1} · ${stream.liveLines[it].label}" },
                    "仅使用直播间提供的同画质线路，播放失败时最多自动切换三次。",change = selectLine)
            }
            if (!live && (ordinary || stream?.audio != null)) key(stream,p,ordinary) {
                CdnSettings(p,stream,ordinary,cdnPreference,selectLine) { openDetail(SettingsDetail.SPEED) }
            }
            if (!live && p != null) {
                Text("倍速",color = secondary,fontSize = 15.sp)
                val speeds = listOf(.5f,.75f,1f,1.25f,1.5f,1.75f,2f,3f)
                OptionGrid(speeds.map { it.toString().removeSuffix(".0")+"×" },speeds.indexOf(p.speed),4) {
                    videoSpeed.select(p,speeds[it])
                }
            }
        }
        2 -> {
            Group("") {
                Setting("锁定播放控制",panels.locked) { panels.locked = it }
            }
            if (panels.locked) return
            if (!live) TimelineSettings(opts) { openDetail(SettingsDetail.SOURCES) }
            Group("") {
                Setting("侧面板倾斜",opts.tiltEnabled,hint = if (panels.focused) "退出聚焦模式后将显示侧面板。" else null) { opts.tiltEnabled = it }
                if (opts.tiltEnabled) {
                    Separator()
                    StepSetting("倾斜角度",opts.tiltDegrees,panelTiltRange,1,"${opts.tiltDegrees}°") {
                        opts.tiltDegrees = it
                    }
                }
                Separator()
                StepSetting("底栏倾角",opts.playerBarTiltDegrees,playerBarTiltRange,1,
                    "${opts.playerBarTiltDegrees}°") {
                    opts.playerBarTiltDegrees = it
                }
            }
            val gestures = opts.gestures
            Group("手势操作") {
                val gestureHint = when (gestures.mode) {
                    GestureMode.WHEEL -> "长按唤出轮盘，向左选亮度，向右选音量，再上下调节。" +
                        if (live) "直播仅支持这两项。" else "向下选进度后左右拖动。向上滑默认 2×，向左减至 0.5×，向右加至 3×，松手恢复。"
                    GestureMode.TRADITIONAL -> "双击播放或暂停，左侧上下滑动调亮度，右侧调音量。" +
                        if (live) "" else "横向拖动可预览进度。"
                }
                DropdownSetting("手势操作模式",gestures.mode,GestureMode.entries,{ it.label },gestureHint) {
                    opts.changeGestures(gestures.copy(mode = it))
                }
                if (gestures.mode == GestureMode.WHEEL) {
                    Separator()
                    DropdownSetting("长按时间",gestures.delay,WheelDelay.entries,{ it.label }) {
                        opts.changeGestures(gestures.copy(delay = it))
                    }
                    Separator()
                    DropdownSetting("二阶段触发距离",gestures.distance,WheelDistance.entries,{ it.label },when (gestures.distance) {
                        WheelDistance.SHORT -> "拖到图标附近锁定功能"
                        WheelDistance.MEDIUM -> "拖到轮盘外沿锁定功能"
                        WheelDistance.LONG -> "拖出轮盘一段距离后锁定功能"
                    }) { opts.changeGestures(gestures.copy(distance = it)) }
                    if (practiceWheel != null) {
                        Separator()
                        Row(Modifier.fillMaxWidth().height(49.dp).observeGuideInput(opts.guideInput).target(practiceWheel).padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("轮盘教学",Modifier.weight(1f),color = primary,fontSize = 16.sp)
                            Box(Modifier.rotate(-90f)) { DropdownArrow(false) }
                        }
                    }
                }
            }
            if (!live && gestures.mode == GestureMode.TRADITIONAL) {
                Text("长按快进",color = secondary,fontSize = 15.sp)
                val options = listOf(1.5f,2f,3f)
                OptionGrid(listOf("1.5×","2×","3×"),options.indexOf(opts.holdSpeed),3) { opts.holdSpeed = options[it] }
            }
        }
        3 -> {
            Group("") {
                Setting("实时转 3D",stereo,active || stereo,
                    hint = "建议从轻微开始。如有重影、头晕或眼部不适，请关闭实时 3D。",change = changeStereo)
                Separator()
                StereoDanmakuSetting(opts)
                Separator()
                ModeSetting("推理模式","均衡兼顾功耗和速度，性能优先提高深度更新速度。精细为点播提前计算高分辨率深度，用光流补齐中间帧。直播沿用性能模式，过热时自动降档。") {
                    DepthModeSelector(opts)
                }
            }
            Group("立体效果") {
                StereoSliders(opts.tuningState,opts)
                Separator()
                Setting("交换左右眼",opts.flip) { opts.flip = it }
            }
            if (stereo && p?.depthReady == false) SettingHint("正在计算深度…",Modifier.padding(horizontal = 4.dp))
        }
    }
    SettingsReset {
        when (category) {
            0 -> {
                opts.changeSidePanelHeight()
                framing.ratio = PictureRatio.AUTO
                framing.changeFit(PictureFit.FIT)
                opts.brightness = 1f
                opts.autoNext = false; opts.pauseOnInput = true; videoSpeed.reset(); p?.adjustVolume(1f)
                if (!opts.cinema.enabled) preserveAudioPosition()
                changeAudio(AudioMode.OBJECT)
                opts.resetSounds()
                if (!live) {
                    p?.changeSpeed(1f)
                    selectLine(CDN_AUTO)
                    changeQuality(AudioQuality.AUTO)
                }
            }
            2 -> {
                opts.changeGestures(GestureSettings())
                opts.holdSpeed = 2f
                opts.tiltEnabled = DEFAULT_PANEL_TILT_ENABLED
                opts.tiltDegrees = DEFAULT_PANEL_TILT
                opts.playerBarTiltDegrees = DEFAULT_PLAYER_BAR_TILT
                if (!live) opts.timeline = TimelineOptions()
            }
            3 -> opts.resetStereo()
        }
    }
}

@Composable
private fun SettingsReset(reset: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(48.dp).background(Color.White.copy(.23f),RoundedCornerShape(24.dp))
        .target(RoundedCornerShape(24.dp),reset),contentAlignment = Alignment.Center) {
        Text("重置",color = PicoTheme.colorScheme.error,fontWeight = FontWeight.Medium,fontSize = 17.sp)
    }
}

// A drag callback may survive recomposition. Merge each edit with the current settings.
internal class StereoEdits(state: MutableState<StereoTuning>) {
    private val current = state
    fun strength(value: Float) { current.value = current.value.copy(disparity = value.roundToInt()/10000f) }
    fun depth(value: Float) { current.value = current.value.copy(depth = (value*100).roundToInt()/100f) }
    fun pop(value: Float) { current.value = current.value.copy(pop = (value*100).roundToInt()/100f) }
}

// Align the two option grids and all five sliders with the inset of Setting.
@Composable
internal fun StereoControlRow(title: String, compact: Boolean, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 40.dp else 44.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val label = if (compact) Modifier.width(64.dp).padding(start = 4.dp) else Modifier.width(66.dp)
        Text(title,label,fontSize = if (compact) 14.sp else 15.sp,color = primary)
        content()
    }
}

@Composable
internal fun StereoSliders(state: MutableState<StereoTuning>, video: PlaybackOptions? = null, compact: Boolean = false,
                           defaults: StereoTuning = StereoTuning()) {
    val edits = remember(state) { StereoEdits(state) }
    val tuning by state
    val panel = video != null && !compact
    @Composable
    fun control(title: String, value: Float, range: ClosedFloatingPointRange<Float>, label: String,
                default: Float, defaultLabel: String, first: Boolean = false, update: (Float) -> Unit) {
        if (panel) {
            if (!first) Separator()
            val hint = when (title) {
                "边缘虚化" -> "让画面边缘逐渐失焦。"
                "边缘羽化" -> "控制画面边缘逐渐变透明的范围。"
                "立体强度" -> "建议从轻微开始。极强为实验效果，出现重影时请降低强度。"
                else -> null
            }
            SliderSetting(title,value,range,label,nameWidth = if (hint == null) 68.dp else 88.dp,
                labelWidth = 84.dp,hint = hint,default = default,defaultLabel = defaultLabel,change = update)
            return
        }
        StereoControlRow(title,compact) {
            SettingsSlider(title,value,range,label,Modifier.weight(1f).height(38.dp),default,update)
            SliderReading(title,label,value,default,defaultLabel,Modifier.width(if (compact) 78.dp else 90.dp),reset = update)
        }
    }
    val strength = (tuning.disparity * 10000).roundToInt()
    val level = when {
        strength == 0 -> "关闭"
        strength < 55 -> "轻微"
        strength < 85 -> "标准"
        strength < 125 -> "较强"
        strength < 175 -> "强烈"
        else -> "极强"
    }
    Column {
        val original = (defaults.disparity*10000).roundToInt()
        control("立体强度",strength.toFloat(),0f..200f,"$level ${strength/100}.${(strength/10)%10}${strength%10}%",
            original.toFloat(),"${original/100f}%",first = true) {
            edits.strength(it)
        }
        control("景深",tuning.depth,0f..2f,"${(tuning.depth*100).roundToInt()}%",defaults.depth,"100%") {
            edits.depth(it)
        }
        val pop = (tuning.pop*100).roundToInt()
        control("出屏程度",tuning.pop,-1f..1f,when {
            pop > 0 -> "向外 $pop%"
            pop < 0 -> "向内 ${-pop}%"
            else -> "居中"
        },defaults.pop,"居中") { edits.pop(it) }
        if (video != null) {
            fun percent(value: Float) = if (value == 0f) "关闭" else "${(value*100).roundToInt()}%"
            control("边缘虚化",video.edgeBlur,0f..1f,percent(video.edgeBlur),.5f,"50%") {
                video.edgeBlur = (it*100).roundToInt()/100f
            }
            control("边缘羽化",video.edgeFeather,0f..1f,percent(video.edgeFeather),.5f,"50%") {
                video.edgeFeather = (it*100).roundToInt()/100f
            }
        }
        if (!panel && strength >= 175) {
            Text("极强为实验效果，出现重影时请降低强度。",color = secondary,fontSize = 13.sp)
        }
    }
}
