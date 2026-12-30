package io.github.ta3hrj.elm.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

fun OpenSubtitles(
    http: OkHttpClient,
    apiKey: String,
    userAgent: String,
    api: HttpUrl = "https://api.opensubtitles.com/api/v1/".toHttpUrl(),
): OpenSubtitles = OpenSubtitles(OkHttpFetcher(http.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()), apiKey, userAgent, api.toString())

fun OnlineSubtitles(service: OpenSubtitles?, dir: File, account: SubtitleAccountStore): OnlineSubtitles =
    OnlineSubtitles(service, SubtitleFolder(dir), account)

private class SubtitleFolder(private val dir: File) : SubtitleFiles {
    override suspend fun read(name: String): String? = withContext(Dispatchers.IO) { File(dir, name).takeIf { it.isFile }?.readText() }

    override suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val part = File(dir, "$name.part")
        part.writeText(text)
        if (!part.renameTo(File(dir, name))) part.delete()
        dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEEP).forEach { it.delete() }
    }

    private companion object {
        const val KEEP = 100
    }
}
