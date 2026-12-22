package com.immersion.learn

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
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

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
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