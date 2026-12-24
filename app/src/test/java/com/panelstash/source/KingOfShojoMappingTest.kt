package com.panelstash.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures are cut from kingofshojo.com on 2026-12-24, trimmed to the markup the parsers read.
 */
class KingOfShojoMappingTest {

    private val catalogue = """
        <div class="listupd">
          <div class="bs">
            <div class="bsx">
              <a href="https://kingofshojo.com/manga/the-real-tycoon-all-by-myself/" title="The Real Tycoon, All By Myself">
                <div class="limit">
                  <div class="ply"></div>
                  <span class="type manhwa"></span>
                  <img src="https://cdn.kingofshojo.com/king-bucket/images/The-Real-Tycoon-All-By-Myself-193x278.jpg" class="ts-post-image wp-post-image attachment-medium size-medium" loading="lazy" title="The Real Tycoon, All By Myself" alt="The Real Tycoon, All By Myself"/>
                </div>
                <div class="bigor">
                  <div class="tt">The Real Tycoon, All By Myself</div>
                  <div class="adds"><div class="epxs">Chapter 37</div></div>
                </div>
              </a>
            </div>
          </div>
          <div class="bs">
            <div class="bsx">
              <a href="https://kingofshojo.com/manga/the-real-tycoon-all-by-myself/" title="The Real Tycoon, All By Myself">
                <div class="limit"><img src="https://cdn.kingofshojo.com/king-bucket/images/duplicate.jpg"/></div>
              </a>
            </div>
          </div>
          <div class="bs">
            <div class="bsx">
              <a href="https://kingofshojo.com/manga/please-forget-me/" title="Please Forget Me">
                <div class="limit"><img src="https://cdn.kingofshojo.com/king-bucket/images/Please-Forget-Me-193x278.jpg"/></div>
                <div class="bigor"><div class="tt">Please Forget Me</div></div>
              </a>
            </div>
          </div>
        </div>
    """.trimIndent()

    /** Captured from /manga/guard-pass/. */
    private val detail = """
        <div class="postbody full seriestu">
          <div class="seriestuhead">
            <h1 class="entry-title" itemprop="name">Guard pass</h1>
            <div class="entry-content entry-content-single" itemprop="description"><p>Read Guard pass / 가드패스<br />Lim Sejun likes to eat.</p></div>
          </div>
          <div class="seriestucont">
            <div class="seriestucontl">
              <div class="thumb" itemprop="image" itemscope itemtype="https://schema.org/ImageObject">
                <img src="https://cdn.kingofshojo.com/king-bucket/images/Guard-pass-193x278.png" class="attachment- size- wp-post-image" alt="Guard pass" title="Guard pass" itemprop="image" decoding="async" loading="lazy" />
              </div>
            </div>
            <div class="seriestucontr">
              <table class="infotable">
                <tbody>
                  <tr><td>Alternative</td><td>가드패스 / Guard Pass</td></tr>
                  <tr><td>Status</td><td>Ongoing</td></tr>
                  <tr><td>Type</td><td>Manga</td></tr>
                </tbody>
              </table>
              <div class="seriestugenre"><a href="https://kingofshojo.com/genres/action/" rel="tag">Action</a> <a href="https://kingofshojo.com/genres/adventure/" rel="tag">Adventure</a></div>
            </div>
          </div>
        </div>
    """.trimIndent()

    private val chapters = """
        <div class="eplister" id="chapterlist"><ul class="clstyle">
          <li data-num="175">
            <div class="chbox"><div class="eph-num">
              <a href="https://kingofshojo.com/guard-pass-chapter-175/">
                <span class="chapternum">Chapter 175</span>
                <span class="chapterdate">November 2026</span>
              </a>
            </div></div>
          </li>
          <li data-num="44.5">
            <div class="chbox"><div class="eph-num">
              <a href="https://kingofshojo.com/guard-pass-chapter-44-5/">
                <span class="chapternum">Chapter 44.5</span>
              </a>
            </div></div>
          </li>
          <li data-num="0">
            <div class="chbox"><div class="eph-num">
              <a href="https://kingofshojo.com/guard-pass-prologue/">
                <span class="chapternum">Prologue</span>
              </a>
            </div></div>
          </li>
          <li data-num="1" class="first-chapter">
            <div class="chbox"><div class="eph-num">
              <a href="https://kingofshojo.com/guard-pass-chapter-1/">
                <span class="chapternum">Chapter 1</span>
              </a>
            </div></div>
          </li>
        </ul></div>
    """.trimIndent()

    private val reader = """
        <div class="chapterbody">
          <div id="readerarea" class="rdminimal"><p><img decoding="async" src="https://cdn.kingofshojo.com/king-bucket/366645/41/a.webp" alt="a" title="Page 1"><br />
        <img decoding="async" src="https://cdn.kingofshojo.com/king-bucket/366645/41/b.webp" alt="b" title="Page 2"><br />
        <img decoding="async" src="https://cdn.kingofshojo.com/king-bucket/366645/41/a.webp" alt="a" title="Page 1"><br />
        <img decoding="async" src="https://cdn.kingofshojo.com/king-bucket/366645/41/c.webp" alt="c" title="Page 3"></p></div>
          <div id="readerarea-loading" style="text-align: center;"><img src="https://kingofshojo.com/wp-content/themes/mangareader/assets/img/readerarea.svg" /></div>
        </div>
    """.trimIndent()

