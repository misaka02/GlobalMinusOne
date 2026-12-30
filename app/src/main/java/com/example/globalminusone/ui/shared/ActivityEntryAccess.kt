package com.example.globalminusone.ui.shared

import android.content.Context
import com.example.globalminusone.core.ports.ActivityEntryRequests
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner

/** Resolves the Layer-5 [ActivityEntryRequests] port from any UI context without importing root classes. */
internal fun Context.activityEntryRequestsOrNull(): ActivityEntryRequests? =
    (applicationContext as? ActivityEntryRequestsOwner)?.activityEntryRequests
        ?: (this as? ActivityEntryRequestsOwner)?.activityEntryRequests
