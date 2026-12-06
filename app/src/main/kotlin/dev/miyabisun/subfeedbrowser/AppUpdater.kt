package dev.miyabisun.subfeedbrowser

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Checks GitHub Releases for newer signed APKs, verifies SHA-256 checksums, and installs updates
 * in-app via Android's standard PackageInstaller Session API.
 */
internal object AppUpdater {
    const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/miyabisun/subfeed-browser/releases/latest"

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    fun checkForUpdate(activity: Activity) {
        Toast.makeText(activity, R.string.update_checking, Toast.LENGTH_SHORT).show()
        io.execute {
            val result = runCatching { fetchLatestRelease() }
            main.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                result
                    .onSuccess { release -> handleRelease(activity, release) }
                    .onFailure { err ->
                        AlertDialog
                            .Builder(activity)
                            .setTitle(R.string.update_check_title)
                            .setMessage(
                                activity.getString(
                                    R.string.update_failed,
                                    err.message ?: err.javaClass.simpleName,
                                ),
                            ).setPositiveButton(R.string.close, null)
                            .show()
                    }
            }
        }
    }

    private fun openFollowingRedirects(
        startUrl: String,
        accept: String? = null,
    ): HttpURLConnection {
        var current = startUrl
        repeat(6) {
            val conn =
                (URI(current).toURL().openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 120_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "subfeed-browser/${BuildConfig.VERSION_NAME}")
                    if (accept != null) setRequestProperty("Accept", accept)
                }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IOException("リダイレクト先が指定されていません (HTTP $code)")
                current = URI(current).resolve(loc).toString()
            } else {
                return conn
            }
        }
        throw IOException("リダイレクト回数が上限を超えました")
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val conn = openFollowingRedirects(LATEST_RELEASE_URL, accept = "application/vnd.github+json")
        try {
            val code = conn.responseCode
            if (code == 404) return null
            if (code !in 200..299) throw IOException("GitHub API エラー (HTTP $code)")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return AppUpdaterLogic.parseLatestRelease(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun handleRelease(
        activity: Activity,
        release: ReleaseInfo?,
    ) {
        val current = BuildConfig.VERSION_NAME
        if (release == null || !AppUpdaterLogic.isNewerVersion(current, release.version)) {
            AlertDialog
                .Builder(activity)
                .setTitle(R.string.update_check_title)
                .setMessage(activity.getString(R.string.update_up_to_date, current))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val sizeText = AppUpdaterLogic.formatBytes(release.apkSizeBytes)
        val summary =
            buildString {
                append(activity.getString(R.string.update_available_msg, current, release.version, sizeText))
                if (release.notes.isNotBlank()) {
                    append("\n\n")
                    append(release.notes.take(400))
                    if (release.notes.length > 400) append("…")
                }
            }
        AlertDialog
            .Builder(activity)
            .setTitle(activity.getString(R.string.update_available_title, release.version))
            .setMessage(summary)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.update_download_action) { _, _ ->
                startUpdate(activity, release)
            }.show()
    }

    private fun startUpdate(
        activity: Activity,
        release: ReleaseInfo,
    ) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            AlertDialog
                .Builder(activity)
                .setTitle(R.string.update_permission_title)
                .setMessage(R.string.update_permission_msg)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.update_open_settings) { _, _ ->
                    val intent =
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}"),
                        )
                    activity.startActivity(intent)
                }.show()
            return
        }

        val progress =
            AlertDialog
                .Builder(activity)
                .setTitle(activity.getString(R.string.update_available_title, release.version))
                .setMessage(activity.getString(R.string.update_downloading, release.version))
                .setCancelable(false)
                .show()

        io.execute {
            val apkFile = File(activity.cacheDir, "update-${release.version}.apk")
            val outcome =
                runCatching {
                    val expectedSha = release.checksumUrl?.let { fetchChecksum(it, release.apkName) }
                    val actualSha = downloadApkWithSha256(release.apkUrl, apkFile)
                    if (expectedSha != null && !expectedSha.equals(actualSha, ignoreCase = true)) {
                        throw IOException("SHA-256 の検証に失敗しました")
                    }
                    main.post {
                        if (progress.isShowing) {
                            progress.setMessage(activity.getString(R.string.update_installing))
                        }
                    }
                    commitInstallSession(activity, apkFile)
                }
            apkFile.delete()
            main.post {
                if (progress.isShowing) progress.dismiss()
                if (activity.isFinishing || activity.isDestroyed) return@post
                outcome.onFailure { err ->
                    AlertDialog
                        .Builder(activity)
                        .setTitle(R.string.update_error_title)
                        .setMessage(activity.getString(R.string.update_failed, err.message ?: err.javaClass.simpleName))
                        .setPositiveButton(R.string.close, null)
                        .show()
                }
            }
        }
    }

    private fun fetchChecksum(
        url: String,
        apkName: String,
    ): String {
        val conn = openFollowingRedirects(url)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("SHA256SUMS 取得エラー (HTTP $code)")
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            return AppUpdaterLogic.parseChecksumFor(text, apkName)
                ?: throw IOException("SHA256SUMS に対象 APK ($apkName) が見つかりません")
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadApkWithSha256(
        url: String,
        dest: File,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val conn = openFollowingRedirects(url)
        val tmp = File(dest.parentFile, "${dest.name}.part")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("APK ダウンロードエラー (HTTP $code)")
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        digest.update(buf, 0, read)
                        output.write(buf, 0, read)
                    }
                }
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) throw IOException("APK ファイルの保存に失敗しました")
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        } finally {
            conn.disconnect()
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun commitInstallSession(
        activity: Activity,
        apkFile: File,
    ) {
        val installer = activity.packageManager.packageInstaller
        val params =
            PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(activity.packageName)
                setSize(apkFile.length())
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("base.apk", 0L, apkFile.length()).use { out ->
                FileInputStream(apkFile).use { input ->
                    input.copyTo(out)
                }
                session.fsync(out)
            }
            val callbackIntent =
                Intent(activity, UpdateInstallReceiver::class.java).apply {
                    action = UpdateInstallReceiver.ACTION_INSTALL_RESULT
                }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val pending = PendingIntent.getBroadcast(activity, sessionId, callbackIntent, flags)
            session.commit(pending.intentSender)
        } catch (t: Throwable) {
            session.abandon()
            throw t
        } finally {
            session.close()
        }
    }
}
