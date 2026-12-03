package com.sakura.aitranslator.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sakura.aitranslator.core.InlineToken
import com.sakura.aitranslator.core.MarkdownParser
import com.sakura.aitranslator.core.ResultBlock
import com.sakura.aitranslator.ui.theme.MonoTextStyle

@Composable
private fun rememberAnnotatedTokens(text: String, isDict: Boolean): AnnotatedString {
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val onSurface = MaterialTheme.colorScheme.onSurface
    val ipaBg = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f)
    val onIpa = MaterialTheme.colorScheme.onSecondaryContainer

    return remember(text, isDict, codeBg, onSurface, ipaBg, onIpa) {
        val tokens = MarkdownParser.parseInlineTokens(text, isDict)
        buildAnnotatedString {
            for (tok in tokens) {
                when (tok) {
                    is InlineToken.Text -> append(tok.value)
                    is InlineToken.Bold -> {
                        pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = onSurface))
                        append(tok.value)
                        pop()
                    }
                    is InlineToken.Italic -> {
                        pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                        append(tok.value)
                        pop()
                    }
                    is InlineToken.Code -> {
                        pushStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.5.sp,
                                background = codeBg,
                                color = onSurface,
                            )
                        )
                        append(" ${tok.value} ")
                        pop()
                    }
                    is InlineToken.Ipa -> {
                        pushStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                background = ipaBg,
                                color = onIpa,
                            )
                        )
                        append(" ${tok.value} ")
                        pop()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResultView(
    text: String,
    mode: String = "text",
    busy: Boolean = false,
    rawMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val isDict = mode == "dict"
    if (text.isEmpty()) {
        Text(
            text = if (busy) "正在生成译文…" else "译文将显示在此处…",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.outline,
            modifier = modifier,
        )
        return
    }

    if (rawMode) {
        SelectionContainer(modifier = modifier) {
            Text(
                text = text,
                style = MonoTextStyle.copy(
                    fontSize = 14.5.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                ),
            )
        }
        return
    }

    val blocks = remember(text, isDict) {
        MarkdownParser.parseResultBlocks(text, isDict)
    }

    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is ResultBlock.Heading -> {
                        if (block.level <= 2) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (block.text.isNotEmpty()) {
                                        Text(
                                            text = rememberAnnotatedTokens(block.text, isDict),
                                            fontSize = 19.sp,
                                            lineHeight = 26.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    if (!block.ipa.isNullOrEmpty()) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                                        ) {
                                            Text(
                                                text = block.ipa,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 12.5.sp,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = rememberAnnotatedTokens(block.text, isDict),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )
                            }
                        }
                    }

                    is ResultBlock.Code -> {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                    RoundedCornerShape(14.dp),
                                ),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.78f),
                        ) {
                            Column(
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (block.lang.isNotEmpty()) {
                                    Text(
                                        text = block.lang,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    text = block.code,
                                    style = MonoTextStyle.copy(
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    ),
                                )
                            }
                        }
                    }

                    is ResultBlock.ListBlock -> {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            block.items.forEachIndexed { idx, item ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    if (block.ordered) {
                                        Text(
                                            text = "${idx + 1}.",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(end = 6.dp, top = 1.dp),
                                        )
                                    } else if (item.pos != null) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            modifier = Modifier.padding(end = 8.dp, top = 2.dp),
                                        ) {
                                            Text(
                                                text = item.pos,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .padding(top = 9.dp, end = 8.dp)
                                                .size(6.dp)
                                                .background(
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                                                    CircleShape,
                                                )
                                        )
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        if (block.ordered && item.pos != null) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MaterialTheme.colorScheme.primaryContainer,
                                                ) {
                                                    Text(
                                                        text = item.pos,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    )
                                                }
                                                Text(
                                                    text = rememberAnnotatedTokens(item.text, isDict),
                                                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        } else {
                                            Text(
                                                text = rememberAnnotatedTokens(item.text, isDict),
                                                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                        item.subLines.forEach { sub ->
                                            Text(
                                                text = rememberAnnotatedTokens(sub, isDict),
                                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    is ResultBlock.Blockquote -> {
                        val borderColor = MaterialTheme.colorScheme.primary
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainer,
                                    RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp),
                                )
                                .drawBehind {
                                    drawLine(
                                        color = borderColor,
                                        start = Offset(1.5.dp.toPx(), 0f),
                                        end = Offset(1.5.dp.toPx(), size.height),
                                        strokeWidth = 3.dp.toPx(),
                                    )
                                }
                                .padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                block.lines.forEach { line ->
                                    Text(
                                        text = rememberAnnotatedTokens(line, isDict),
                                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    is ResultBlock.Divider -> {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 2.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }

                    is ResultBlock.Paragraph -> {
                        Text(
                            text = rememberAnnotatedTokens(block.lines.joinToString("\n"), isDict),
                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
