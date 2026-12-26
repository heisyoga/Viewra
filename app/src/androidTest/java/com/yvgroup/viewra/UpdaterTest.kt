package com.yvgroup.viewra

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yvgroup.viewra.core.update.UpdateError
import com.yvgroup.viewra.core.update.UpdateState
import com.yvgroup.viewra.core.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** GitHub is played by an interceptor, so these run offline and never install anything. */
@RunWith(AndroidJUnit4::class)
class UpdaterTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(Dispatchers.Main)
    private val sameVersion = File(context.applicationInfo.sourceDir).readBytes()

    @After fun stop() = scope.cancel()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun updater(apk: ByteArray, digest: String = sha(apk), code: Int = 200, offline: Boolean = false): Updater {
        val json = """[{"tag_name":"v99.0.0","assets":[{"name":"Viewra-v99.0.0.apk","size":${apk.size},"digest":"sha256:$digest",
            "browser_download_url":"https://github.com/heisyoga/Viewra/releases/download/v99.0.0/Viewra-v99.0.0.apk"}]}]"""
        val client = OkHttpClient.Builder().addInterceptor { c ->
            if (offline) throw IOException("offline")
            val body = if (c.request().url.host == "api.github.com") json.toByteArray() else apk
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()
        }.build()
        return Updater(context, scope, { client })
    }

    private suspend fun Updater.outcome(): UpdateState {
        assertEquals(Updater.Result.FOUND, check())
        install()
        return withTimeout(60_000) { state.first { it.error != null || it.step == UpdateState.Step.INSTALLING } }
    }

    @Test fun refusesAFileThatDoesNotMatchItsChecksum() = runBlocking {
        assertEquals(UpdateError.DAMAGED, updater(ByteArray(5_000), digest = "0".repeat(64)).outcome().error)
    }

    @Test fun refusesAFileThatIsNotANewerViewra() = runBlocking {
        assertEquals("not an app", UpdateError.UNTRUSTED, updater(ByteArray(5_000)).outcome().error)
        assertEquals("not newer", UpdateError.UNTRUSTED, updater(sameVersion).outcome().error)
    }

    @Test fun readsWhoSignedAFile() {
        val installed = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo!!.apkContentsSigners.map { sha(it.toByteArray()) }.toSet()
        assertEquals(installed, updater(ByteArray(1)).signersOf(File(context.applicationInfo.sourceDir)))
    }

    @Test fun reportsWhyACheckFailed() = runBlocking {
        assertEquals(Updater.Result.OFFLINE, updater(ByteArray(1), offline = true).check())
        assertEquals(Updater.Result.FAILED, updater(ByteArray(1), code = 403).check())
    }
}
