package com.panelstash.source

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import java.io.IOException

/**
 * King of Shojo, a WordPress site on the same Manga Reader theme as Arena Scans, served as HTML.
 *
 * Identity: a series is the slug the catalogue files it under (`"spectres"`), and a chapter keeps
 * the path its reader page lives at (`"spectres-chapter-41"`), because the link itself is the
 * only thing that knows how the site spells it.
 *
 * Provenance:
 *
 *   GET /manga/?order=update&page={n}                  newest catalogue, forty posters a page
 *   GET /manga/?order=popular&page={n}                 most-read catalogue
 *   GET /manga/?status=&genre[]={term}&page={n}        status and genre filter, forty a page
 *   GET /?s={query} and /page/{n}/?s={query}           search, ten rows a page
 *   GET /manga/{slug}/                                 detail, genres and the whole chapter list
 *   GET /{chapterPath}/                                reader page, pages as plain image tags
 *
 * The archive takes a genre as a numeric WordPress term id (`genre[]=613`), not the slug its
 * own genre links use. The filter form pairs every id with a name, so a genre name becomes its
 * term id. The chapter list arrives whole on the detail page, so a long run is one request.
 */
class KingOfShojoSource(
    private val client: HttpClient,
    private val gate: SourceGate,
) : Source {

    override val id = "kingofshojo"

    override val name = "King of Shojo"

    override val description = "Shoujo and romance scanlation site. Large catalogue, complete chapter lists."

    override val capabilities = SourceCapabilities(
        sorts = setOf(BrowseSort.LATEST, BrowseSort.POPULAR),
        genres = true,
        titleGenres = true,
        status = true,
    )

    /** Politeness: a detail page is a few hundred KB of markup. */
    private val limiter = RateLimiter(350)

    @Volatile
    private var cachedGenres: List<SourceGenre>? = null

    /** Genre name -> numeric term id, as the archive's filter form spells them. */
    @Volatile
    private var cachedTerms: Map<String, String>? = null

    /** Detail and chapter list are the same page, so opening a title reads it once. */
    @Volatile
    private var cachedDetail: Triple<String, String, Long>? = null

    override suspend fun browse(
        sort: BrowseSort,
        tagId: String?,
        filter: BrowseFilter,
        offset: Int,
        limit: Int,
    ): List<SourceManhwa> {
        val page = offset / PAGE_SIZE + 1
        val skip = offset % PAGE_SIZE
        val tag = resolveTag(tagId)
        val body = request("/manga/") {
            html()
            parameter("order", if (sort == BrowseSort.POPULAR) "popular" else "update")
            parameter("page", page)
            kosStatus(filter.status)?.let { parameter("status", it) }
            tag?.let { parameter("genre[]", it) }
        }
        return parseKosCatalogue(body).drop(skip).take(limit)
    }

    override suspend fun search(query: String, offset: Int, limit: Int): List<SourceManhwa> {
        if (query.isBlank()) return browse(BrowseSort.LATEST, null, BrowseFilter.None, offset, limit)
        val page = offset / SEARCH_PAGE + 1
        val skip = offset % SEARCH_PAGE
        val path = if (page == 1) "/" else "/page/$page/"
        val body = request(path) {
            html()
            parameter("s", query.trim())
        }
        return parseKosCatalogue(body).drop(skip).take(limit)
    }

    override suspend fun genres(): List<SourceGenre> {
        cachedGenres?.let { return it }
        val genres = genreTerms()
            .entries
            .sortedBy { it.key }
            .map { (name, id) -> SourceGenre(id = id, name = name) }
        if (genres.isNotEmpty()) cachedGenres = genres
        return genres
    }

    override suspend fun manhwa(remoteId: String): SourceManhwa {
        val terms = genreTerms().entries.associate { (name, id) -> name.lowercase() to id }
        return parseKosSeries(detailPage(remoteId), remoteId, terms)
    }

    override suspend fun chapters(manhwaRemoteId: String, language: String): List<SourceChapter> {
        val body = detailPage(manhwaRemoteId)
        return dedupeChapters(parseKosChapters(body))
    }

    override suspend fun pages(chapterRemoteId: String, quality: PageQuality): PageSet {
        val path = chapterRemoteId.trim('/')
        if (path.isEmpty()) throw SourceError.Unavailable()
        val body = request("/$path/") { html() }
        val images = parseKosPages(body)
        if (images.isEmpty()) throw SourceError.Unavailable()
        return PageSet(images = images)
    }

    /**
     * The archive takes a genre as a term id while this source names a genre by the id in
     * [genres], which is already that term id. A name or slug is still accepted, so a title's
     * own genre chip filters the same way.
     */
    private suspend fun resolveTag(tagId: String?): String? {
        val tag = tagId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (tag.all { it.isDigit() }) return tag
        val wanted = tag.replace('-', ' ').trim()
        return genreTerms().entries
            .firstOrNull { (name, _) -> name.equals(wanted, ignoreCase = true) || name.equals(tag, ignoreCase = true) }
            ?.value
    }

    private suspend fun genreTerms(): Map<String, String> {
        cachedTerms?.let { return it }
        val terms = parseKosGenreTerms(request("/manga/") { html() })
        if (terms.isNotEmpty()) cachedTerms = terms
        return terms
    }

    /** One detail page serves both the title and its chapter list. */
    private suspend fun detailPage(remoteId: String): String {
        val now = System.currentTimeMillis()
        cachedDetail?.let { (id, body, at) ->
            if (id == remoteId && now - at < DETAIL_CACHE_MS) return body
        }
        val body = request("/manga/$remoteId/") { html() }
        cachedDetail = Triple(remoteId, body, now)
        return body
    }

    private suspend fun request(
        path: String,
        configure: HttpRequestBuilder.() -> Unit = { html() },
    ): String {
        if (gate.isBlocked()) throw SourceError.Banned()
        limiter.acquire()
        val response = try {
            client.get("$BASE$path") {
                configure()
                header("Referer", "$BASE/")
            }
        } catch (error: IOException) {
            throw SourceError.Offline(error)
        }

        return when {
            response.status == HttpStatusCode.TooManyRequests -> throw SourceError.RateLimited(null)
            response.status == HttpStatusCode.Forbidden -> {
                gate.block()
                throw SourceError.Banned()
            }

            response.status == HttpStatusCode.NotFound -> throw SourceError.Unavailable()
            response.status.value >= 500 -> throw SourceError.Transient()
            !response.status.isSuccess() -> throw SourceError.Transient()
            else -> response.bodyAsText()
        }
    }

    private fun HttpRequestBuilder.html() {
        header("Accept", "text/html,application/xhtml+xml")
    }

    private companion object {
        const val BASE = "https://kingofshojo.com"

        /** Rows the archive grid lists on one page. */
        const val PAGE_SIZE = 40

        /** Rows a search answer lists on one page. */
        const val SEARCH_PAGE = 10

        /** Long enough to serve detail and chapters together, short enough to see new chapters. */
        const val DETAIL_CACHE_MS = 60_000L
    }
}

