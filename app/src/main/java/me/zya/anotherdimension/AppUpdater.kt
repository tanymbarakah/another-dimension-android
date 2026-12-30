package me.zya.anotherdimension

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Automatic GitHub Releases updater for Another Dimension.
 * Checks https://api.github.com/repos/tanymbarakah/another-dimension-android/releases/latest
 * on startup and prompts the user to download & install whenever a newer release is published.
 */
class AppUpdater(private val activity: Activity) {

    companion object {
        private const val GITHUB_LATEST_API =
            "https://api.github.com/repos/tanymbarakah/another-dimension-android/releases/latest"
        private const val GITHUB_RELEASES_PAGE =
            "https://github.com/tanymbarakah/another-dimension-android/releases/latest"
        private const val PREFS_NAME = "ad_updater_prefs"
        private const val KEY_SKIPPED_VERSION = "skipped_version"
    }

    data class ReleaseInfo(
        val version: String,
        val tagName: String,
        val title: String,
        val notes: String,
        val apkUrl: String?,
        val htmlUrl: String
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isChecking = false
    private var pendingInstallFile: File? = null

    fun getCurrentVersionName(): String {
        return try {
            val pInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
            pInfo.versionName?.trim().takeIf { !it.isNullOrEmpty() } ?: "1.1.0"
        } catch (_: Exception) {
            "1.1.0"
        }
    }

    /**
     * Call from Activity.onResume() so if the user just granted "Install unknown apps",
     * installation starts immediately without re-downloading.
     */
    fun resumePendingInstallIfPermitted() {
        val apk = pendingInstallFile ?: return
        if (!apk.exists()) {
            pendingInstallFile = null
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls()) {
            pendingInstallFile = null
            launchApkInstaller(apk)
        }
    }

    fun checkForUpdates(userInitiated: Boolean = false) {
        if (isChecking || activity.isFinishing || activity.isDestroyed) return
        isChecking = true

        if (userInitiated) {
            mainHandler.post {
                Toast.makeText(
                    activity,
                    activity.getString(R.string.update_checking),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        val currentVersion = getCurrentVersionName()

        executor.execute {
            try {
                val release = fetchLatestRelease(currentVersion)
                mainHandler.post {
                    isChecking = false
                    if (activity.isFinishing || activity.isDestroyed) return@post

                    if (release == null) {
                        if (userInitiated) {
                            Toast.makeText(
                                activity,
                                activity.getString(R.string.update_check_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        return@post
                    }

                    if (isNewerVersion(release.version, currentVersion)) {
                        val prefs = activity.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE)
                        val skipped = prefs.getString(KEY_SKIPPED_VERSION, null)
                        if (!userInitiated && skipped == release.version) {
                            // Still show automatically if user opens the app again? Wait: user asked that
                            // whenever an update arrives it should show automatically, so we never suppress
                            // across launches; only avoid duplicate dialogs within the same session.
                        }
                        showUpdateDialog(release, currentVersion)
                    } else if (userInitiated) {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.update_up_to_date, currentVersion),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (_: Exception) {
                mainHandler.post {
                    isChecking = false
                    if (userInitiated && !activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.update_check_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    private fun fetchLatestRelease(currentVersion: String): ReleaseInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(GITHUB_LATEST_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 9000
                readTimeout = 9000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "AnotherDimensionApp/$currentVersion")
            }

            if (conn.responseCode !in 200..299) {
                return null
            }

            val bodyText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(bodyText)
            val tagName = json.optString("tag_name", "").trim()
            if (tagName.isEmpty()) return null

            val cleanVersion = tagName.removePrefix("v").removePrefix("V").trim()
            val title = json.optString("name", tagName).trim().ifEmpty { tagName }
            val rawNotes = json.optString("body", "").trim()
            val htmlUrl = json.optString("html_url", GITHUB_RELEASES_PAGE).trim()
                .ifEmpty { GITHUB_RELEASES_PAGE }

            var apkUrl: String? = null
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "").lowercase()
                    val dl = asset.optString("browser_download_url", "").trim()
                    if (name.endsWith(".apk") && dl.startsWith("https://")) {
                        apkUrl = dl
                        break
                    }
                }
            }

            ReleaseInfo(
                version = cleanVersion,
                tagName = tagName,
                title = title,
                notes = cleanReleaseNotes(rawNotes),
                apkUrl = apkUrl,
                htmlUrl = htmlUrl
            )
        } finally {
            conn?.disconnect()
        }
    }

    private fun cleanReleaseNotes(raw: String): String {
        if (raw.isBlank()) return ""
        val cleaned = raw
            .replace(Regex("#+\\s*"), "")
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .trim()
        return if (cleaned.length > 360) cleaned.substring(0, 357).trimEnd() + "..." else cleaned
    }

    private fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = remote.split(".", "-", "_").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        val cParts = current.split(".", "-", "_").mapNotNull { it.filter(Char::isDigit).toIntOrNull() }
        if (rParts.isEmpty() || cParts.isEmpty()) return false
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    private fun showUpdateDialog(release: ReleaseInfo, currentVersion: String) {
        if (activity.isFinishing || activity.isDestroyed) return

        val msgBuilder = StringBuilder()
        msgBuilder.append("বর্তমান ভার্সন: v$currentVersion\n")
        msgBuilder.append("নতুন ভার্সন: v${release.version}\n")
        if (release.notes.isNotBlank()) {
            msgBuilder.append("\nনতুন যা থাকছে:\n")
            msgBuilder.append(release.notes)
            msgBuilder.append("\n")
        }
        msgBuilder.append("\nসর্বশেষ অভিজ্ঞতা ও উন্নতি পেতে এখনই নতুন আপডেটটি ডাউনলোড করুন।")

        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.update_available_title, release.version))
            .setMessage(msgBuilder.toString())
            .setCancelable(true)
            .setPositiveButton(activity.getString(R.string.update_download_now)) { _, _ ->
                if (!release.apkUrl.isNullOrBlank()) {
                    downloadAndInstallApk(release.apkUrl, release.version, release.htmlUrl)
                } else {
                    openInBrowser(release.htmlUrl)
                }
            }
            .setNegativeButton(activity.getString(R.string.update_later), null)
            .show()
    }

    private fun downloadAndInstallApk(apkUrl: String, version: String, fallbackUrl: String) {
        if (activity.isFinishing || activity.isDestroyed) return

        val density = activity.resources.displayMetrics.density
        val pad = (22 * density).toInt()

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (16 * density).toInt(), pad, (12 * density).toInt())
        }

        val statusText = TextView(activity).apply {
            text = activity.getString(R.string.update_downloading, version, 0)
            textSize = 14f
            setTextColor(ContextCompat.getColor(activity, R.color.ad_text))
        }

        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (14 * density).toInt()
            }
        }

        container.addView(statusText)
        container.addView(progressBar)

        val progressDialog = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.update_downloading_title))
            .setView(container)
            .setCancelable(false)
            .create()

