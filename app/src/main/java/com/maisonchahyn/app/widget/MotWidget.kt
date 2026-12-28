package com.maisonchahyn.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.maisonchahyn.app.MainActivity
import com.maisonchahyn.app.R
import com.maisonchahyn.app.mots.MotsDuJour
import java.time.LocalDate
import java.time.ZoneId

/** Widget « Mot du jour » : un mot soigné par jour, sur un coucher de soleil violet et rose. */
class MotWidget : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_NOUVEAU_JOUR, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, MotWidget::class.java))
                if (ids.isNotEmpty()) onUpdate(context, manager, ids)
            }
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, vue(context, manager.getAppWidgetOptions(id)))
        programmerMinuit(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        manager.updateAppWidget(id, vue(context, options))
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(alarme(context))
    }

    private fun vue(context: Context, options: Bundle): RemoteViews {
        val mot = MotsDuJour.du()
        // Taille en mode portrait, ramenée à une taille de texte normale (réglage « Taille de police »)
        val echelle = context.resources.configuration.fontScale.coerceAtLeast(1f)
        val hauteur = (options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 170) / echelle
        val largeur = (options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 300) / echelle
        val etroit = largeur < 230
        val bas = hauteur < 135

        val rv = RemoteViews(context.packageName, R.layout.widget_mot)
        rv.setTextViewText(R.id.mot_mot, mot.mot)
        rv.setTextViewText(R.id.mot_nature, mot.nature)
        rv.setTextViewText(R.id.mot_sens, mot.sens)
        rv.setTextViewText(R.id.mot_exemple, "« ${mot.exemple} »")
        rv.setTextViewText(R.id.mot_remplace, "Au lieu de : ${mot.auLieuDe}")

        rv.setViewVisibility(R.id.mot_entete, if (bas) View.GONE else View.VISIBLE)
        rv.setViewVisibility(R.id.mot_ligne, if (bas) View.GONE else View.VISIBLE)
        rv.setViewVisibility(R.id.mot_nature, if (etroit) View.GONE else View.VISIBLE)
        rv.setViewVisibility(R.id.mot_exemple, if (hauteur >= 230) View.VISIBLE else View.GONE)
        rv.setInt(R.id.mot_sens, "setMaxLines", if (hauteur < 172) 1 else if (etroit) 3 else 2)
        rv.setInt(R.id.mot_remplace, "setMaxLines", if (etroit && hauteur >= 190) 2 else 1)
        val d = context.resources.displayMetrics.density
        val h = ((if (etroit) 14 else 18) * d).toInt()
        val v = ((if (bas) 9 else 16) * d).toInt()
        rv.setViewPadding(R.id.mot_contenu, h, v, h, v)

        rv.setOnClickPendingIntent(
            android.R.id.background,
            PendingIntent.getActivity(
                context, 1,
                Intent(context, MainActivity::class.java).putExtra("tab", "ecran").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        return rv
    }

    /** Alarme inexacte (sans permission ni réveil du téléphone) ; la mise à jour horaire sert de filet. */
    private fun programmerMinuit(context: Context) {
        val minuit = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, minuit + 1000, alarme(context))
    }

    private fun alarme(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, MotWidget::class.java).setAction(ACTION_NOUVEAU_JOUR),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    companion object {
        private const val ACTION_NOUVEAU_JOUR = "com.maisonchahyn.app.NOUVEAU_JOUR"
    }
}
