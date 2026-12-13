package com.mylibrary.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.RemoteViews
import com.mylibrary.MainActivity
import com.mylibrary.R
import com.mylibrary.core.domain.model.Book
import com.mylibrary.core.domain.model.ReadingPosition
import com.mylibrary.core.domain.repository.LibraryRepository
import com.mylibrary.core.domain.repository.ReadingProgressRepository
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The "continue reading" home-screen widget (PLAN Phase 1.8): cover, title and progress of the
 * most recently read book, opening it at the saved place on tap.
 *
 * Deliberately a platform `RemoteViews` widget rather than Glance: it needs no new dependency,
 * no INTERNET (the core app must never gain one — PLAN §1.1), and it opens the book through the
 * app's own persisted SAF grant, so it works after a reboot with no re-grant dance. The one
 * refresh trigger is [refreshAll], called by the app when a position is saved; the platform
 * timer (30 minutes) is the backstop.
 */
@AndroidEntryPoint
class ContinueReadingWidget : AppWidgetProvider() {

    @Inject
    lateinit var libraryRepository: LibraryRepository

    @Inject
    lateinit var progressRepository: ReadingProgressRepository

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val views = buildViews(context)
                for (widgetId in appWidgetIds) {
                    appWidgetManager.updateAppWidget(widgetId, views)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun buildViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_continue_reading)
        val latest = progressRepository.observeAllPositions().first()
            .maxByOrNull { it.updatedAt }
        val book = latest?.let { progressRepositoryBook(latest) }

        if (book == null || latest == null) {
            views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_empty))
            views.setTextViewText(R.id.widget_author, "")
            views.setProgressBar(R.id.widget_progress, 100, 0, false)
            views.setTextViewText(R.id.widget_percent, "")
            views.setOnClickPendingIntent(
                R.id.widget_root,
                activityPendingIntent(context, Intent(context, MainActivity::class.java)),
            )
            return views
        }

        views.setTextViewText(R.id.widget_title, book.title)
        views.setTextViewText(R.id.widget_author, book.author.orEmpty())
        val percent = (latest.percent * 100).toInt().coerceIn(0, 100)
        views.setProgressBar(R.id.widget_progress, 100, percent, false)
        views.setTextViewText(
            R.id.widget_percent,
            String.format(Locale.ROOT, "%d%%", percent),
        )
        book.coverPath?.let { path ->
            loadCoverBitmap(path)?.let { views.setImageViewBitmap(R.id.widget_cover, it) }
        }
        views.setOnClickPendingIntent(
            R.id.widget_root,
            activityPendingIntent(context, openBookIntent(context, book)),
        )
        return views
    }

    private suspend fun progressRepositoryBook(position: ReadingPosition): Book? =
        libraryRepository.getBook(position.bookId)

    private fun openBookIntent(context: Context, book: Book): Intent =
        Intent(Intent.ACTION_VIEW).apply {
            component = ComponentName(context, MainActivity::class.java)
            data = Uri.parse(book.uri)
            type = book.format.mimeTypes.firstOrNull()
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    private fun activityPendingIntent(context: Context, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun loadCoverBitmap(path: String): android.graphics.Bitmap? = runCatching {
        val file = File(path)
        if (!file.canRead()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val sample = generateSequence(1) { it * 2 }
            .first { bounds.outWidth / it <= COVER_MAX_WIDTH_PX || bounds.outWidth <= 0 }
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    companion object {
        private const val REQUEST_CODE = 4101
        private const val COVER_MAX_WIDTH_PX = 240

        /**
         * Refreshes every placed widget instance. Called from the app when a reading position is
         * saved, so the widget tracks the reader without waiting for the platform timer.
         */
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, ContinueReadingWidget::class.java)
            val intent = Intent(context, ContinueReadingWidget::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_IDS,
                    manager.getAppWidgetIds(component),
                )
            }
            context.sendBroadcast(intent)
        }
    }
}
