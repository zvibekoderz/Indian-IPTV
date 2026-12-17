package com.indian.iptv.data.remotecontrol

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/** One launchable Android TV/phone activity exposed to the paired remote. */
data class InstalledApp(
    val packageName: String,
    val activityName: String,
    val label: String,
)

/** Lists launchable apps without the broad QUERY_ALL_PACKAGES permission. */
fun installedApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val queries = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
    return queries.flatMap { category ->
        val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
        runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
    }.mapNotNull { resolved ->
        val activity = resolved.activityInfo ?: return@mapNotNull null
        val packageName = activity.packageName ?: return@mapNotNull null
        val activityName = activity.name ?: return@mapNotNull null
        InstalledApp(
            packageName = packageName,
            activityName = activityName,
            label = resolved.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
                ?: packageName,
        )
    }.distinctBy { "${it.packageName}/${it.activityName}" }
        .sortedWith(compareBy<InstalledApp> { it.label.lowercase() }.thenBy { it.packageName })
}

/** Opens the exact component returned by [installedApps], including TV-only apps. */
fun launchInstalledApp(context: Context, packageName: String): Boolean {
    val app = installedApps(context).firstOrNull { it.packageName == packageName } ?: return false
    val intent = Intent(Intent.ACTION_MAIN)
        .setClassName(app.packageName, app.activityName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    Handler(Looper.getMainLooper()).post {
        runCatching { context.startActivity(intent) }
    }
    return true
}
