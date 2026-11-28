package dev.koememo.phone.sessions.presentation

import android.content.Context
import dev.koememo.phone.R
import dev.koememo.phone.sessions.domain.isPhoneSession
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal enum class SessionSource(val label: Int) {
    ALL(R.string.source_all), PHONE(R.string.phone_source), WATCH(R.string.watch_source);

    fun includes(item: BrowserRow) = when (this) {
        ALL -> true
        PHONE -> item.file.isPhoneSession()
        WATCH -> !item.file.isPhoneSession()
    }
}

internal class SessionDates(private val context: Context) {
    private val locale = context.resources.configuration.locales[0]
    val time: DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
    private val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)

    fun heading(current: BrowserRow, previous: BrowserRow?): String? {
        val day = current.recordedAt?.toLocalDate()
        if (previous != null && previous.recordedAt?.toLocalDate() == day) return null
        if (day == null) return context.getString(R.string.date_unknown)
        val today = LocalDate.now()
        return when (day) {
            today -> context.getString(R.string.today)
            today.minusDays(1) -> context.getString(R.string.yesterday)
            else -> day.format(date)
        }
    }
}
