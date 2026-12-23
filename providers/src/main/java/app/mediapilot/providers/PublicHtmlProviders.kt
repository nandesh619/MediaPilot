package app.mediapilot.providers

/**
 * First concrete public HTML provider configurations, based on the bundled
 * Cardigann source audit. Domains can change; failures are isolated by the
 * coordinator and Cloudflare interstitials are detected, never bypassed.
 *
 * Torrent Downloads is intentionally not registered here yet: its source
 * definition requires a form POST search, which the GET-only HTML adapter
 * does not implement.
 */
object PublicHtmlProviders {
    fun providers(): List<TorrentProvider> = listOf(
        HtmlTorrentProvider(
            id = "1337x",
            displayName = "1337x",
            supportedMedia = setOf(MediaType.MOVIE, MediaType.TV),
            searchUrl = { query ->
                "https://1337x.to/search/${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}/1/"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "tr:has(a[href^='/torrent/'])",
                title = "td[class^='coll-1'] a[href^='/torrent/']",
                magnetLink = "a[href^='magnet:']",
                size = "td[class^='coll-4']",
                seeders = "td[class^='coll-2']",
                leechers = "td[class^='coll-3']",
                detailsLink = "td[class^='coll-1'] a[href^='/torrent/']",
                detailMagnetLink = "ul li a[href^='magnet:']",
                detailTorrentLink = "ul li a[href*='itorrents.']",
            ),
        ),
        HtmlTorrentProvider(
            id = "limetorrents",
            displayName = "LimeTorrents",
            supportedMedia = setOf(MediaType.MOVIE, MediaType.TV),
            searchUrl = { query ->
                "https://www.limetorrents.fun/search/all/${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}/date/1/"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = ".table2 > tbody > tr[bgcolor]",
                title = "div.tt-name > a[href^='/']",
                magnetLink = "a.csprite_dltorrent[href^='magnet:']",
                size = "td:nth-child(3)",
                seeders = ".tdseed",
                leechers = ".tdleech",
                detailsLink = "div.tt-name > a[href^='/']",
                detailMagnetLink = "a.csprite_dltorrent[href^='magnet:']",
                detailTorrentLink = "a.csprite_dltorrent[href*='itorrents.']",
            ),
        ),
        // Adapted from the MIT-licensed TorrentSearch provider implementations.
        // Keep these independent: site outages are isolated by ProviderSearchCoordinator.
        HtmlTorrentProvider(
            id = "bitsearch",
            displayName = "BitSearch",
            supportedMedia = setOf(MediaType.MOVIE, MediaType.TV),
            searchUrl = { query ->
                "https://bitsearch.to/search?q=${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}&sortBy=seeders"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "div.space-y-4 > div > div:nth-child(1)",
                title = "div:nth-child(1) h3",
                magnetLink = "div:nth-child(2) > a:nth-child(2)",
                size = "div:nth-child(1) > div:nth-last-child(2) > span:nth-child(2) > span",
                seeders = "div:nth-child(1) > div:nth-last-child(1) [data-swarm-field='seeders']",
                leechers = "div:nth-child(1) > div:nth-last-child(1) [data-swarm-field='leechers']",
            ),
        ),
        HtmlTorrentProvider(
            id = "rutor",
            displayName = "Rutor",
            supportedMedia = setOf(MediaType.MOVIE, MediaType.TV),
            searchUrl = { query ->
                "https://rutor.info/search/0/0/010/2/${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "div#index > table > tbody > tr",
                title = "td:nth-child(2) > a:nth-child(3)",
                magnetLink = "td:nth-child(2) > a:nth-child(2)",
                size = "td:nth-last-child(2)",
                seeders = "td:nth-last-child(1) > span:nth-child(1)",
                leechers = "td:nth-last-child(1) > span:nth-child(3)",
            ),
        ),
        HtmlTorrentProvider(
            id = "eztv",
            displayName = "EZTV",
            supportedMedia = setOf(MediaType.TV),
            searchUrl = { query ->
                "https://eztvx.to/search/${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "table:last-of-type > tbody > tr",
                title = "td:nth-child(2) > a.epinfo",
                magnetLink = "td:nth-child(3) > a.magnet",
                size = "td:nth-child(4)",
                seeders = "td:nth-child(6)",
            ),
        ),
        HtmlTorrentProvider(
            id = "torrent9",
            displayName = "Torrent9",
            supportedMedia = setOf(MediaType.MOVIE, MediaType.TV),
            searchUrl = { query ->
                "https://www6.torrent9.to/search_torrent/${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}.html"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "table > tbody > tr",
                title = "td:nth-child(1) > a",
                magnetLink = "",
                size = "td:nth-child(3)",
                seeders = "td:nth-child(4) > span.seed_ok",
                leechers = "td:nth-child(5)",
                detailsLink = "td:nth-child(1) > a",
                detailMagnetLink = "a[href^='magnet:?']",
            ),
        ),
        // Additional Movie/TV sources adapted from TorrentSearch provider parsers.
        // TheRarBg and MegaPeer expose detail-page magnets, so use the adapter's
        // second-stage lookup rather than pretending search rows contain magnets.
        HtmlTorrentProvider(
            id = "therarbg",
            displayName = "TheRarBg",
            supportedMedia = setOf(MediaType.MOVIE, MediaType.TV),
            searchUrl = { query ->
                val category = if (query.mediaType == MediaType.TV) "Tv" else "Movies"
                "https://therarbg.com/get-posts/keywords:${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}:category:$category"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "table > tbody > tr.list-entry",
                title = "td.cellName > div > a",
                magnetLink = "",
                size = "td.sizeCell",
                seeders = "td:nth-child(7)",
                leechers = "td:nth-child(8)",
                detailsLink = "td.cellName > div > a",
                detailMagnetLink = "a[href^='magnet:?']",
            ),
        ),
        HtmlTorrentProvider(
            id = "megapeer",
            displayName = "MegaPeer",
            supportedMedia = setOf(MediaType.MOVIE, MediaType.TV),
            searchUrl = { query ->
                val category = if (query.mediaType == MediaType.TV) 6 else 80
                "https://megapeer.vip/browse.php?search=${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}&age=&cat=$category&stype=0&sort=0&ascdesc=0"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "div#index > table > tbody > tr.table_fon",
                title = "td:nth-child(2) > a:nth-child(2)",
                magnetLink = "",
                size = "td:nth-child(3)",
                seeders = "td:nth-child(4) > font:nth-child(2)",
                leechers = "td:nth-child(4) > font:nth-child(4)",
                detailsLink = "td:nth-child(2) > a:nth-child(2)",
                detailMagnetLink = "a[href^='magnet:?xt=']",
            ),
        ),
        // Added from definitions/v11/kickasstorrents-to.yml in Indexers-master.zip.
        // This is a public source; its mirror domain may rotate or become unavailable.
        HtmlTorrentProvider(
            id = "kickasstorrents-to",
            displayName = "KickassTorrents",
            supportedMedia = setOf(MediaType.MOVIE, MediaType.TV),
            searchUrl = { query ->
                "https://kickass.torrentbay.st/search/?q=${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "table.data > tbody > tr:has(a[href^='magnet:?xt='])",
                title = "a.cellMainLink",
                magnetLink = "a[href^='magnet:?xt=']",
                size = "td:nth-child(2)",
                seeders = "td:nth-child(5)",
                leechers = "td:nth-child(6)",
                detailsLink = "a.cellMainLink",
            ),
        ),

        // Korean public trackers are part of the ordinary TV search pool.
        // They are not a separate category and are queried alongside other TV providers.
        HtmlTorrentProvider(
            id = "torrentsome",
            displayName = "Torrentsome",
            supportedMedia = setOf(MediaType.TV),
            searchUrl = { query ->
                "https://torrentsome277.com/search/index?keywords=${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}&search_type=0&order=time"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "div.topic-item",
                title = "a[href^='/v/']",
                magnetLink = "",
                detailsLink = "a[href^='/v/']",
                detailMagnetLink = "a[href^='magnet:?xt=']",
            ),
        ),
        HtmlTorrentProvider(
            id = "torrenttip",
            displayName = "Torrenttip",
            supportedMedia = setOf(MediaType.TV),
            searchUrl = { query ->
                "https://torrenttip257.top/search?q=${HtmlTorrentProvider.encodeQuery(HtmlTorrentProvider.buildQueryText(query))}&sort=time"
            },
            selectors = HtmlTorrentProvider.Selectors(
                resultRow = "ul.page-list > li:has(a[href$='.html'][title])",
                title = "a[href$='.html'][title]",
                magnetLink = "",
                detailsLink = "a[href$='.html'][title]",
                detailMagnetLink = "div.p-2:has(i.fa-magnet) a[href^='magnet:?xt=']",
            ),
        ),
    )
}
