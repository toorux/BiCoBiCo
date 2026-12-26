package ink.tooru.bicobico.content

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import ink.tooru.bicobico.player.Cinema
import ink.tooru.bicobico.player.CinemaSpeaker
import ink.tooru.bicobico.player.CinemaSpeaker.*
import ink.tooru.bicobico.player.Playback
import ink.tooru.bicobico.player.ProbeFailure
import ink.tooru.bicobico.player.SpeakerPlot
import kotlin.math.*
import kotlinx.coroutines.CancellationException

private val leftComparison = listOf(FL,SL,BL)
private val rightComparison = listOf(FR,SR,BR)

private enum class FieldControl(val title: String, val hint: String, vararg val targets: CinemaSpeaker) {
    WIDTH("前方开角","左右前置音箱相对窗口中心的角度",FL,FR),
    SURROUND("环绕强度","一起调节两侧和后排的环绕声",SL,SR,BL,BR,BC),
    REAR("后方增益","只增强左后、正后和右后，保留前方对白",BL,BC,BR),
    HEIGHT("天空声道","调节上方四只虚拟音箱的反射声",TFL,TFR,TBL,TBR),
    VOICE("人声增强","调节正前方的中置对白",C),
    ROOM("房间混响","调节侧墙、后墙和天花板的反射",SL,SR,BC,TFL,TFR,TBL,TBR);

    fun value(m: Cinema) = when (this) {
        WIDTH -> m.width
        SURROUND -> m.surround
        REAR -> m.rear
        HEIGHT -> m.height
        VOICE -> m.dialogue
        ROOM -> m.room
    }

    fun update(m: Cinema, v: Float) = when (this) {
        WIDTH -> m.copy(width = v)
        SURROUND -> m.copy(surround = v)
        REAR -> m.copy(rear = v)
        HEIGHT -> m.copy(height = v)
        VOICE -> m.copy(dialogue = v)
        ROOM -> m.copy(room = v)
    }
}

private fun CinemaSpeaker.control() = when (this) {
    FL,FR -> FieldControl.WIDTH
    SL,SR -> FieldControl.SURROUND
    BL,BC,BR -> FieldControl.REAR
    C -> FieldControl.VOICE
    else -> FieldControl.HEIGHT
}

