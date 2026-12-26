package ink.tooru.bicobico.content

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.BasicAlertDialog
import ink.tooru.bicobico.R

@Composable
internal fun ThemeGuideDialog(guide: ThemeGuideState) {
    BasicAlertDialog(onDismissRequest = guide::continueToApp) {
        Column(Modifier.width(640.dp).themeSurface().verticalScroll(rememberScrollState()).padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("选择主题",color = primary,fontSize = 25.sp,fontWeight = FontWeight.Bold)
            Text("点击预览，之后可在「我的」的设置中更改",Modifier.padding(top = 6.dp,bottom = 18.dp),
                color = secondary,fontSize = 16.sp,textAlign = TextAlign.Center)
            Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ThemeCard(ThemeMode.DAY,"亮色",guide)
                ThemeCard(ThemeMode.NIGHT,"暗色",guide)
                ThemeCard(ThemeMode.AUTO,"自动",guide)
            }
            Text(automaticThemeHint(),Modifier.padding(vertical = 16.dp),color = secondary,
                fontSize = 15.sp,textAlign = TextAlign.Center)
            Action("继续",selected = guide.selected != null,enabled = guide.selected != null,
                modifier = Modifier.width(180.dp),onClick = guide::continueToApp)
        }
    }
}

@Composable
private fun RowScope.ThemeCard(mode: ThemeMode, label: String, guide: ThemeGuideState) {
    val active = guide.selected == mode
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.weight(1f).background(if (active) pink.copy(.10f) else primary.copy(.05f),shape)
        .border(if (active) 2.dp else 1.dp,if (active) pink else primary.copy(.12f),shape)
        .choiceTarget(active,shape) { guide.choose(mode) }.padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(658f/396f).clip(RoundedCornerShape(13.dp))) {
            Image(painterResource(if (mode == ThemeMode.NIGHT) R.drawable.guide_theme_night else R.drawable.guide_theme_day),
                null,Modifier.matchParentSize(),contentScale = ContentScale.Crop)
            if (mode == ThemeMode.AUTO) {
                Image(painterResource(R.drawable.guide_theme_night),null,Modifier.matchParentSize().drawWithContent {
                    clipRect(left = size.width / 2) { this@drawWithContent.drawContent() }
                },contentScale = ContentScale.Crop)
            }
        }
        Row(Modifier.padding(top = 12.dp,bottom = 5.dp),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Icon(painterResource(mode.icon),null,Modifier.size(21.dp),tint = if (active) pink else secondary)
            Text(label,color = primary,fontSize = 18.sp,fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
        }
    }
}