        progressDialog.show()

        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                val updatesDir = File(activity.cacheDir, "updates").apply { mkdirs() }
                updatesDir.listFiles()?.forEach { it.delete() }
                val targetApk = File(updatesDir, "another-dimension-v$version.apk")

                // Follow GitHub Release CDN redirects explicitly across hosts
                var currentUrl = apkUrl
                var redirects = 0
                while (redirects < 6) {
                    conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 15000
                        readTimeout = 20000
                        setRequestProperty("User-Agent", "AnotherDimensionApp/${getCurrentVersionName()}")
                    }
                    val code = conn!!.responseCode
                    if (code in 300..399) {
                        val next = conn!!.getHeaderField("Location")
                        conn!!.disconnect()
                        if (next.isNullOrBlank()) break
                        currentUrl = next
                        redirects++
                    } else {
                        break
                    }
                }

                if (conn == null || conn!!.responseCode !in 200..299) {
                    throw IllegalStateException("HTTP ${conn?.responseCode}")
                }

                val totalBytes = conn!!.contentLengthLong
                BufferedInputStream(conn!!.inputStream).use { input ->
                    FileOutputStream(targetApk).use { output ->
                        val buf = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastPct = -1
                        var read: Int
                        while (input.read(buf).also { read = it } != -1) {
                            output.write(buf, 0, read)
                            downloaded += read
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    mainHandler.post {
                                        if (progressDialog.isShowing) {
                                            progressBar.isIndeterminate = false
                                            progressBar.progress = pct
                                            statusText.text = activity.getString(
                                                R.string.update_downloading,
                                                version,
                                                pct
                                            )
                                        }
                                    }
                                }
                            } else if (lastPct == -1) {
                                lastPct = 0
                                mainHandler.post {
                                    if (progressDialog.isShowing) {
                                        progressBar.isIndeterminate = true
                                    }
                                }
                            }
                        }
                        output.flush()
                    }
                }

                mainHandler.post {
                    if (progressDialog.isShowing) progressDialog.dismiss()
                    if (activity.isFinishing || activity.isDestroyed) return@post
                    requestInstallOrLaunch(targetApk, fallbackUrl)
                }
            } catch (_: Exception) {
                mainHandler.post {
                    if (progressDialog.isShowing) progressDialog.dismiss()
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.update_browser_fallback),
                            Toast.LENGTH_LONG
                        ).show()
                        openInBrowser(apkUrl.ifBlank { fallbackUrl })
                    }
                }
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun requestInstallOrLaunch(apkFile: File, fallbackUrl: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallFile = apkFile
            AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.update_permission_title))
                .setMessage(activity.getString(R.string.update_permission_msg))
                .setPositiveButton(activity.getString(R.string.update_open_settings)) { _, _ ->
                    try {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")
                        )
                        activity.startActivity(intent)
                    } catch (_: Exception) {
                        openInBrowser(fallbackUrl)
                    }
                }
                .setNegativeButton(activity.getString(R.string.update_later)) { _, _ ->
                    pendingInstallFile = null
                }
                .show()
            return
        }
        launchApkInstaller(apkFile)
    }

    private fun launchApkInstaller(apkFile: File) {
        try {
            val contentUri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(installIntent)
        } catch (_: Exception) {
            openInBrowser(GITHUB_RELEASES_PAGE)
        }
    }

    private fun openInBrowser(url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(activity, "No browser found to open update link.", Toast.LENGTH_SHORT).show()
        }
    }

    fun shutdown() {
        executor.shutdownNow()
    }
}
