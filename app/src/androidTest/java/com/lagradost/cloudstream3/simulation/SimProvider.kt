package com.lagradost.cloudstream3.simulation

import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.delay

/** An extension that behaves like a normal one, with everything served by [SimServer] */
class SimProvider(private val host: String, override var name: String = "Simulation") : MainAPI() {
    override var mainUrl = "http://${name.lowercase()}.invalid"
    override var lang = "en"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries)
    override val mainPage = mainPageOf(*Array(ROWS) { "$it" to "Row number $it" })

    private fun item(n: Int): SearchResponse =
        newMovieSearchResponse("Film with a name $n", "$mainUrl/title/$n", TvType.TvSeries) {
            posterUrl = "$host/poster/$n.jpg"
        }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        delay(40L + request.data.toInt() * 7L)
        val start = request.data.toInt() * 1000 + (page - 1) * 20
        return newHomePageResponse(request, List(20) { item(start + it) }, hasNext = page < 4)
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        delay(100L + (name.hashCode() and 0xff))
        return newSearchResponseList(List(24) { item(page * 100 + it) }, page < 3)
    }

    override suspend fun load(url: String): LoadResponse {
        delay(150)
        val n = url.substringAfterLast('/').toInt()
        return newTvSeriesLoadResponse("Film with a name $n", url, TvType.TvSeries, List(60) {
            newEpisode("$url/episode/$it") {
                name = "Episode name $it"
                season = 1 + it / 20
                episode = 1 + it % 20
                posterUrl = "$host/wide/$it.jpg"
                description = "A short text about what happens in episode $it. ".repeat(3)
            }
        }) {
            posterUrl = "$host/poster/$n.jpg"
            backgroundPosterUrl = "$host/wide/$n.jpg"
            plot = "What the series is about, in a few sentences. ".repeat(8)
            year = 2026
            tags = listOf("Drama", "Action", "Comedy", "Adventure")
            recommendations = List(20) { item(n + 5000 + it) }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        delay(100)
        val linkType = if (videoUrl?.contains(".m3u8") == true) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
        for (n in 1..3) {
            callback(newExtractorLink(name, "Source $n", videoUrl ?: "$host/$n/video.mp4", linkType) {
                quality = 1080
            })
        }
        return true
    }

    companion object {
        const val ROWS = 24

        /** Plays this instead of the small video of [SimServer], for example a 4K file on the PC */
        var videoUrl: String? = null
    }
}
