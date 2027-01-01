package ink.tooru.bicobico.content

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.BasicAlertDialog
import ink.tooru.bicobico.R

internal enum class GestureGuidePage { CHOOSE, SETTINGS, PRACTICE }

@Composable
internal fun GestureModeDialog(page: GestureGuidePage, input: GuideInput, choose: (GestureMode) -> Unit, resume: () -> Unit) {
    BasicAlertDialog(onDismissRequest = resume) {
        BoxWithConstraints(Modifier.width(448.dp).observeGuideInput(input).themeSurface()) {
            // Portrait video limits the dialog width even when the headset display is wide.
            val compact = maxWidth < 400.dp * LocalDensity.current.fontScale
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(
                horizontal = if (compact) 12.dp else 20.dp,vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (page == GestureGuidePage.CHOOSE) {
                    Text("选择手势模式",color = primary,fontSize = 24.sp,fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max),horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ModeCard(GestureMode.TRADITIONAL,"像手机一样滑动\n简单，易误触",compact,choose)
                        ModeCard(GestureMode.WHEEL,"长按后拖动\n专为防误触设计",compact,choose)
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("可在播放设置的「其他设置」中切换",color = secondary,
                        textAlign = TextAlign.Center,fontSize = if (compact) 15.sp else 16.sp)
                } else {
                    Text("已选择传统模式",color = primary,fontSize = 26.sp,fontWeight = FontWeight.Bold)
                    Text("想换成轮盘模式？按以下三步切换",color = secondary,fontSize = 17.sp,
                        modifier = Modifier.padding(top = 6.dp,bottom = 12.dp))
                    SettingsStep(1,"点底栏右侧的齿轮") {
                        Row(Modifier.padding(start = 38.dp).heightIn(min = 40.dp),
                            verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(painterResource(R.drawable.ic_player_gear),null,Modifier.size(20.dp),tint = primary)
                            Text("播放与弹幕设置",color = primary,fontSize = 15.sp)
                        }
                    }
                    SettingsStep(2,"在顶部选「其他设置」",
                        R.drawable.guide_tabs,Rect(196f,4f,315f,62f))
                    SettingsStep(3,"在「手势操作模式」选轮盘",
                        R.drawable.guide_modes,Rect(267f,8f,422f,75f))
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GuideButton("试试轮盘",false,Modifier.weight(1f)) { choose(GestureMode.WHEEL) }
                        GuideButton("继续播放",true,Modifier.weight(1f),resume)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ModeCard(mode: GestureMode, description: String, compact: Boolean, choose: (GestureMode) -> Unit) {
    val wheel = mode == GestureMode.WHEEL
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.weight(1f).fillMaxHeight()) {
        Column(Modifier.padding(top = 12.dp).fillMaxSize()
            .background(if (wheel) pink.copy(alpha = .08f) else primary.copy(alpha = .05f),shape)
            .border(if (wheel) 2.dp else 1.dp,if (wheel) pink else primary.copy(alpha = .12f),shape)
            .target(shape) { choose(mode) }.padding(if (compact) 8.dp else 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(mode.label,color = primary,fontSize = if (compact) 19.sp else 21.sp,fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 10.dp,bottom = 10.dp))
            ModePreview(wheel,compact)
            Text(description,Modifier.padding(vertical = 12.dp),color = secondary,textAlign = TextAlign.Center,
                fontSize = if (compact) 15.sp else 16.sp,lineHeight = 22.sp)
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth().background(if (wheel) GuideAccent else primary.copy(alpha = .1f),CircleShape)
                .heightIn(min = 44.dp),contentAlignment = Alignment.Center) {
                Text("选择" + mode.label,color = if (wheel) Color.White else primary,textAlign = TextAlign.Center,
                    fontSize = 16.sp,fontWeight = FontWeight.Bold)
            }
        }
        if (wheel) Text("推荐",color = Color.White,fontSize = 14.sp,lineHeight = 18.sp,fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopCenter).background(GuideAccent,CircleShape).padding(12.dp,3.dp))
    }
}

@Composable
private fun ModePreview(wheel: Boolean, compact: Boolean) {
    Box(Modifier.fillMaxWidth().aspectRatio(if (compact) 1.32f else 1.8f).clip(RoundedCornerShape(14.dp))) {
        Image(painterResource(if (wheel) R.drawable.guide_wheel else R.drawable.guide_touch),
            null,Modifier.matchParentSize(),contentScale = ContentScale.Crop)
        if (wheel) return@Box
        val size = if (compact) 14.sp else 16.sp
        Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)),
            verticalArrangement = Arrangement.SpaceEvenly,
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceEvenly) {
                Text("↕ 亮度",color = Color.White,fontSize = size,fontWeight = FontWeight.Bold)
                Text("音量 ↕",color = Color.White,fontSize = size,fontWeight = FontWeight.Bold)
            }
            Text("←  进度  →",color = Color.White,fontSize = size,fontWeight = FontWeight.Bold)
        }
    }
}

internal val GuideAccent = Color(0xFFC72D60)

@Composable
internal fun GuideButton(label: String, highlighted: Boolean, modifier: Modifier = Modifier, click: () -> Unit) {
    Box(modifier.height(46.dp).background(if (highlighted) GuideAccent else primary.copy(alpha = .1f),CircleShape)
        .target(CircleShape,click).padding(horizontal = 12.dp),contentAlignment = Alignment.Center) {
        Text(label,color = if (highlighted) Color.White else primary,fontSize = 16.sp,fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SettingsStep(number: Int, title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).background(primary.copy(alpha = .06f),RoundedCornerShape(16.dp))
        .padding(12.dp,9.dp),verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(28.dp).background(GuideAccent,CircleShape),contentAlignment = Alignment.Center) {
                Text(number.toString(),color = Color.White,fontWeight = FontWeight.Bold,fontSize = 17.sp)
            }
            Text(title,color = primary,fontWeight = FontWeight.Bold,fontSize = 17.sp)
        }
        content()
    }
}

// Coordinates refer to the original screenshot pixels. Draw the rings after scaling the image.
@Composable
private fun SettingsStep(number: Int, title: String, image: Int, focus: Rect) {
    SettingsStep(number,title) {
        val shot = painterResource(image)
        val source = shot.intrinsicSize
        Image(shot,title,Modifier.padding(start = 38.dp).width(304.dp).aspectRatio(source.width/source.height)
            .clip(RoundedCornerShape(10.dp)).drawWithContent {
                drawContent()
                val scale = size.width/source.width
                val bounds = Size(focus.width*scale,focus.height*scale)
                drawRoundRect(GuideAccent,Offset(focus.left*scale,focus.top*scale),bounds,
                    CornerRadius(bounds.height/2),style = Stroke(3.dp.toPx()))
            })
    }
}