private fun kosStatus(status: StatusFilter): String? = when (status) {
    StatusFilter.ANY -> null
    StatusFilter.ONGOING -> "ongoing"
    StatusFilter.COMPLETED -> "completed"
    StatusFilter.HIATUS -> "hiatus"
    // The form has no value for cancelled; asking for it answers an empty catalogue.
    StatusFilter.CANCELLED -> "cancelled"
}

/** A poster card: the title anchor carries the slug and title, the cover sits in the same card. */
private val KOS_CARD = Regex(
    """<div class="bsx">\s*<a href="https://kingofshojo\.com/manga/([^"]+)/" title="([^"]*)"""",
)

private val KOS_COVER = Regex("""<img[^>]+src="([^"]+)"""")

internal fun parseKosCatalogue(html: String): List<SourceManhwa> {
    val rows = LinkedHashMap<String, SourceManhwa>()
    for (card in KOS_CARD.findAll(html)) {
        val slug = card.groupValues[1].trim('/')
        if (slug.isEmpty() || slug in rows) continue
        val title = unescapeHtml(card.groupValues[2]).trim()
        if (title.isEmpty()) continue
        val window = html.substring(card.range.first, minOf(html.length, card.range.first + 2_000))
        rows[slug] = SourceManhwa(
            remoteId = slug,
            title = title,
            // Synopsis, status and year are only on the detail page.
            description = null,
            coverUrl = KOS_COVER.find(window)?.groupValues?.get(1)?.takeIf { it.isNotBlank() },
            year = null,
            status = null,
        )
    }
    return rows.values.toList()
}

private val KOS_TITLE = Regex(
    """<h1[^>]*class="[^"]*entry-title[^"]*"[^>]*>(.*?)</h1>""",
    RegexOption.DOT_MATCHES_ALL,
)
private val KOS_DESCRIPTION = Regex(
    """<div class="entry-content entry-content-single[^"]*"[^>]*>(.*?)</div>""",
    RegexOption.DOT_MATCHES_ALL,
)
private val KOS_THUMB = Regex(
    """<div class="thumb"[^>]*>\s*<img[^>]*src="([^"]+)"""",
    RegexOption.DOT_MATCHES_ALL,
)
private val KOS_STATUS = Regex(
    """<td>\s*Status\s*</td>\s*<td>\s*([^<]*)</td>""",
    RegexOption.IGNORE_CASE,
)
private val KOS_ALTERNATIVE = Regex(
    """<td>\s*Alternative\s*</td>\s*<td[^>]*>(.*?)</td>""",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
)
private val KOS_GENRE_BLOCK = Regex(
    """<div class="seriestugenre">(.*?)</div>""",
    RegexOption.DOT_MATCHES_ALL,
)
private val KOS_GENRE = Regex(
    """href="https://kingofshojo\.com/genres/([^"/]+)/"[^>]*>([^<]+)</a>""",
)

/**
 * [genreTermIds] maps the lowercase genre name to the numeric term id the archive filter takes.
 * A genre the filter form does not list keeps the slug from its own link rather than vanishing.
 */
internal fun parseKosSeries(
    html: String,
    remoteId: String,
    genreTermIds: Map<String, String> = emptyMap(),
): SourceManhwa {
    val title = KOS_TITLE.find(html)?.groupValues?.get(1)?.let(::stripHtml)?.trim()
    if (title.isNullOrBlank()) throw SourceError.Transient()
    val genres = KOS_GENRE_BLOCK.find(html)?.groupValues?.get(1)
        ?.let { block ->
            KOS_GENRE.findAll(block)
                .map { row ->
                    val name = unescapeHtml(row.groupValues[2]).trim()
                    val slug = row.groupValues[1]
                    SourceGenre(id = genreTermIds[name.lowercase()] ?: slug, name = name)
                }
                .filter { it.name.isNotEmpty() }
                .distinctBy { it.id }
                .toList()
        }
        .orEmpty()
    val aliases = KOS_ALTERNATIVE.find(html)?.groupValues?.get(1)
        ?.let(::stripHtml)
        ?.split('/', '\n', '\r')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.distinct()
        .orEmpty()
    return SourceManhwa(
        remoteId = remoteId,
        title = title,
        description = KOS_DESCRIPTION.find(html)?.groupValues?.get(1)
            ?.let(::stripHtml)
            ?.takeIf { it.isNotBlank() },
        coverUrl = KOS_THUMB.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() },
        year = null,
        status = KOS_STATUS.find(html)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() },
        genres = genres,
        aliases = aliases,
    )
}

