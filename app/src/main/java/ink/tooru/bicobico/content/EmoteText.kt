package ink.tooru.bicobico.content

import androidx.compose.foundation.text.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.launch
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import ink.tooru.bicobico.data.BulletInk
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Icon
import ink.tooru.bicobico.R
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.PicoTheme
import ink.tooru.bicobico.player.Playback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

internal val vipOutline = Brush.horizontalGradient(listOf(SakuraPink,Color(0xFF308BCD)))
internal val BulletInk.colored: Boolean get() = rgb != null && rgb in 0 until 0xffffff
internal fun BulletInk.foreground(default: Color): Color =
    if (colored) Color(rgb!! or 0xff000000.toInt()) else default

@Composable
internal fun EmoteText(body: String, icons: Map<String,String>, font: Int, line: Int, lines: Int = Int.MAX_VALUE,
                       author: String = "", authorId: Long = 0, mentions: Map<String,Long> = emptyMap(),
                       player: Playback? = null, textColor: Color = primary, linkTitles: Map<String,String>? = null,
                       selectable: Boolean = false, authorIsUploader: Boolean = false, ink: BulletInk = BulletInk(),
                       onExpand: (() -> Unit)? = null) {
    val foreground = ink.foreground(textColor)
    val detectLinks = linkTitles != null
    val duration = if (player != null && !player.live && player.ready) player.duration else 0L
    val links = remember(body,detectLinks) { if (detectLinks) webLinks(body) else emptyList() }
    fun overlapsLink(range: IntRange) = links.any { it.range.first <= range.last && range.first <= it.range.last }
    val times = remember(body,duration,links) { videoTimes(body,duration).filterNot { overlapsLink(it.range) } }
    val plain = !ink.gradient && icons.isEmpty() && author.isBlank() && mentions.isEmpty() && times.isEmpty() && links.isEmpty()
    if (plain && onExpand == null) {
        if (selectable) SelectableBody(AnnotatedString(body),
            PicoTheme.typography.bodyMedium.copy(color = foreground,fontSize = font.sp,lineHeight = line.sp),lines)
        else Text(body,fontSize = font.sp,lineHeight = line.sp,color = foreground,maxLines = lines,overflow = TextOverflow.Ellipsis)
        return
    }
    val people = remember(author,authorId,mentions) {
        buildMap {
            if (author.isNotBlank()) put("sender",author to authorId)
            mentions.forEach { (name,mid) -> put("mention:$name",name to mid) }
        }
    }
    val annotated = remember(body,icons,author,mentions,times,links) {
        buildAnnotatedString {
            if (author.isNotBlank()) appendInlineContent("sender",author)
            val keys = (icons.keys + mentions.keys).filter(String::isNotEmpty).sortedByDescending { it.length }
            var start = 0
            val targets = (times.map { it.range to "time:${it.range.first}" } +
                links.map { it.range to "link:${it.range.first}" }).sortedBy { it.first.first }
            var index = 0
            fun appendUntil(end: Int) {
                while (index < targets.size && targets[index].first.first < end) {
                    val (range,key) = targets[index++]
                    if (range.first < start || range.last >= end) continue
                    append(body.substring(start,range.first))
                    appendInlineContent(key,body.substring(range))
                    start = range.last + 1
                }
                append(body.substring(start,end))
            }
            if (keys.isNotEmpty()) {
                val regex = Regex(keys.joinToString("|") { key ->
                    if (key in mentions) Regex.escape(key)+"(?![\\p{L}\\p{N}_-])" else Regex.escape(key)
                })
                regex.findAll(body).forEach { m ->
                    if (overlapsLink(m.range)) return@forEach
                    appendUntil(m.range.first)
                    appendInlineContent(if (m.value in mentions) "mention:${m.value}" else m.value,m.value)
                    start = m.range.last + 1
                }
            }
            appendUntil(body.length)
        }
    }
    val inline = icons.mapValuesTo(mutableMapOf()) { (key,url) ->
        InlineTextContent(Placeholder(line.sp,line.sp,PlaceholderVerticalAlign.TextCenter)) {
            // The inline placeholder already constrains the image size.
            var failed by remember(url) { mutableStateOf(false) }
            if (failed) Text(key,color = secondary,fontSize = 9.sp,maxLines = 2)
            else FocusImage(url,key,Modifier.fillMaxSize(),onError = { failed = true })
        }
    }
    if (people.isNotEmpty() || times.isNotEmpty() || links.isNotEmpty()) {
        // A real inline control gives PICO a separate gaze target inside the clickable thread preview.
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val visit = LocalCreator.current
        val owner = LocalSpaceOwner.current
        val style = PicoTheme.typography.bodyMedium.copy(fontSize = font.sp,lineHeight = line.sp,fontWeight = FontWeight.SemiBold)
        links.forEach { link ->
            val supplied = link.suppliedTitle(linkTitles)
            val label = key(link.url,supplied) {
                val title by produceState(supplied) {
                    if (supplied.isNullOrBlank()) value = pageTitle(link.url)
                }
                link.label(title)
            }
            val pixels = measurer.measure(label,style,softWrap = false,maxLines = 1).size.width
            val iconSize = with(density) { style.fontSize.toDp() }
            val width = with(density) { (pixels.toDp() + iconSize + LinkGap + 12.dp).coerceAtMost(212.dp).toSp() }
            inline["link:${link.range.first}"] = InlineTextContent(Placeholder(width,line.sp,PlaceholderVerticalAlign.TextCenter)) {
                WebLinkTarget(label,link,style,iconSize)
            }
        }
        if (player != null) times.forEach { time ->
            val label = body.substring(time.range)
            val pixels = measurer.measure(label,style,softWrap = false,maxLines = 1).size.width
            val width = with(density) { (pixels.toDp() + 12.dp).toSp() }
            inline["time:${time.range.first}"] = InlineTextContent(Placeholder(width,line.sp,PlaceholderVerticalAlign.TextCenter)) {
                Box(Modifier.fillMaxSize().semantics { contentDescription = "跳转到 $label" }
                    .textTarget { if (time.millis <= player.duration) player.seek(time.millis) },
                    contentAlignment = Alignment.Center) {
                    Text(label,style = style,color = accent,maxLines = 1)
                }
            }
        }
        people.forEach { (key,person) ->
            val (label,mid) = person
            val pixels = measurer.measure(label,style,softWrap = false,maxLines = 1).size.width
            val badge = key == "sender" && authorIsUploader
            val width = with(density) {
                val extra = if (badge) 18.sp.toDp() + 14.dp else 0.dp
                ((pixels.toDp().value.coerceIn(24f,144f)+13f).dp + extra).toSp()
            }
            inline[key] = InlineTextContent(Placeholder(width,line.sp,PlaceholderVerticalAlign.TextCenter)) {
                val modifier = Modifier.fillMaxSize()
                Row(if (canVisitCreator(mid,owner)) modifier.textTarget { visit(mid) } else modifier,
                    verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label,Modifier.weight(1f,fill = false),style = style,color = accent,
                        maxLines = 1,overflow = TextOverflow.Ellipsis)
                    if (badge) UploaderBadge()
                }
            }
        }
    }
    val style = if (plain) PicoTheme.typography.bodyMedium.copy(color = foreground,fontSize = font.sp,lineHeight = line.sp)
        else TextStyle(color = foreground,fontSize = font.sp,lineHeight = line.sp)
    if (onExpand != null) CollapsedBody(annotated,style,lines,inline,onExpand)
    else if (selectable) SelectableBody(annotated,style,lines,inline,ink.gradient)
    else if (ink.gradient) {
        var layout by remember(annotated) { mutableStateOf<TextLayoutResult?>(null) }
        BasicText(annotated,style = style,inlineContent = inline,maxLines = lines,overflow = TextOverflow.Ellipsis,
            onTextLayout = { layout = it },modifier = Modifier.drawBehind {
                layout?.let { drawText(it,brush = vipOutline,drawStyle = Stroke(2.dp.toPx())) }
            })
    } else BasicText(annotated,style = style,
        inlineContent = inline,maxLines = lines,overflow = TextOverflow.Ellipsis)
}

