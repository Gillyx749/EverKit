package app.everkit.data

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import app.everkit.MainActivity
import app.everkit.R
import app.everkit.core.TaskFile
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Android home screen widgets. The to-do list is kept as a small copy, so a widget never has to open the vault. */
object Widgets {
    const val CAPTURE = "app.everkit.CAPTURE"
    const val NEW_TASK = "app.everkit.NEW_TASK"
    private const val ROWS = 8
    private const val KEPT = 40

    internal fun open(c: Context, action: String?, id: String? = null): PendingIntent = PendingIntent.getActivity(c, 0,
        Intent(c, MainActivity::class.java).setAction(action).putExtra(Reminders.ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun show(c: Context, tasks: List<TaskFile>) {
        val next = tasks.map { it.task }.filter { !it.done && it.trashedAt == null && it.due != null }.sortedWith(compareBy({ it.due }, { it.remind }, { -it.priority.ordinal })).take(KEPT)
        val json = JSONArray(next.map { JSONObject().put("id", it.id).put("title", it.title).put("due", it.due.toString()) }).toString()
        val prefs = c.getSharedPreferences("widget", Context.MODE_PRIVATE)
        if (prefs.getString("tasks", null) == json) return
        prefs.edit().putString("tasks", json).apply()
        val manager = AppWidgetManager.getInstance(c) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(c, TaskWidget::class.java))
        if (ids.isNotEmpty()) manager.updateAppWidget(ids, tasks(c, json))
    }

    internal fun tasks(c: Context, json: String = c.getSharedPreferences("widget", Context.MODE_PRIVATE).getString("tasks", null) ?: "[]"): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.widget_tasks)
        val list = JSONArray(json); val today = LocalDate.now()
        v.removeAllViews(R.id.rows)
        v.setViewVisibility(R.id.empty, if (list.length() == 0) View.VISIBLE else View.GONE)
        v.setOnClickPendingIntent(R.id.title, open(c, Intent.ACTION_MAIN)); v.setOnClickPendingIntent(R.id.empty, open(c, Intent.ACTION_MAIN))
        v.setOnClickPendingIntent(R.id.add, open(c, NEW_TASK))
        for (i in 0 until minOf(ROWS, list.length())) {
            val o = list.getJSONObject(i); val id = o.getString("id"); val due = LocalDate.parse(o.getString("due"))
            val row = RemoteViews(c.packageName, R.layout.widget_task_row)
            row.setTextViewText(R.id.name, o.getString("title"))
            row.setTextViewText(R.id.`when`, when {
                due < today -> "Overdue"; due == today -> "Today"; due == today.plusDays(1) -> "Tomorrow"
                else -> due.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
            })
            row.setContentDescription(R.id.done, "Mark ${o.getString("title")} done")
            row.setOnClickPendingIntent(R.id.open, open(c, "${Reminders.OPEN_TASK}:$id", id))
            row.setOnClickPendingIntent(R.id.done, Reminders.doneIntent(c, id))
            v.addView(R.id.rows, row)
        }
        return v
    }
}

class CaptureWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, manager: AppWidgetManager, ids: IntArray) = manager.updateAppWidget(ids, RemoteViews(c.packageName, R.layout.widget_capture).apply {
        setOnClickPendingIntent(R.id.capture, Widgets.open(c, Widgets.CAPTURE)); setOnClickPendingIntent(R.id.task, Widgets.open(c, Widgets.NEW_TASK))
    })
}

/** Android refreshes it every half hour, which moves "Tomorrow" to "Today" after midnight. */
class TaskWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, manager: AppWidgetManager, ids: IntArray) = manager.updateAppWidget(ids, Widgets.tasks(c))
}

class CaptureTile : TileService() {
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() = unlockAndRun {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(Widgets.open(this, Widgets.CAPTURE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(Intent(this, MainActivity::class.java).setAction(Widgets.CAPTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
