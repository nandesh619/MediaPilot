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
    )
}
