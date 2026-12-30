package com.maisonchahyn.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.maisonchahyn.app.R

/** Matière commune à tous les widgets : laque grenat et liseré argenté (voir aussi widget_laque / widget_lisere). */
@Composable
fun CarteLaque(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val forme = RoundedCornerShape(28.dp)
    Box(modifier.clip(forme)) {
        Image(painterResource(R.drawable.widget_laque), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        content()
        Box(Modifier.matchParentSize().border(1.5.dp, Color(0xB8EBE6E2), forme))
    }
}

/** La ligne lumineuse, comme le bandeau de feux arrière. */
@Composable
fun LigneFeu() {
    Box(
        Modifier.width(72.dp).height(3.dp).clip(RoundedCornerShape(2.dp))
            .background(Brush.horizontalGradient(listOf(Color(0xFFFFE4E6), Color(0xFFFF5266), Color(0x00FF5266))))
    )
}
