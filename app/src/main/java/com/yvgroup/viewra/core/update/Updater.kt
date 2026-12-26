package com.yvgroup.viewra.core.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.yvgroup.viewra.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

enum class UpdateError { OFFLINE, SERVICE, DAMAGED, UNTRUSTED, INSTALL }

data class UpdateState(
    val release: Release? = null,
    val step: Step = Step.IDLE,
    /** 0..100 while downloading. */
    val percent: Int = 0,
    val error: UpdateError? = null,
) {
    enum class Step { IDLE, CHECKING, DOWNLOADING, INSTALLING }
}

/**
 * Updates Viewra from its own GitHub releases. The file must match the checksum GitHub publishes and carry the same
 * signing certificate as the installed app; Android checks the certificate again and always asks the user.
 */
class Updater(
    private val app: Context,
    private val scope: CoroutineScope,
    client: () -> OkHttpClient,
    private val current: String = BuildConfig.VERSION_NAME,
) {
    // A download may take longer than the app's usual limit for one call, and must not fill its cache.
    private val http by lazy { client().newBuilder().cache(null).callTimeout(0, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build() }
    private val dir get() = File(app.cacheDir, "updates")
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var work: Job? = null
    private var checkedAt = 0L

    private class Failure(val error: UpdateError) : Exception()

    /** Quiet: a failed automatic check changes nothing and is tried again next time. */
    fun checkIfDue() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (checkedAt != 0L && now - checkedAt < CHECK_EVERY || work?.isActive == true) return
        work = scope.launch { try { find() } catch (_: Failure) { _state.value = UpdateState() } }
    }

    /** Asked for by the user: returns what happened, or null when a newer version was found. */
    suspend fun check(): Result = try {
        if (work?.isActive != true) find()
        if (_state.value.release != null) Result.FOUND else Result.CURRENT
    } catch (e: Failure) {
        _state.value = UpdateState()
        if (e.error == UpdateError.OFFLINE) Result.OFFLINE else Result.FAILED
    }

    enum class Result { FOUND, CURRENT, OFFLINE, FAILED }

    private suspend fun find() {
        _state.value = UpdateState(step = UpdateState.Step.CHECKING)
        val json = io {
            http.newCall(Request.Builder().url(LIST).header("Accept", "application/vnd.github+json").build()).execute().use { r ->
                if (!r.isSuccessful) throw Failure(UpdateError.SERVICE)
                r.peekBody(MAX_LIST).string()
            }
        }
        val release = withContext(Dispatchers.Default) { Releases.newer(json, current) }
        checkedAt = android.os.SystemClock.elapsedRealtime()
        if (release == null) withContext(Dispatchers.IO) { dir.deleteRecursively() }
        _state.value = UpdateState(release)
    }

    /** Downloads, checks and hands the new version to Android's installer. */
    fun install() {
        val release = _state.value.release ?: return
        if (work?.isActive == true) return
        work = scope.launch {
            try {
                _state.value = UpdateState(release, UpdateState.Step.DOWNLOADING)
                val file = download(release)
                if (!withContext(Dispatchers.IO) { trusted(file) }) { file.delete(); throw Failure(UpdateError.UNTRUSTED) }
                _state.value = UpdateState(release, UpdateState.Step.INSTALLING, 100)
                hand(file)
            } catch (e: Failure) {
                _state.value = UpdateState(release, error = e.error)
            }
        }
    }

    private suspend fun download(r: Release): File = withContext(Dispatchers.IO) {
        val file = File(dir, "Viewra-v${r.version}.apk")
        if (file.length() == r.apkSize && sha256(file) == r.sha256) return@withContext file
        dir.deleteRecursively()
        dir.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        io {
            http.newCall(Request.Builder().url(r.apkUrl).build()).execute().use { res ->
                if (!res.isSuccessful) throw Failure(UpdateError.SERVICE)
                res.body.byteStream().use { input ->
                    file.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            if (Thread.interrupted()) throw InterruptedException()
                            val n = input.read(buffer)
                            if (n < 0) break
                            done += n
                            if (done > r.apkSize) throw Failure(UpdateError.DAMAGED)
                            digest.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                            val percent = (done * 100 / r.apkSize).toInt()
                            if (percent != _state.value.percent) _state.value = UpdateState(r, UpdateState.Step.DOWNLOADING, percent)
                        }
                    }
                }
            }
        }
        coroutineContext.ensureActive()
        if (digest.digest().hex() != r.sha256) { file.delete(); throw Failure(UpdateError.DAMAGED) }
        file
    }

    /**
     * Same app, same signer, higher version. Where a phone cannot read the signer of a file, Android decides:
     * its installer never replaces an app with one signed by somebody else.
     */
    private fun trusted(file: File): Boolean {
        val new = app.packageManager.getPackageArchiveInfo(file.path, SIGNERS) ?: return false
        val old = app.packageManager.getPackageInfo(app.packageName, SIGNERS)
        val signers = signers(new)
        return new.packageName == app.packageName && new.longVersionCode > old.longVersionCode && (signers.isEmpty() || signers == signers(old))
    }

    internal fun signersOf(file: File) = app.packageManager.getPackageArchiveInfo(file.path, SIGNERS)?.let(::signers)

    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo): Set<String> =
        (p.signingInfo?.apkContentsSigners?.takeIf { it.isNotEmpty() } ?: p.signatures).orEmpty()
            .mapTo(HashSet()) { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }

    private suspend fun hand(file: File) = withContext(Dispatchers.IO) {
        val installer = app.packageManager.packageInstaller
        try {
            installer.mySessions.forEach { installer.abandonSession(it.sessionId) }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName)
                setSize(file.length())
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                s.openWrite("viewra.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                withContext(Dispatchers.Main) { listen() }
                val intent = Intent(ACTION).setPackage(app.packageName)
                // Mutable because the installer adds its answer; explicit and private, so nobody else can fill it in.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                s.commit(PendingIntent.getBroadcast(app, id, intent, flags).intentSender)
            }
        } catch (_: IOException) {
            throw Failure(UpdateError.INSTALL)
        } catch (_: SecurityException) {
            throw Failure(UpdateError.INSTALL)
        }
    }

    private var listening = false

    private fun listen() {
        if (listening) return
        listening = true
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val release = _state.value.release
                when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION ->
                        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    PackageInstaller.STATUS_SUCCESS -> Unit // Android restarts the app with the new version
                    PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = UpdateState(release) // the user said no; offer it again
                    else -> _state.value = UpdateState(release, error = UpdateError.INSTALL)
                }
            }
        }, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** After the user came back without answering the system's question. */
    fun resume() {
        if (_state.value.step == UpdateState.Step.INSTALLING && work?.isActive != true) _state.value = UpdateState(_state.value.release)
    }

    private suspend fun <T> io(block: () -> T): T = try {
        runInterruptible(Dispatchers.IO, block)
    } catch (_: IOException) {
        throw Failure(UpdateError.OFFLINE)
    }

    private fun sha256(file: File): String = MessageDigest.getInstance("SHA-256").also { d ->
        file.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
    }.digest().hex()

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private companion object {
        /** All releases, because pre-releases never count as "latest" there. */
        const val LIST = "https://api.github.com/repos/heisyoga/Viewra/releases?per_page=10"
        const val ACTION = "com.yvgroup.viewra.INSTALL_STATUS"
        const val CHECK_EVERY = 6 * 60 * 60_000L
        const val MAX_LIST = 2L * 1024 * 1024
        /** Both, because Android 10 and 13 read a file's certificates only when asked the old way. */
        @Suppress("DEPRECATION")
        const val SIGNERS = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
    }
}
