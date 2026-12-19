package dev.kindly.assistant.web

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import java.io.ByteArrayInputStream

/** What was read from a page. [needsScripts] is true when the page builds its content with scripts and so came back nearly empty. */
class PageContent(val title: String, val text: String, val links: List<Link>, val needsScripts: Boolean) {
    class Link(val label: String, val address: String)
}

/**
 * Turns a page into the text a person would read: the title, the headings and the body. Menus,
 * headers and footers, forms, scripts, styles and anything hidden are left out. It is
 * deliberately plain: the model is told what the page says, not how it looks.
 */
object PageText {
    private val NOT_CONTENT = "script, style, noscript, template, nav, footer, aside, form, svg, iframe, canvas, button, select, textarea, input, dialog"
    private val HIDDEN_STYLE = Regex("display\\s*:\\s*none|visibility\\s*:\\s*hidden", RegexOption.IGNORE_CASE)
    private val BLOCKS = setOf(
        "p", "div", "section", "article", "main", "ul", "ol", "table", "tr", "blockquote", "pre", "dl", "dd", "dt",
        "figure", "figcaption", "details", "summary", "address", "h1", "h2", "h3", "h4", "h5", "h6", "li", "header",
    )

    fun fromHtml(body: ByteArray, charset: String?, address: String): PageContent {
        val doc = try {
            Jsoup.parse(ByteArrayInputStream(body), charset?.takeIf { it.isNotBlank() }, address)
        } catch (e: Exception) {
            Jsoup.parse(ByteArrayInputStream(body), null, address)
        }
        val title = doc.title().trim().ifBlank { doc.selectFirst("h1")?.text().orEmpty() }
        val hadScripts = doc.select("script").isNotEmpty()

        doc.select(NOT_CONTENT).remove()
        // A page's own header (logo, menu) is dropped; the header of an article, which holds its headline, is kept.
        doc.select("header").filter { it.parents().none { p -> p.tagName() == "article" || p.tagName() == "main" } }.forEach { it.remove() }
        doc.select("[hidden], [aria-hidden=true], [type=hidden]").remove()
        doc.select("[style]").filter { HIDDEN_STYLE.containsMatchIn(it.attr("style")) }.forEach { it.remove() }

        val body0 = doc.body()
        val main = doc.selectFirst("main, [role=main], article")?.takeIf { flatten(it).length >= MIN_MAIN } ?: body0
        val text = flatten(main)

        val links = main.select("a[href]").asSequence()
            .map { it.text().trim() to it.absUrl("href") }
            .filter { (label, link) -> label.length >= 3 && link.startsWith("https://", ignoreCase = true) && link.length <= 200 }
            .distinctBy { it.second }
            .take(MAX_LINKS)
            .map { (label, link) -> PageContent.Link(label.take(80), link) }
            .toList()

        return PageContent(title, text, links, needsScripts = hadScripts && text.length < EMPTY_BELOW)
    }

    /** XML (a feed, for instance): the text inside the tags. */
    fun fromXml(body: ByteArray, charset: String?): PageContent {
        val doc = Jsoup.parse(String(body, charsetOf(charset)).replace("><", "> <"), "", Parser.xmlParser())
        return PageContent("", tidy(doc.text()), emptyList(), false)
    }

    /** Plain text and JSON are returned as they are. */
    fun fromPlain(body: ByteArray, charset: String?): PageContent = PageContent("", tidy(String(body, charsetOf(charset))), emptyList(), false)

    private fun charsetOf(name: String?) = runCatching { charset(name ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)

    private fun flatten(root: Element): String {
        val out = StringBuilder()
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                when (node) {
                    is TextNode -> out.append(node.wholeText.replace(Regex("\\s+"), " "))
                    is Element -> when {
                        node.tagName() == "br" -> out.append('\n')
                        node.tagName() == "li" -> out.append("\n- ")
                        node.tagName().length == 2 && node.tagName()[0] == 'h' && node.tagName()[1] in '1'..'6' ->
                            out.append("\n\n").append("#".repeat(node.tagName()[1] - '0')).append(' ')
                        node.tagName() in BLOCKS -> out.append('\n')
                        node.tagName() == "td" || node.tagName() == "th" -> out.append(' ')
                    }
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (node is Element && node.tagName() in BLOCKS) out.append('\n')
            }
        }, root)
        return tidy(out.toString())
    }

    /** Spaces collapsed, lines trimmed, and no more than one blank line in a row. */
    fun tidy(text: String): String =
        text.lines().map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

    private const val MIN_MAIN = 200
    private const val MAX_LINKS = 8
    private const val EMPTY_BELOW = 120
}