// Keep the disclosure in the same line layout as links, timestamps and text.
@Composable
private fun CollapsedBody(text: AnnotatedString, style: TextStyle, lines: Int,
                          inline: Map<String,InlineTextContent>, expand: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val placeholders = text.getStringAnnotations(0,text.length).mapNotNull { span ->
        inline[span.item]?.let { AnnotatedString.Range(it.placeholder,span.start,span.end) }
    }
    val width = with(LocalDensity.current) {
        (measurer.measure("… 展开",style,softWrap = false).size.width.toDp() + 10.dp).toSp()
    }
    val more = Placeholder(width,style.lineHeight,PlaceholderVerticalAlign.TextCenter)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val limit = Constraints(maxWidth = constraints.maxWidth)
        val end = remember(text,style,lines,placeholders,more,measurer,limit) {
            val full = measurer.measure(text,style,placeholders = placeholders,maxLines = lines,constraints = limit)
            if (!full.hasVisualOverflow) null else {
                val last = full.getLineEnd(full.lineCount - 1,visibleEnd = true)
                val units = BodySelection(text.text,placeholders.map { it.start until it.end })
                var cut = last
                while (cut > 0) {
                    val trial = text.subSequence(0,cut) + AnnotatedString("…")
                    val spans = placeholders.filter { it.end <= cut } + AnnotatedString.Range(more,cut,cut+1)
                    val result = measurer.measure(trial,style,placeholders = spans,maxLines = lines,constraints = limit)
                    if (!result.hasVisualOverflow && result.placeholderRects.last() != null) break
                    cut = units.unitAt(cut - 1).first
                }
                cut
            }
        }
        if (end == null) SelectableBody(text,style,lines,inline)
        else {
            val preview = buildAnnotatedString {
                append(text.subSequence(0,end))
                appendInlineContent("expand","…")
            }
            val button = InlineTextContent(more) {
                Row(Modifier.fillMaxSize().semantics { contentDescription = "展开简介" }.textTarget(expand),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("… ",style = style,maxLines = 1)
                    Text("展开",style = style,color = pink,maxLines = 1)
                }
            }
            Box(Modifier.clickable(onClick = expand)) {
                SelectableBody(preview,style,lines,inline + ("expand" to button))
            }
        }
    }
}

