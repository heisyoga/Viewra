package com.yvgroup.viewra.core.net

import com.yvgroup.viewra.core.model.AppError
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** JSON over HTTPS with bounded bodies and classified errors. Cancelling the coroutine cancels the request. */
class Http(private val client: OkHttpClient, private val parse: CoroutineDispatcher = Dispatchers.Default) {

    suspend fun <T> json(url: HttpUrl, headers: Map<String, String> = emptyMap(), map: (JSONObject) -> T): T {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        val body = client.newCall(request).await().use { read(it) }
        return withContext(parse) {
            try {
                map(JSONObject(body))
            } catch (e: JSONException) {
                throw AppError.Service(e)
            }
        }
    }

    private suspend fun read(response: Response): String = withContext(Dispatchers.IO) {
        when (response.code) {
            in 200..299 -> Unit
            HttpURLConnection.HTTP_UNAUTHORIZED, HttpURLConnection.HTTP_FORBIDDEN -> throw AppError.Denied()
            HttpURLConnection.HTTP_NOT_FOUND, HttpURLConnection.HTTP_GONE -> throw AppError.NotFound()
            429 -> throw AppError.RateLimited()
            else -> throw AppError.Service()
        }
        try {
            val source = response.body.source()
            if (source.request(MAX_BODY + 1)) throw AppError.Service()
            source.readUtf8()
        } catch (e: IOException) {
            throw AppError.Offline(e)
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(AppError.Offline(e))
            }

            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, r, _ -> r.close() }
            }
        })
    }

    private companion object {
        const val MAX_BODY = 4L * 1024 * 1024
    }
}
