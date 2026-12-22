package app.pianomaster.score

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

internal object Xml {
    fun parse(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            // 各平台支持的开关不同，不支持就跳过；外部实体另由下面的 EntityResolver 拦住
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
        builder.setErrorHandler(null)
        return try {
            builder.parse(ByteArrayInputStream(bytes))
        } catch (e: Exception) {
            throw ScoreFormatException("曲谱内容不是有效的 XML", e)
        }
    }

    fun escape(s: String): String = buildString(s.length + 8) {
        for (c in s) when {
            c == '&' -> append("&amp;")
            c == '<' -> append("&lt;")
            c == '>' -> append("&gt;")
            c == '"' -> append("&quot;")
            c < ' ' && c != '\n' && c != '\t' -> Unit
            else -> append(c)
        }
    }

    fun serialize(e: Element): String = StringBuilder().also { write(e, it) }.toString()

    private fun write(n: Node, out: StringBuilder) {
        when (n.nodeType) {
            Node.ELEMENT_NODE -> {
                n as Element
                out.append('<').append(n.tagName)
                for (i in 0 until n.attributes.length) {
                    val a = n.attributes.item(i)
                    out.append(' ').append(a.nodeName).append("=\"").append(escape(a.nodeValue)).append('"')
                }
                var c = n.firstChild
                if (c == null) {
                    out.append("/>")
                } else {
                    out.append('>')
                    while (c != null) { write(c, out); c = c.nextSibling }
                    out.append("</").append(n.tagName).append('>')
                }
            }
            Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> out.append(escape(n.nodeValue))
        }
    }
}

internal val Element.children: List<Element>
    get() {
        val out = ArrayList<Element>()
        var n = firstChild
        while (n != null) {
            if (n is Element) out.add(n)
            n = n.nextSibling
        }
        return out
    }

internal fun Element.child(name: String): Element? {
    var n = firstChild
    while (n != null) {
        if (n is Element && n.tagName == name) return n
        n = n.nextSibling
    }
    return null
}

internal fun Element.all(name: String): List<Element> = children.filter { it.tagName == name }
internal fun Element.has(name: String) = child(name) != null
internal fun Element.text(name: String): String? = child(name)?.textContent?.trim()
internal fun Element.int(name: String): Int? = text(name)?.toIntOrNull()
internal fun Element.attr(name: String): String? = getAttribute(name).takeIf { it.isNotEmpty() }
