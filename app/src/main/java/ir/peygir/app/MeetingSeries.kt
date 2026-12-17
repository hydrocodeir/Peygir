package ir.peygir.app

enum class MeetingScope(val label: String) {
    SINGLE("فقط این جلسه"),
    FOLLOWING("این جلسه و جلسه‌های بعدی"),
    ALL("همهٔ جلسات")
}

internal val Meeting.scheduledDate get() = seriesDate ?: date

internal fun Meeting.recurrenceTargets(meetings: List<Meeting>, scope: MeetingScope): List<Meeting> {
    val group = series
    if (group == null || scope == MeetingScope.SINGLE) return listOf(this)
    return meetings.filter {
        it.series == group && (scope == MeetingScope.ALL || it.scheduledDate >= scheduledDate)
    }
}

internal fun Meeting.applySeriesEdit(original: Meeting, draft: Meeting): Meeting {
    val newDate = date + (draft.date - original.date)
    require(newDate in WidgetDays.min..WidgetDays.max) {"تاریخ جدید یکی از جلسات خارج از بازهٔ تقویم است."}
    return copy(
        title = if (draft.title != original.title) draft.title else title,
        date = newDate,
        seriesDate = if (series != null && newDate != date) scheduledDate else seriesDate,
        notes = if (draft.notes != original.notes) draft.notes else notes,
        start = if (draft.start != original.start || draft.end != original.end) draft.start else start,
        end = if (draft.start != original.start || draft.end != original.end) draft.end else end,
        location = if (draft.location != original.location) draft.location else location,
        attendees = if (draft.attendees != original.attendees) draft.attendees else attendees,
        guests = if (draft.guests != original.guests) draft.guests else guests,
        reserved = if (draft.reserved != original.reserved) draft.reserved else reserved,
        alertMinutes = if (draft.alertMinutes != original.alertMinutes) draft.alertMinutes else alertMinutes,
    )
}