/**
 * One chapter row: the number the site filed it under around the link and its label. The label
 * is not assumed to be numbered, so a prologue or a side story keeps its own text.
 */
private val KOS_CHAPTER = Regex(
    """<li data-num="[^"]*"[^>]*>\s*<div class="chbox">\s*<div class="eph-num">\s*<a href="https://kingofshojo\.com/([^"]+)"[^>]*>\s*<span class="chapternum">\s*([^<]{0,80})""",
    RegexOption.DOT_MATCHES_ALL,
)

internal fun parseKosChapters(html: String): List<SourceChapter> {
    val start = html.indexOf("id=\"chapterlist\"")
    val scope = if (start >= 0) html.substring(start) else html
    val chapters = mutableListOf<SourceChapter>()
    for (row in KOS_CHAPTER.findAll(scope)) {
        val path = row.groupValues[1].trim('/')
        if (path.isEmpty()) continue
        val label = chapterLabel(row.groupValues[2]) ?: chapterLabel(path.replace('-', ' ')) ?: continue
        chapters += SourceChapter(
            remoteId = path,
            numberText = label.numberText,
            sortKey = label.sortKey,
            title = null,
            language = "en",
            // The count arrives with the images on first read.
            pageCount = 0,
            externalOnly = false,
        )
    }
    if (chapters.isEmpty()) throw SourceError.Transient()
    return chapters
}

private val KOS_READER_AREA = Regex(
    """<div id="readerarea"[^>]*>(.*?)</div>""",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
)
private val KOS_IMG_SRC = Regex("""<img[^>]+src="([^"]+)"""", RegexOption.IGNORE_CASE)
private val KOS_SCRIPT_IMAGES = Regex(""""images"\s*:\s*\[(.*?)\]""", RegexOption.DOT_MATCHES_ALL)
private val KOS_QUOTED_URL = Regex(""""([^"]+)"""")

/**
 * Pages are the images inside the reader area. The theme also repeats the whole list in the
 * `ts_reader.run` script, so that list is read when the markup carries no rendered pages.
 */
internal fun parseKosPages(html: String): List<PageImage> {
    val area = KOS_READER_AREA.find(html)?.groupValues?.get(1)
    val rendered = area
        ?.let { block ->
            KOS_IMG_SRC.findAll(block)
                .map { unescapeHtml(it.groupValues[1]).trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .toList()
        }
        .orEmpty()
    val urls = if (rendered.isNotEmpty()) {
        rendered
    } else {
        KOS_SCRIPT_IMAGES.findAll(html)
            .flatMap { block ->
                KOS_QUOTED_URL.findAll(block.groupValues[1])
                    .map { it.groupValues[1].replace("\\/", "/").replace("\\\\", "\\") }
            }
            .map { unescapeHtml(it).trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }
    return urls.mapIndexed { index, url -> PageImage(index = index, url = url) }
}

/** The archive's genre checkboxes pair each term id with its name, cut from /manga/. */
private val KOS_TERM = Regex(
    """id="genre-(\d+)"[^>]*name="genre\[\]"[^>]*value="(\d+)"[^>]*>\s*<label for="genre-\d+">([^<]+)</label>""",
)

internal fun parseKosGenreTerms(html: String): Map<String, String> {
    val terms = LinkedHashMap<String, String>()
    for (row in KOS_TERM.findAll(html)) {
        val id = row.groupValues[1].toIntOrNull() ?: continue
        val name = unescapeHtml(row.groupValues[3]).trim()
        if (name.isEmpty()) continue
        val current = terms[name]?.toIntOrNull()
        if (current == null || id < current) terms[name] = id.toString()
    }
    return terms
}