@Composable
internal fun CinemaTestPanel(player: Playback?, mix: Cinema, update: (Cinema) -> Unit) {
    var control by remember { mutableStateOf(FieldControl.REAR) }
    var overhead by remember { mutableStateOf(false) }
    val defaults = remember(mix.enabled) { mix.defaultField() }
    var beforeReset by remember { mutableStateOf<Cinema?>(null) }
    val atDefault = mix == defaults
    LaunchedEffect(atDefault) { if (!atDefault) beforeReset = null }
    var request by remember(player) { mutableStateOf<List<CinemaSpeaker>?>(null) }
    var current by remember(player) { mutableStateOf<CinemaSpeaker?>(null) }
    var failure by remember(player) { mutableStateOf<String?>(null) }
    val muted = player == null || player.muted || player.volume <= 0f
    LaunchedEffect(player,request,muted) {
        val tour = request
        current = null
        if (player != null && tour != null && !muted) {
            failure = null
            try {
                player.testCinema(tour,tour == leftComparison || tour == rightComparison) { current = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e !is Exception && e !is LinkageError) throw e
                android.util.Log.w("Cinema","Speaker test failed",e)
                failure = (e as? ProbeFailure)?.reason ?: "暂时无法试听，请在视频就绪后重试"
            }
        }
        current = null
        request = null
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val sky = current?.high ?: overhead
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            val undo = atDefault && beforeReset != null
            Text(if (undo) "已恢复默认声场" else "声场布置 · 7.1.4",
                Modifier.weight(1f),color = primary,fontSize = 15.sp,fontWeight = FontWeight.Medium)
            val action = if (!atDefault || undo) Modifier.target {
                request = null
                failure = null
                if (undo) {
                    beforeReset?.let(update)
                    beforeReset = null
                } else {
                    beforeReset = mix
                    update(defaults)
                }
            } else Modifier
            Text(if (undo) "撤销重置" else "恢复默认",
                action.padding(horizontal = 9.dp,vertical = 10.dp),
                fontSize = 14.sp,color = if (atDefault && !undo) secondary else pink)
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.background(primary.copy(.06f),RoundedCornerShape(20.dp)).padding(3.dp)) {
                for (top in listOf(false,true)) {
                    val active = top == sky
                    val shape = RoundedCornerShape(18.dp)
                    Box(Modifier.width(68.dp).height(36.dp)
                        .semantics { selected = active }
                        .choiceTarget(active,shape) {
                            if (top != sky || current != null) {
                                request = null
                                overhead = top
                                if (control != FieldControl.ROOM) {
                                    control = if (top) FieldControl.HEIGHT else FieldControl.REAR
                                }
                            }
                        },contentAlignment = Alignment.Center) {
                        Text(if (top) "天空层" else "耳平层",color = if (active) pink else secondary,
                            fontWeight = FontWeight.Medium,fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Text(if (request == null) "依次试听" else "停止试听",
                Modifier.target { request = if (request == null && !muted) CinemaSpeaker.entries else null }
                    .padding(9.dp,10.dp),fontSize = 15.sp,color = if (muted) secondary else pink)
        }
        SpeakerMap(mix,control,current,sky) { speaker ->
            overhead = speaker.high
            if (control != FieldControl.ROOM || speaker !in control.targets) control = speaker.control()
            failure = null
            request = if (muted || speaker == current) null else listOf(speaker)
        }
        if (!sky) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (route in listOf(leftComparison,rightComparison)) {
                    val playing = request == route
                    val shape = RoundedCornerShape(14.dp)
                    Box(Modifier.weight(1f).height(40.dp)
                        .background(primary.copy(.055f),shape)
                        .choiceTarget(playing,shape) { request = if (muted || playing) null else route },
                        contentAlignment = Alignment.Center) {
                        Text(if (playing) "停止对比" else if (route == leftComparison) "左侧三向对比" else "右侧三向对比",
                            fontSize = 14.sp,color = if (muted) secondary else if (playing) pink else primary)
                    }
                }
            }
        }
        SettingHint(when {
            player == null -> "视频就绪并启用影院后可点选试听"
            muted -> "取消静音后可点选音箱试听"
            failure != null -> failure.orEmpty()
            current != null -> "正在试听 · ${current?.label}  /  ${if (sky) "天空层" else "耳平层"}"
            sky -> "点击方位试听，亮色标出调节范围"
            else -> "点方位试听当前设置。三向对比按前、侧、后等增益播放，不加混响。"
        },Modifier.padding(horizontal = 3.dp))
        OptionGrid(FieldControl.entries.map { it.title },control.ordinal,3,"声场调节") {
            control = FieldControl.entries[it]
            if (control != FieldControl.ROOM) {
                val next = control == FieldControl.HEIGHT
                if (next != sky) request = null
                overhead = next
            }
        }
        val value = control.value(mix)
        val label = when (control) {
            FieldControl.WIDTH -> "±${mix.frontAngle.roundToInt()}°"
            FieldControl.REAR -> "${(mix.rearTrim*100).roundToInt()}%"
            else -> "${(value*100).roundToInt()}%"
        }
        SliderSetting(control.title,value,0f..1f,label,nameWidth = 72.dp) { update(control.update(mix,it)) }
        SettingHint(control.hint,Modifier.padding(start = 4.dp,bottom = 5.dp))
    }
}

