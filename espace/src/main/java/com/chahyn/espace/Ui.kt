package com.chahyn.espace

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object AppState { val resumeTick = mutableIntStateOf(0) }

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

val Accent = Color(0xFF2EC4B6)
val IosGreen = Color(0xFF34C759)
val IosOrange = Color(0xFFFF9F0A)
val IosPink = Color(0xFFFF375F)
val IosTeal = Color(0xFF64D2FF)
val IosIndigo = Color(0xFF5E5CE6)
val TextDim = Color.White.copy(alpha = 0.68f)
val Bg = Brush.verticalGradient(listOf(Color(0xFF0B1A24), Color(0xFF07101A), Color(0xFF000000)))

@Composable
fun ScreenColumn(title: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState())
            .statusBarsPadding().navigationBarsPadding()
            .padding(horizontal = 16.dp).padding(top = 14.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(title, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
        if (subtitle != null) Text(subtitle, color = TextDim, fontSize = 15.sp)
        content()
    }
}

@Composable
fun GlassCard(title: String? = null, icon: ImageVector? = null, iconColor: Color = Accent, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color.White.copy(alpha = 0.08f)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (title != null) Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { IconBadge(icon, iconColor, 30); Spacer(Modifier.width(10.dp)) }
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        }
        content()
    }
}

@Composable
fun IconBadge(icon: ImageVector, color: Color, sizeDp: Int = 34) {
    Box(Modifier.size(sizeDp.dp).clip(RoundedCornerShape((sizeDp * 0.28f).dp)).background(color), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size((sizeDp * 0.6f).dp))
    }
}

@Composable
fun BodyText(text: String) = Text(text, color = TextDim, fontSize = 14.sp, lineHeight = 19.sp)

@Composable
fun SettingSwitch(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 16.sp)
            if (subtitle != null) Text(subtitle, color = TextDim, fontSize = 13.sp)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedTrackColor = IosGreen, checkedThumbColor = Color.White))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (id, label) ->
            val sel = id == selected
            Box(Modifier.clip(CircleShape).background(if (sel) Accent else Color.White.copy(alpha = 0.12f))
                .clickable { onSelect(id) }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text(label, color = Color.White, fontSize = 14.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.fillMaxWidth().height(52.dp).alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(26.dp))
        .background(Brush.horizontalGradient(listOf(Accent, Color(0xFF3A86FF))))
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.height(44.dp).alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(22.dp))
        .background(Color.White.copy(alpha = 0.14f)).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun ActionRow(icon: ImageVector, color: Color, title: String, subtitle: String? = null, done: Boolean? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, color)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) Text(subtitle, color = TextDim, fontSize = 13.sp, lineHeight = 17.sp)
        }
        when (done) {
            true -> Icon(Icons.Rounded.CheckCircle, null, tint = IosGreen)
            false -> Icon(Icons.Rounded.RadioButtonUnchecked, null, tint = Color.White.copy(alpha = 0.4f))
            null -> Icon(Icons.Rounded.ChevronRight, null, tint = Color.White.copy(alpha = 0.5f))
        }
    }
}
