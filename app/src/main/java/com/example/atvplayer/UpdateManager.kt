package com.example.atvplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.Locale

class UpdateManager(
    private val httpClient: OkHttpClient,
    private val repoApiUrl: String =
        "https://api.github.com/repos/nguyencaocuong78-web/ATV-IPTV-Player/releases/latest"
) {

    data class UpdateInfo(
        val latestTag: String,
        val currentVersion: String,
        val apkDownloadUrl: String
    )

    fun checkAndPrompt(activity: Activity, scope: CoroutineScope) {
        val currentVersion = try {
            activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "1.0"
        } catch (_: Exception) {
            "1.0"
        }

        scope.launch(Dispatchers.IO) {
            val info = fetchLatestUpdateInfo(currentVersion) ?: return@launch
            withContext(Dispatchers.Main) {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    showUpdateDialog(activity, scope, info)
                }
            }
        }
    }

    private fun fetchLatestUpdateInfo(currentVersion: String): UpdateInfo? {
        return try {
            val request = Request.Builder()
                .url(repoApiUrl)
                .header("Accept", "application/vnd.github+json")
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val json = JSONObject(body)
                val latestTag = json.optString("tag_name", "").removePrefix("v").trim()
                val cleanCurrent = currentVersion.removePrefix("v").trim()

                val assets = json.optJSONArray("assets")
                var releaseApkUrl = ""
                var fallbackApkUrl = ""
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val downloadUrl = asset.optString("browser_download_url", "")
                        val name = asset.optString("name", "").lowercase(Locale.ROOT)
                        if (downloadUrl.endsWith(".apk", ignoreCase = true)) {
                            if (fallbackApkUrl.isEmpty()) fallbackApkUrl = downloadUrl
                            if (name.contains("release") && !name.contains("debug")) {
                                releaseApkUrl = downloadUrl
                                break
                            }
                        }
                    }
                }
                val apkDownloadUrl = releaseApkUrl.ifEmpty { fallbackApkUrl }
                if (latestTag.isNotEmpty() && latestTag != cleanCurrent && apkDownloadUrl.isNotEmpty()) {
                    UpdateInfo(latestTag, currentVersion, apkDownloadUrl)
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun showUpdateDialog(
        activity: Activity,
        scope: CoroutineScope,
        info: UpdateInfo
    ) {
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Update available (${info.latestTag})")
            .setMessage("Current version: ${info.currentVersion}\nDownload and install now?")
            .setPositiveButton("Update") { _, _ ->
                downloadAndInstallApk(
                    activity,
                    scope,
                    info.apkDownloadUrl,
                    "ATV-IPTV-Player-${info.latestTag}.apk"
                )
            }
            .setNegativeButton("Later (10s)", null)
            .setCancelable(true)
            .create()

        val autoDismissHandler = Handler(Looper.getMainLooper())
        var secondsLeft = 10
        val countdownRunnable = object : Runnable {
            override fun run() {
                if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) return
                secondsLeft--
                if (secondsLeft <= 0) {
                    try {
                        dialog.dismiss()
                    } catch (_: Exception) {
                    }
                    return
                }
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.text = "Later (${secondsLeft}s)"
                autoDismissHandler.postDelayed(this, 1000L)
            }
        }

        dialog.setOnShowListener {
            autoDismissHandler.postDelayed(countdownRunnable, 1000L)
        }
        dialog.setOnDismissListener {
            autoDismissHandler.removeCallbacksAndMessages(null)
        }
        dialog.show()
    }

    private fun downloadAndInstallApk(
        activity: Activity,
        scope: CoroutineScope,
        apkUrl: String,
        fileName: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            Toast.makeText(
                activity,
                "Please enable Install unknown apps permission",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            activity.startActivity(intent)
            return
        }

        val targetDir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return
        if (!targetDir.exists()) targetDir.mkdirs()

        val apkFile = File(targetDir, fileName)
        if (apkFile.exists()) apkFile.delete()

        Toast.makeText(activity, "Downloading update...", Toast.LENGTH_SHORT).show()

        scope.launch(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(apkUrl)
                    .header("User-Agent", "ATV-IPTV-Player")
                    .build()
                httpClient.newCall(request).execute().use { response ->
                    val responseBody = response.body
                    if (!response.isSuccessful || responseBody == null) return@launch
                    responseBody.byteStream().use { input ->
                        apkFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }

                if (!apkFile.exists() || apkFile.length() < 100_000L) return@launch

                withContext(Dispatchers.Main) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        launchApkInstaller(activity, apkFile)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun launchApkInstaller(activity: Activity, apkFile: File) {
        try {
            val apkUri: Uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.provider",
                apkFile
            )

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            val resolvedActivities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.packageManager.queryIntentActivities(
                    installIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                activity.packageManager.queryIntentActivities(installIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }

            for (resolveInfo in resolvedActivities) {
                activity.grantUriPermission(
                    resolveInfo.activityInfo.packageName,
                    apkUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }

            activity.startActivity(installIntent)
        } catch (_: Exception) {
        }
    }
}