@Composable
private fun SpeakerMap(mix: Cinema, control: FieldControl, current: CinemaSpeaker?, sky: Boolean,
                       select: (CinemaSpeaker) -> Unit) {
    val ink = primary
    val accent = pink
    val speakers = remember(sky) { CinemaSpeaker.entries.filter { it.high == sky } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val plot = SpeakerPlot(maxWidth.value)
        Box(Modifier.fillMaxWidth().height(plot.height.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(plot.cx.dp.toPx(),plot.cy.dp.toPx())
                val radius = plot.radius.dp.toPx()
                val frame = Size(radius*2,radius*2)
                val start = center-Offset(radius,radius)
                drawCircle(Brush.radialGradient(listOf(ink.copy(.025f),ink.copy(.08f)),
                    center,radius),radius,center)
                drawCircle(ink.copy(.21f),radius,center,style = Stroke(1.dp.toPx()))
                drawCircle(ink.copy(.085f),radius*.62f,center,style = Stroke(1.dp.toPx()))
                for (tick in 0 until 72) {
                    val a = tick*PI/36
                    val v = Offset(sin(a).toFloat(),cos(a).toFloat())
                    val major = tick%6 == 0
                    drawLine(ink.copy(if (major) .32f else .13f),
                        center+v*(radius-if (major) 7.dp.toPx() else 3.dp.toPx()),center+v*radius,
                        if (major) 1.5.dp.toPx() else 1.dp.toPx())
                }
                // The sector follows the real front opening, including its zero-width position.
                if (control == FieldControl.WIDTH && !sky) {
                    drawArc(accent.copy(.12f),-90f-mix.frontAngle,2f*mix.frontAngle,true,start,frame)
                    drawArc(accent,-90f-mix.frontAngle,2f*mix.frontAngle,false,start,frame,
                        style = Stroke(2.dp.toPx(),cap = StrokeCap.Round))
                }
                for (speaker in speakers) {
                    val point = plot.point(speaker,mix)
                    val label = plot.label(speaker)
                    val end = Offset(point.x.dp.toPx(),point.y.dp.toPx())
                    val anchor = Offset(label.x.dp.toPx(),label.y.dp.toPx())
                    val playing = current == speaker
                    val active = speaker in control.targets || playing
                    val color = if (active) accent else ink
                    val vector = anchor-end
                    val stop = anchor-vector*(minOf(1f,1f/maxOf(abs(vector.x)/27.dp.toPx(),
                        abs(vector.y)/17.dp.toPx())))
                    drawLine(color.copy(if (active) .65f else .26f),end,stop,1.dp.toPx())
                    if (active) drawLine(Brush.linearGradient(listOf(accent.copy(0f),accent.copy(.55f)),
                        center,end),center,end,2.dp.toPx())
                }
                // In the collapsed front pair, paint the currently playing marker last.
                for (speaker in speakers.sortedBy { if (it == current) 2 else if (it in control.targets) 1 else 0 }) {
                    val point = plot.point(speaker,mix)
                    val end = Offset(point.x.dp.toPx(),point.y.dp.toPx())
                    val playing = current == speaker
                    val active = speaker in control.targets || playing
                    val color = if (active) accent else ink
                    val gain = if (control == FieldControl.ROOM) mix.room*2 else speaker.gain(mix)
                    val halo = (6f+gain*3.5f).dp.toPx()
                    if (active) drawCircle(color.copy(.22f),halo,end)
                    if (playing) drawCircle(accent,halo+3.dp.toPx(),end,style = Stroke(1.5.dp.toPx()))
                    drawCircle(color.copy(if (active) 1f else .65f),if (active) 4.dp.toPx() else 3.dp.toPx(),end)
                }
                listener(center,ink)
            }
            Text("播放窗口",Modifier.align(Alignment.TopCenter),color = secondary,fontSize = 12.sp)
            Box(Modifier.align(Alignment.TopCenter).padding(top = 19.dp).width(78.dp).height(2.dp)
                .background(ink.copy(.44f),RoundedCornerShape(2.dp)))
            for (speaker in speakers) {
                val anchor = plot.label(speaker)
                val playing = current == speaker
                val active = speaker in control.targets
                val shape = RoundedCornerShape(16.dp)
                val color = if (active || playing) accent else ink
                Box(Modifier.offset((anchor.x-28).dp,(anchor.y-20).dp).size(56.dp,40.dp)
                    .semantics { contentDescription = "试听${speaker.label}" }
                    .target(shape) { select(speaker) }.padding(horizontal = 1.dp,vertical = 4.dp)
                    .background(when { playing -> accent; active -> accent.copy(.13f); else -> ink.copy(.055f) },shape)
                    .border(1.dp,if (active) accent.copy(.55f) else Color.Transparent,shape),
                    contentAlignment = Alignment.Center) {
                    Text(speaker.label,fontSize = 14.sp,maxLines = 1,fontWeight = FontWeight.Medium,
                        color = if (playing) Color.White else color)
                }
            }
        }
    }
}

private fun DrawScope.listener(center: Offset, ink: Color) {
    val u = 1.dp.toPx()
    drawCircle(ink.copy(.09f),20*u,center)
    drawCircle(ink.copy(.8f),9*u,center)
    for (side in listOf(-1,1)) {
        val ear = center+Offset(side*11.5f*u,0f)
        drawLine(ink.copy(.8f),ear-Offset(0f,2*u),ear+Offset(0f,2*u),3*u,StrokeCap.Round)
    }
    drawPath(Path().apply {
        moveTo(center.x,center.y-17*u)
        lineTo(center.x-4*u,center.y-11*u)
        lineTo(center.x+4*u,center.y-11*u)
        close()
    },ink)
}
