package com.omnitome.app.ui.remote

import com.omnitome.data.local.DeviceTitle
import com.omnitome.data.local.IndexedSourceBook
import com.omnitome.model.source.SourceIdentity

internal sealed class LibraryTitle(val id: String, val title: String, val series: String?, val position: Double?) {
    class Remote(val entry: IndexedSourceBook) : LibraryTitle(
        SourceIdentity.bookId(entry.summary.ref), entry.summary.title, entry.summary.seriesName, entry.summary.seriesPosition,
    )
    class Device(val entry: DeviceTitle) : LibraryTitle(entry.id, entry.title, entry.seriesName, entry.seriesPosition)
}
