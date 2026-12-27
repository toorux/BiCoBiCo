package ink.tooru.bicobico.content

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.WheelPicker
import com.pico.spatial.ui.design.WheelPickerDefaults
import ink.tooru.bicobico.R
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import com.pico.spatial.ui.design.menu.Menu
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import java.time.LocalTime

internal enum class ThemeMode(val label: String,val icon: Int) {
    SYSTEM("跟随系统",R.drawable.ic_theme_system),
    DAY("日间",R.drawable.ic_theme_day),
    NIGHT("夜间",R.drawable.ic_theme_night),
    AUTO("自动",R.drawable.ic_theme_auto)
}

internal data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val start: Int = 22 * 60,
    val end: Int = 7 * 60
) {
    fun darkAt(minute: Int): Boolean? = when (mode) {
        ThemeMode.SYSTEM -> null
        ThemeMode.DAY -> false
        ThemeMode.NIGHT -> true
        ThemeMode.AUTO -> if (start < end) minute in start until end else minute >= start || minute < end
    }
}

private fun SharedPreferences.themeSettings() = ThemeSettings(
    ThemeMode.entries.find { it.name == getString("themeMode",null) } ?: ThemeMode.SYSTEM,
    getInt("nightStart",22 * 60).coerceIn(0,1439),
    getInt("nightEnd",7 * 60).coerceIn(0,1439)
)

internal val SakuraPink = Color(0xFFFB7299)
private val DaySakuraPink = Color(0xFFDB5560)
internal val pink @Composable get() = if (primary.red > .5f) SakuraPink else DaySakuraPink

private val LocalSettings = compositionLocalOf { ThemeSettings() }
private val LocalTint = compositionLocalOf { Color.Transparent }

// Native dialogs, menus and Augments already supply the material underneath.
// BasicAlertDialog uses 20 dp corners. Keep the original light fill on its host.
@Composable
internal fun Modifier.themeSurface(shape: Shape? = null): Modifier {
    if (primary.red > .5f) return playerBarGlass(shape ?: RoundedCornerShape(20.dp))
    val tint = LocalTint.current
    return if (tint == Color.Transparent) this else background(tint,shape ?: RectangleShape)
}

@Composable
internal fun Modifier.playerBarGlass(shape: Shape): Modifier {
    val tint = LocalTint.current
    val dark = primary.red > .5f
    val veil = when {
        tint != Color.Transparent -> tint.copy(alpha = tint.alpha * .36f)
        dark -> Color(0xFF0A0C14).copy(alpha = .14f)
        else -> Color.White.copy(alpha = .12f)
    }
    val rim = Brush.verticalGradient(
        if (dark) listOf(Color.White.copy(alpha = .24f), Color.White.copy(alpha = .06f))
        else listOf(Color.White.copy(alpha = .58f), Color.White.copy(alpha = .16f))
    )
    return background(veil,shape).border(1.dp,rim,shape)
}

@Composable
internal fun Modifier.windowMaterial(shape: Shape): Modifier =
    clip(shape).backgroundMaterial(enable = true, style = Material.Regular).themeSurface(shape)

@Composable
internal fun Modifier.floatingGlassCard(shape: Shape): Modifier =
    if (primary.red > .5f) windowMaterial(shape)
    else clip(shape).backgroundMaterial(enable = true, style = Material.Thin).playerBarGlass(shape)

@Composable
private fun themePrefs() = LocalContext.current.getSharedPreferences("presentation",Context.MODE_PRIVATE)

internal class ThemeGuideState(private val prefs: SharedPreferences) {
    var visible by mutableStateOf(!prefs.getBoolean("themeGuideChosen",false))
        private set
    var selected by mutableStateOf<ThemeMode?>(null)
        private set

    // Choosing persists immediately. Keep this window open to compare the other modes.
    fun choose(mode: ThemeMode) {
        prefs.edit().putString("themeMode",mode.name).putBoolean("themeGuideChosen",true).apply()
        selected = mode
    }

