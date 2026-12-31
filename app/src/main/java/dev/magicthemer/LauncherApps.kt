package dev.magicthemer

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import dev.magicthemer.icons.AppCategory
import dev.magicthemer.theme.PackUpdate

internal fun Context.discoverApps(): List<ApplicationTarget> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val rows = if (Build.VERSION.SDK_INT >= 33) packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    else { @Suppress("DEPRECATION") packageManager.queryIntentActivities(intent, 0) }
    // The query already omits disabled components. ActivityInfo.enabled is only the
    // manifest default, so it would hide launcher aliases enabled at runtime, the
    // usual way apps switch icons, and those apps would never be counted.
    val kinds = mediaCategories()
    return rows.filter { it.activityInfo?.applicationInfo?.enabled == true }
        .groupBy { it.activityInfo.packageName }.map { (pkg, matches) ->
            val info = matches.first().activityInfo
            ApplicationTarget(pkg, info.applicationInfo.loadLabel(packageManager).toString(), matches.map { it.activityInfo.name }.distinct(),
                iconResourcePackage(info), declaredCategories(info.applicationInfo) + kinds[pkg].orEmpty(),
                systemApp = info.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0)
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

private fun declaredCategories(info: ApplicationInfo): Set<AppCategory> {
    @Suppress("DEPRECATION")
    val game = info.flags and ApplicationInfo.FLAG_IS_GAME != 0
    return setOfNotNull(AppCategory.fromAndroid(info.category), AppCategory.GAMES.takeIf { game })
}

/** Media players reveal their kind through the intents they handle, even without a declared category. */
private fun Context.mediaCategories(): Map<String, Set<AppCategory>> {
    fun activities(intent: Intent) = if (Build.VERSION.SDK_INT >= 33) packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        else { @Suppress("DEPRECATION") packageManager.queryIntentActivities(intent, 0) }
    fun viewers(type: String) = runCatching {
        activities(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://$packageName/media"), type))
            .mapNotNullTo(hashSetOf()) { it.activityInfo?.packageName }
    }.getOrDefault(emptySet())
    val browsers = runCatching {
        val intent = Intent("android.media.browse.MediaBrowserService")
        (if (Build.VERSION.SDK_INT >= 33) packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
        else { @Suppress("DEPRECATION") packageManager.queryIntentServices(intent, 0) }).mapNotNullTo(hashSetOf()) { it.serviceInfo?.packageName }
    }.getOrDefault(emptySet())
    val video = viewers("video/*")
    val result = HashMap<String, MutableSet<AppCategory>>()
    video.forEach { result.getOrPut(it) { hashSetOf() } += AppCategory.VIDEO }
    // A player that opens both is usually a video player; audio-only handlers and media browsers play music.
    (viewers("audio/*") - video + browsers).forEach { result.getOrPut(it) { hashSetOf() } += AppCategory.MUSIC }
    return result
}

/** The package HONOR's theme engine compares with the installed package; null if unknown. */
private fun Context.iconResourcePackage(info: ActivityInfo): String? {
    val icon = info.iconResource
    // Only the app's own resource table can carry a renamed package.
    if (icon == 0 || icon ushr 24 != 0x7f) return null
    return runCatching { packageManager.getResourcesForApplication(info.applicationInfo).getResourcePackageName(icon) }.getOrNull()
}

internal fun Context.installedSince(apps: List<ApplicationTarget>, savedAt: Long): Set<String> =
    PackUpdate.sinceSaved(apps.map { it.packageName }, savedAt) { pkg ->
        runCatching { packageManager.getPackageInfo(pkg, 0).firstInstallTime }.getOrNull()
    }
