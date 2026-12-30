package com.maisonchahyn.app.mots

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maisonchahyn.app.ui.CarteLaque
import com.maisonchahyn.app.ui.LigneFeu
import kotlinx.coroutines.delay
import java.time.LocalDate

/** Le mot du jour dans l'appli et sur l'écran d'accueil Maison (même dessin que le widget One UI). */
@Composable
fun MotCard(modifier: Modifier = Modifier, avecExemple: Boolean = false) {
    val jour by produceState(LocalDate.now()) {
        while (true) {
            value = LocalDate.now()
            delay(30_000)
        }
    }
    val mot = MotsDuJour.du(jour)
    val doux = Color.White.copy(alpha = 0.92f)
    CarteLaque(modifier.fillMaxWidth().height(if (avecExemple) 220.dp else 170.dp)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text("Mot du jour", color = doux, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(mot.nature, color = doux, fontSize = 13.sp, lineHeight = 16.sp)
            }
            Text(mot.mot, color = Color.White, fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LigneFeu()
            Spacer(Modifier.height(6.dp))
            Text(mot.sens, color = Color.White, fontSize = 15.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (avecExemple) {
                Spacer(Modifier.height(6.dp))
                Text("« ${mot.exemple} »", color = Color.White.copy(alpha = 0.9f), fontSize = 14.sp, lineHeight = 18.sp, fontStyle = FontStyle.Italic, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.weight(1f))
            val pastille = RoundedCornerShape(14.dp)
            Text(
                "Au lieu de : ${mot.auLieuDe}", color = Color.White, fontSize = 13.sp, lineHeight = 17.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(pastille).background(Color(0xDB100C0D))
                    .border(1.dp, Color(0x4DEBE6E2), pastille)
                    .padding(horizontal = 11.dp, vertical = 4.dp)
            )
        }
    }
}