    private val filterForm = """
        <form action="https://kingofshojo.com/manga/" class="filters " method="GET">
          <ul class="dropdown-menu c4 genrez">
            <li>
              <input class="genre-item " type="checkbox" id="genre-613" name="genre[]" value="613">
              <label for="genre-613">Action</label>
            </li>
            <li>
              <input class="genre-item " type="checkbox" id="genre-652" name="genre[]" value="652">
              <label for="genre-652">Adult</label>
            </li>
            <li>
              <input class="genre-item " type="checkbox" id="genre-74" name="genre[]" value="74">
              <label for="genre-74">Action</label>
            </li>
          </ul>
        </form>
        <select id="type"><option value="manhwa">Manhwa</option></select>
    """.trimIndent()

    @Test
    fun `catalogue keeps one row per slug and the title and cover the card states`() {
        val rows = parseKosCatalogue(catalogue)

        assertEquals(listOf("the-real-tycoon-all-by-myself", "please-forget-me"), rows.map { it.remoteId })
        assertEquals("The Real Tycoon, All By Myself", rows.first().title)
        assertEquals(
            "https://cdn.kingofshojo.com/king-bucket/images/The-Real-Tycoon-All-By-Myself-193x278.jpg",
            rows.first().coverUrl,
        )
        assertNull(rows.first().description)
    }

    @Test
    fun `detail maps title, alias, status, genres, cover and description`() {
        val manhwa = parseKosSeries(detail, "guard-pass", mapOf("action" to "613", "adventure" to "597"))

        assertEquals("Guard pass", manhwa.title)
        assertEquals(listOf("가드패스", "Guard Pass"), manhwa.aliases)
        assertEquals("Ongoing", manhwa.status)
        assertNull(manhwa.year)
        assertEquals(listOf("613", "597"), manhwa.genres.map { it.id })
        assertEquals(listOf("Action", "Adventure"), manhwa.genres.map { it.name })
        assertEquals(
            "https://cdn.kingofshojo.com/king-bucket/images/Guard-pass-193x278.png",
            manhwa.coverUrl,
        )
        assertTrue(manhwa.description!!.startsWith("Read Guard pass"))
    }

    @Test
    fun `a genre the filter form does not list keeps its slug`() {
        val manhwa = parseKosSeries(detail, "guard-pass", mapOf("action" to "613"))

        assertEquals(listOf("613", "adventure"), manhwa.genres.map { it.id })
    }

    @Test
    fun `chapters keep the path the site gave them and read in chapter order`() {
        val parsed = dedupeChapters(parseKosChapters(chapters))

        assertEquals(listOf("Prologue", "1", "44.5", "175"), parsed.map { it.numberText })
        assertEquals("guard-pass-prologue", parsed.first().remoteId)
        assertEquals("guard-pass-chapter-175", parsed.last().remoteId)
        assertEquals(0.0, parsed.first().sortKey!!, 0.0001)
        assertFalse(parsed.last().externalOnly)
    }

    @Test
    fun `a detail page with no title is treated as unavailable`() {
        val error = runCatching { parseKosSeries("<html><body>Just a moment...</body></html>", "x") }
            .exceptionOrNull()
        assertTrue(error is SourceError.Transient)
    }

    @Test
    fun `pages come from the reader area only, in order and without duplicates`() {
        val pages = parseKosPages(reader)

        assertEquals(3, pages.size)
        assertEquals(listOf(0, 1, 2), pages.map { it.index })
        assertEquals(
            listOf(
                "https://cdn.kingofshojo.com/king-bucket/366645/41/a.webp",
                "https://cdn.kingofshojo.com/king-bucket/366645/41/b.webp",
                "https://cdn.kingofshojo.com/king-bucket/366645/41/c.webp",
            ),
            pages.map { it.url },
        )
        assertTrue(pages.none { it.url.endsWith(".svg") })
    }

    @Test
    fun `the reader script supplies the pages when the markup is not rendered`() {
        val page = """
            <script>ts_reader.run({"post_id":1,"sources":[{"source":"Server 1","images":["https:\/\/cdn.kingofshojo.com\/a\/1.webp","https:\/\/cdn.kingofshojo.com\/a\/2.webp"]}]});</script>
        """.trimIndent()

        val pages = parseKosPages(page)

        assertEquals(
            listOf(
                "https://cdn.kingofshojo.com/a/1.webp",
                "https://cdn.kingofshojo.com/a/2.webp",
            ),
            pages.map { it.url },
        )
    }

    @Test
    fun `a numeric entity in a card title is decoded`() {
        val page = """
            <div class="bsx">
              <a href="https://kingofshojo.com/manga/love-test/" title="Isn&#8217;t Love Supposed to Be Unnecessary">
                <div class="limit"><img src="https://cdn.kingofshojo.com/cover.jpg"/></div>
              </a>
            </div>
        """.trimIndent()

        assertEquals(
            "Isn\u2019t Love Supposed to Be Unnecessary",
            parseKosCatalogue(page).single().title,
        )
    }

    @Test
    fun `genre terms pair the name with the lowest numeric id`() {
        val terms = parseKosGenreTerms(filterForm)

        assertEquals(mapOf("Action" to "74", "Adult" to "652"), terms)
    }
}