private val LinkGap = 3.dp

@Composable
private fun WebLinkTarget(label: String, link: WebLink, style: TextStyle, iconSize: androidx.compose.ui.unit.Dp) {
    val url = link.url
    val context = LocalContext.current
    val play = LocalCommunityPlay.current
    val visit = LocalCreator.current
    val scope = rememberCoroutineScope()
    var expanded by remember(url) { mutableStateOf(false) }
    fun notifyUser(message: String) = Toast.makeText(context,message,Toast.LENGTH_SHORT).show()
    fun copyLink() {
        try {
            val clipboard = requireNotNull(context.getSystemService(ClipboardManager::class.java))
            clipboard.setPrimaryClip(ClipData.newPlainText("链接",link.original))
            notifyUser("已复制链接")
        } catch (_: Exception) { notifyUser("系统剪贴板不可用") }
    }
    var resolving by remember(url) { mutableStateOf(false) }
    fun openLink() {
        if (resolving) return
        scope.launch {
            resolving = true
            try {
                link.follow(visit, { play(it,false) }, { expanded = true })
            } catch (_: java.io.IOException) {
                notifyUser("短链接解析失败，请重试或长按复制链接")
            } finally {
                resolving = false
            }
        }
    }
    Box(Modifier.fillMaxSize().semantics { contentDescription = url }
        .clip(RoundedCornerShape(7.dp)).spatialHoverEffect()
        .combinedClickable(role = Role.Button,onLongClickLabel = "复制链接",
            onLongClick = ::copyLink,onClick = ::openLink).padding(horizontal = 5.dp),
        contentAlignment = Alignment.CenterStart) {
        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(LinkGap)) {
            Icon(painterResource(R.drawable.ic_link),null,Modifier.size(iconSize),tint = accent)
            Text(label,style = style,color = accent,maxLines = 1,overflow = TextOverflow.Ellipsis)
        }
        if (expanded) PanelMenu(onDismissRequest = { expanded = false }) {
            Column(Modifier.width(224.dp).padding(9.dp),verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(link.original,Modifier.padding(horizontal = 14.dp,vertical = 8.dp),
                    color = secondary,fontSize = 13.sp,maxLines = 3,overflow = TextOverflow.Ellipsis)
                PopupAction("打开链接",R.drawable.ic_globe,featured = true) {
                    expanded = false
                    try {
                        val uri = Uri.parse(url).normalizeScheme()
                        context.startActivity(Intent(Intent.ACTION_VIEW,uri).apply {
                            selector = Intent(Intent.ACTION_VIEW,Uri.parse("${uri.scheme}:"))
                                .addCategory(Intent.CATEGORY_BROWSABLE)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    } catch (_: Exception) { notifyUser("无法打开浏览器，请复制链接") }
                }
                PopupAction("复制链接",R.drawable.ic_copy) {
                    expanded = false
                    copyLink()
                }
            }
        }
    }
}
