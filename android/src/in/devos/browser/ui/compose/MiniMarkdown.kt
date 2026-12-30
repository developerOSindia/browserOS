package `in`.devos.browser.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.privacy.PrivacyEngine

private sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Bullet(val marker: String, val text: String) : MdBlock()
    data class CodeBlock(val lang: String, val code: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class CitationRow(val links: List<Pair<String, String>>) : MdBlock()
}

private val mdLinkRegex = Regex("\\[([^\\]]+)]\\((https://[^\\s)]+)\\)")
private val mdBulletRegex = Regex("^\\s*([-*•])\\s+(.*)$")
private val mdNumberRegex = Regex("^\\s*(\\d+\\.)\\s+(.*)$")

/**
 * Lightweight, zero-dependency Compose Markdown renderer for AI Chat and Agent reports.
 * Supports headings, bullets, numbered lists, **bold**, `inline code`, fenced code blocks
 * with 1-tap Copy, and tappable HTTPS citation chips (validated via PrivacyEngine).
 */
@Composable
fun MiniMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    baseColor: Color = LocalBrowserOsColors.current.text,
    fontSize: TextUnit = 14.5.sp,
    onOpenUrl: ((String) -> Unit)? = null
) {
    val c = LocalBrowserOsColors.current
    val ctx = LocalContext.current
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    Text(
                        text = formatInlineMarkdown(block.text, baseColor, c.cyanText),
                        color = baseColor,
                        fontSize = when (block.level) {
                            1 -> (fontSize.value + 3.5f).sp
                            2 -> (fontSize.value + 2f).sp
                            else -> (fontSize.value + 0.8f).sp
                        },
                        fontWeight = FontWeight.Bold,
                        lineHeight = (fontSize.value + 7f).sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                is MdBlock.Bullet -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = block.marker,
                            color = if (block.marker == "•") c.orangeText else c.cyanText,
                            fontSize = fontSize,
                            fontWeight = FontWeight.Bold,
                            lineHeight = (fontSize.value + 6f).sp
                        )
                        Text(
                            text = formatInlineMarkdown(block.text, baseColor, c.cyanText),
                            color = baseColor,
                            fontSize = fontSize,
                            lineHeight = (fontSize.value + 6f).sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MdBlock.CodeBlock -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = if (c.isDark) Color(0xFF0A0D14) else Color(0xFF1A1F2C),
                        border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.12f))
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = block.lang.ifBlank { "code" },
                                    color = Color(0xFF9AA4B8),
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "Copy",
                                    color = BrandPalette.Cyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable {
                                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("code", block.code))
                                        Toast.makeText(ctx, "Copied code", Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                            Text(
                                text = block.code,
                                color = Color(0xFFE6EDF6),
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp)
                            )
                        }
                    }
                }

                is MdBlock.CitationRow -> {
                    if (block.links.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(top = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            block.links.forEachIndexed { idx, (label, url) ->
                                Surface(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(enabled = onOpenUrl != null && PrivacyEngine.isPublicHttpsUrl(url)) {
                                            onOpenUrl?.invoke(url)
                                        },
                                    shape = CircleShape,
                                    color = c.surface,
                                    border = BorderStroke(0.75.dp, appleSpecularBorder(c.isDark, BrandPalette.Cyan))
                                ) {
                                    Text(
                                        text = "${idx + 1}. ${label.take(28)}",
                                        color = c.cyanText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                is MdBlock.Paragraph -> {
                    Text(
                        text = formatInlineMarkdown(block.text, baseColor, c.cyanText),
                        color = baseColor,
                        fontSize = fontSize,
                        lineHeight = (fontSize.value + 6f).sp
                    )
                }
            }
        }
    }
}

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val lines = raw.replace("\r\n", "\n").split('\n')
    var i = 0
    val extractedLinks = mutableListOf<Pair<String, String>>()
    val paraBuf = mutableListOf<String>()

    fun flushPara() {
        if (paraBuf.isNotEmpty()) {
            val joined = paraBuf.joinToString("\n").trim()
            if (joined.isNotEmpty()) out.add(MdBlock.Paragraph(joined))
            paraBuf.clear()
        }
    }

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.startsWith("```")) {
            flushPara()
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            out.add(MdBlock.CodeBlock(lang, codeLines.joinToString("\n")))
            i++
            continue
        }

        if (trimmed.isEmpty()) {
            flushPara()
            i++
            continue
        }

        // Collect all safe public HTTPS markdown links as clickable source pills
        mdLinkRegex.findAll(trimmed).forEach { m ->
            val label = m.groupValues[1].trim()
            val url = m.groupValues[2].trim()
            if (PrivacyEngine.isPublicHttpsUrl(url) && extractedLinks.none { it.second == url }) {
                extractedLinks.add(label to url)
            }
        }

        when {
            trimmed.startsWith("### ") -> {
                flushPara()
                out.add(MdBlock.Heading(3, trimmed.removePrefix("### ").trim()))
            }
            trimmed.startsWith("## ") -> {
                flushPara()
                out.add(MdBlock.Heading(2, trimmed.removePrefix("## ").trim()))
            }
            trimmed.startsWith("# ") -> {
                flushPara()
                out.add(MdBlock.Heading(1, trimmed.removePrefix("# ").trim()))
            }
            else -> {
                val bm = mdBulletRegex.matchEntire(line)
                val nm = mdNumberRegex.matchEntire(line)
                if (bm != null) {
                    flushPara()
                    out.add(MdBlock.Bullet("•", bm.groupValues[2].trim()))
                } else if (nm != null) {
                    flushPara()
                    out.add(MdBlock.Bullet(nm.groupValues[1], nm.groupValues[2].trim()))
                } else {
                    paraBuf.add(trimmed)
                }
            }
        }
        i++
    }
    flushPara()
    if (extractedLinks.isNotEmpty()) {
        out.add(MdBlock.CitationRow(extractedLinks.take(8)))
    }
    return out
}

private fun formatInlineMarkdown(text: String, baseColor: Color, linkColor: Color): AnnotatedString {
    // Strip markdown link syntax down to clean label text so inline prose stays crisp
    val linkClean = mdLinkRegex.replace(text) { m -> m.groupValues[1] }
    return buildAnnotatedString {
        var idx = 0
        while (idx < linkClean.length) {
            when {
                linkClean.startsWith("**", idx) -> {
                    val end = linkClean.indexOf("**", idx + 2)
                    if (end > idx + 2) {
                        pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = baseColor))
                        append(linkClean.substring(idx + 2, end))
                        pop()
                        idx = end + 2
                    } else {
                        append("**")
                        idx += 2
                    }
                }
                linkClean[idx] == '`' -> {
                    val end = linkClean.indexOf('`', idx + 1)
                    if (end > idx + 1) {
                        pushStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = linkColor.copy(alpha = 0.14f),
                                color = linkColor,
                                fontSize = 12.5.sp
                            )
                        )
                        append(linkClean.substring(idx + 1, end))
                        pop()
                        idx = end + 1
                    } else {
                        append('`')
                        idx++
                    }
                }
                else -> {
                    append(linkClean[idx])
                    idx++
                }
            }
        }
    }
}