    fun continueToApp() {
        if (selected != null) visible = false
    }
}

@Composable
internal fun rememberThemeGuide(): ThemeGuideState {
    val prefs = themePrefs()
    return remember(prefs) { ThemeGuideState(prefs) }
}

@Composable
internal fun automaticThemeHint(): String {
    val settings = LocalSettings.current
    val schedule = if (settings.start == settings.end) "自动模式当前设为全天暗色"
    else "自动模式在 ${clockLabel(settings.start)} 至 ${clockLabel(settings.end)} 使用暗色"
    return "$schedule，可在设置中调整切换时间"
}

@Composable
internal fun AppTheme(content: @Composable () -> Unit) {
    val prefs = themePrefs()
    var settings by remember(prefs) { mutableStateOf(prefs.themeSettings()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { store,key ->
            if (key == "themeMode" || key == "nightStart" || key == "nightEnd") settings = store.themeSettings()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        settings = prefs.themeSettings()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val dark = if (settings.mode == ThemeMode.AUTO) scheduledNight(settings) else settings.darkAt(0)
    val tint = when (dark) {
        null -> Color.Transparent
        true -> Color(0xFF080910).copy(alpha = .64f)
        false -> Color.White.copy(alpha = .42f)
    }
    CompositionLocalProvider(LocalSettings provides settings,LocalTint provides tint) {
        PicoTheme {
            val system = PicoTheme.colorScheme
            val colors = remember(system,dark) {
                if (dark == null) system else {
                    val ink = if (dark) Color.White else Color.Black
                    system.copy(labelPrimary = ink.copy(.94f),labelSecondary = ink.copy(.72f),
                        labelTertiary = ink.copy(.54f),labelQuaternary = ink.copy(.4f),
                        fillPrimary = ink.copy(.22f),fillSecondary = ink.copy(.15f),fillTertiary = ink.copy(.09f),
                        lightenHover = ink.copy(.15f),lightenPressed = ink.copy(.24f),dividerLine = ink.copy(.12f))
                }
            }
            PicoTheme(colorScheme = colors,content = content)
        }
    }
}

@Composable
private fun scheduledNight(settings: ThemeSettings): Boolean {
    val context = LocalContext.current.applicationContext
    fun now() = settings.darkAt(LocalTime.now().toSecondOfDay() / 60) == true
    var night by remember(settings) { mutableStateOf(now()) }
    DisposableEffect(context,settings) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context,intent: Intent) { night = now() }
        }
        context.registerReceiver(receiver,IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
        },Context.RECEIVER_NOT_EXPORTED)
        night = now()
        onDispose { context.unregisterReceiver(receiver) }
    }
    return night
}

