package com.immersion.learn

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Shared OkHttp client with an in-memory cookie jar for YouTube requests. */
object HttpClients {
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val cookies = ConcurrentHashMap<String, MutableList<Cookie>>()

    private val cookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val key = url.host
            val bucket = this@HttpClients.cookies.getOrPut(key) { mutableListOf() }
            synchronized(bucket) {
                for (cookie in cookies) {
                    bucket.removeAll { it.name == cookie.name && it.path == cookie.path }
                    bucket.add(cookie)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val bucket = cookies[url.host] ?: return emptyList()
            val now = System.currentTimeMillis()
            synchronized(bucket) {
                bucket.removeAll { it.expiresAt < now }
                return bucket.filter { it.matches(url) }
            }
        }
    }

    fun clearCookies() {
        cookies.clear()
    }

    /**
     * Rate limiter for YouTube requests: at most one request every
     * [MIN_INTERVAL_MS], serialized across threads. Repeated rapid subtitle
     * fetches get the IP throttled (HTTP 429 / bot check), so every request
     * through [client] waits its turn. A 429 response is retried with
     * exponential backoff, honoring Retry-After when present.
     */
    private object YouTubeRateLimitInterceptor : Interceptor {
        private const val MIN_INTERVAL_MS = 1_200L
        private const val MAX_RETRIES = 2
        private val lock = Any()
        private var lastRequestAtMs = 0L

        private fun awaitTurn() {
            synchronized(lock) {
                val now = System.currentTimeMillis()
                val wait = lastRequestAtMs + MIN_INTERVAL_MS - now
                if (wait > 0) Thread.sleep(wait)
                lastRequestAtMs = System.currentTimeMillis()
            }
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            var attempt = 0
            while (true) {
                awaitTurn()
                val response = chain.proceed(chain.request())
                if (response.code != 429 || attempt >= MAX_RETRIES) return response
                val retryAfterSec = response.header("Retry-After")?.toLongOrNull()
                response.close()
                val backoffMs = retryAfterSec?.times(1000)?.coerceIn(2_000L, 30_000L)
                    ?: (3_000L shl attempt)
                Thread.sleep(backoffMs)
                attempt++
            }
        }
    }

    /** Client for YouTube subtitle requests only; rate-limited, see above. */
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .addInterceptor(YouTubeRateLimitInterceptor)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** Separate client for long model downloads: no global read timeout, supports Range resume. */
    val downloadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }
}