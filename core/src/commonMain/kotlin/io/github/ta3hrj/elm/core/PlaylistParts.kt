package io.github.ta3hrj.elm.core

/** M3U lists mix live channels with films and episodes; they are told apart by their address (see [M3uVod]). */
class PlaylistParts private constructor(
    val live: List<Channel>,
    val movies: List<VodItem>,
    val series: List<VodItem>,
    /** Episodes by series id. */
    val episodes: Map<String, List<Episode>>,
) {
    companion object {
        fun of(channels: List<Channel>): PlaylistParts {
            val live = ArrayList<Channel>()
            val movies = ArrayList<VodItem>()
            val episodes = LinkedHashMap<String, MutableList<Episode>>()
            val seriesCategory = HashMap<String, String>()
            val seriesPoster = HashMap<String, String?>()
            for (channel in channels) {
                when (M3uVod.classify(channel)) {
                    M3uVod.Kind.LIVE -> live += channel
                    M3uVod.Kind.MOVIE -> movies += VodItem(
                        kind = VodKind.MOVIE,
                        providerId = channel.streamUrl,
                        name = channel.name,
                        category = channel.group,
                        poster = channel.logo,
                        rating = null,
                        year = M3uVod.year(channel.name),
                        containerExtension = M3uVod.extension(channel.streamUrl),
                        added = null,
                    )
                    M3uVod.Kind.EPISODE -> {
                        val parsed = M3uVod.parseEpisode(channel.name)
                        val series = parsed?.series ?: channel.group
                        val id = "m3u:$series"
                        seriesCategory.getOrPut(id) { channel.group }
                        if (seriesPoster[id] == null) seriesPoster[id] = channel.logo
                        episodes.getOrPut(id) { ArrayList() } += Episode(
                            id = channel.streamUrl,
                            season = parsed?.season ?: 1,
                            number = parsed?.episode ?: (episodes[id]?.size ?: 0) + 1,
                            title = channel.name,
                            containerExtension = M3uVod.extension(channel.streamUrl) ?: "mp4",
                            plot = null,
                            duration = null,
                            image = channel.logo,
                        )
                    }
                }
            }
            val series = episodes.keys.map { id ->
                VodItem(VodKind.SERIES, id, id.removePrefix("m3u:"), seriesCategory[id].orEmpty(), seriesPoster[id], null, null, null, null)
            }
            return PlaylistParts(live, movies, series, episodes)
        }
    }
}