@Composable
internal fun AppearanceOptions(textHomeTabs: Boolean, onTextHomeTabsChange: (Boolean) -> Unit) {
    val prefs = themePrefs()
    val settings = LocalSettings.current
    Text("主题与导航",color = secondary,fontSize = 16.sp)
    Column(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(22.dp))
        .padding(18.dp,12.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().background(primary.copy(.055f),RoundedCornerShape(18.dp)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ThemeMode.entries.forEach { mode ->
                val active = mode == settings.mode
                val tint = if (active) pink else secondary
                Row(Modifier.weight(1f).height(48.dp).choiceTarget(active,RoundedCornerShape(14.dp)) {
                    prefs.edit().putString("themeMode",mode.name).apply()
                },verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp,Alignment.CenterHorizontally)) {
                    Icon(painterResource(mode.icon),null,Modifier.size(21.dp),tint = tint)
                    Text(mode.label,color = if (active) primary else secondary,fontSize = 16.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
        if (settings.mode == ThemeMode.AUTO) {
            NightTime("夜间开始",settings.start) { prefs.edit().putInt("nightStart",it).apply() }
            NightTime("夜间结束",settings.end) { prefs.edit().putInt("nightEnd",it).apply() }
            SettingHint(when {
                settings.start == settings.end -> "开始和结束时间相同，全天使用夜间模式"
                settings.start > settings.end -> "按设备当地时间切换，次日结束夜间模式"
                else -> "按设备当地时间切换，其余时段使用日间模式"
            })
        }
        Setting("顶部导航使用文字", textHomeTabs,
            hint = if (textHomeTabs) "始终显示频道名称" else "显示图标，注视时显示频道名称",
            change = onTextHomeTabsChange)
    }
}

@Composable
private fun NightTime(label: String,time: Int,change: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),verticalAlignment = Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),color = primary,fontSize = 16.sp)
        Box {
            Action(clockLabel(time),selected = expanded,modifier = Modifier.width(124.dp).semantics {
                contentDescription = "选择$label"
            },trailingIcon = { DropdownArrow(expanded) }) { expanded = true }
            if (expanded) {
                val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
                Menu(modifier = Modifier.menuSurface(),positionProvider = remember(gap) { ClockPosition(gap) },
                    onDismissRequest = { expanded = false },padding = PaddingValues(12.dp)) {
                    ClockPicker(label,time,cancel = { expanded = false }) {
                        change(it)
                        expanded = false
                    }
                }
            }
        }
    }
}

private fun twoDigits(value: Int) = value.toString().padStart(2,'0')
private fun clockLabel(time: Int) = "${twoDigits(time / 60)}:${twoDigits(time % 60)}"

internal class ClockPosition(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
        layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val right = windowSize.width - popupContentSize.width - gap
        val bottom = windowSize.height - popupContentSize.height - gap
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - popupContentSize.height - gap
        val top = if (below <= bottom || above < gap) below else above
        return IntOffset((anchorBounds.right - popupContentSize.width).coerceIn(gap,maxOf(gap,right)),
            top.coerceIn(gap,maxOf(gap,bottom)))
    }
}

@Composable
private fun ClockPicker(label: String,time: Int,cancel: () -> Unit,save: (Int) -> Unit) {
    var hour by remember(time) { mutableIntStateOf(time / 60) }
    var minute by remember(time) { mutableIntStateOf(time % 60) }
    Column(Modifier.width(300.dp).padding(4.dp),verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),verticalAlignment = Alignment.CenterVertically) {
            Text(label,Modifier.weight(1f),color = primary,fontSize = 17.sp,fontWeight = FontWeight.Medium)
            Text(clockLabel(hour * 60 + minute),color = pink,fontSize = 18.sp,fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally)) {
            ClockWheel("小时",24,time / 60) { hour = it }
            Text(":",color = primary,fontSize = 22.sp,fontWeight = FontWeight.Bold)
            ClockWheel("分钟",60,time % 60) { minute = it }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action("取消",modifier = Modifier.weight(1f),onClick = cancel)
            Action("确定",modifier = Modifier.weight(1f),selected = true) { save(hour * 60 + minute) }
        }
    }
}

@Composable
private fun ClockWheel(label: String,count: Int,initial: Int,select: (Int) -> Unit) {
    // The SDK normalizes the starting index by the item count. Start in the middle cycle.
    WheelPicker(count = count * 3,getItemText = { twoDigits(it % count) },modifier = Modifier.width(128.dp),
        itemHeight = 40.dp,itemMargin = 2.dp,rowNumber = 5,initialSelectedIndex = count + initial,
        isInfinite = true,semanticsContent = label,onSelectedChange = { select(it % count) },
        indicatorBackgroundShape = RoundedCornerShape(14.dp),
        colors = WheelPickerDefaults.wheelPickerColors(selectedTextColor = primary,
            selectedIndicatorColor = primary.copy(.12f),itemTextColor = secondary))
}

@Composable
internal fun Modifier.menuSurface() = themeSurface(RoundedCornerShape(20.dp))
