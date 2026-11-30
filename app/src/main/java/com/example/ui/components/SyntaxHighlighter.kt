package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.example.data.model.EditorFileType
import com.example.ui.theme.SyntaxAttrName
import com.example.ui.theme.SyntaxComment
import com.example.ui.theme.SyntaxKeyword
import com.example.ui.theme.SyntaxNumber
import com.example.ui.theme.SyntaxString
import com.example.ui.theme.SyntaxTag
import com.example.ui.theme.SyntaxType

class CodeSyntaxVisualTransformation(
    private val fileType: EditorFileType,
    private val enabled: Boolean = true
) : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        if (!enabled || text.text.isEmpty()) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val highlighted = highlightCode(text.text, fileType)
        return TransformedText(highlighted, OffsetMapping.Identity)
    }

    companion object {
        private val xmlTagRegex = Regex("</?[A-Za-z0-9_.:-]+|/?>")
        private val xmlAttrRegex = Regex("\\b([A-Za-z0-9_.:-]+)(?=\\s*=)")
        private val stringRegex = Regex("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'")
        private val xmlCommentRegex = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        private val lineCommentRegex = Regex("//.*|#.*", RegexOption.MULTILINE)
        private val blockCommentRegex = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        private val numberRegex = Regex("\\b(0x[0-9a-fA-F]+|\\d+(\\.\\d+)?)\\b")
        private val smaliDirectiveRegex = Regex("\\.(class|super|source|field|method|end|locals|registers|param|prologue|line|annotation|subannotation|enum|array-data|sparse-switch|packed-switch)\\b")
        private val smaliRegisterRegex = Regex("\\b[vp]\\d+\\b")
        private val smaliTypeRegex = Regex("L[A-Za-z0-9_/$]+;")
        private val codeKeywordRegex = Regex(
            "\\b(package|import|class|interface|object|fun|val|var|public|private|protected|internal|static|final|void|return|if|else|when|for|while|try|catch|finally|new|true|false|null|override|suspend|data|sealed|enum|const|let|function|async|await|export|from)\\b"
        )
        private val jsonKeyRegex = Regex("\"([^\"]+)\"\\s*:")

        fun highlightCode(code: String, fileType: EditorFileType): AnnotatedString {
            return buildAnnotatedString {
                append(code)
                when (fileType) {
                    EditorFileType.XML, EditorFileType.HTML -> {
                        applyStyle(xmlTagRegex, code, SpanStyle(color = SyntaxTag))
                        applyStyle(xmlAttrRegex, code, SpanStyle(color = SyntaxAttrName))
                        applyStyle(stringRegex, code, SpanStyle(color = SyntaxString))
                        applyStyle(xmlCommentRegex, code, SpanStyle(color = SyntaxComment))
                    }
                    EditorFileType.SMALI -> {
                        applyStyle(smaliDirectiveRegex, code, SpanStyle(color = SyntaxKeyword))
                        applyStyle(smaliRegisterRegex, code, SpanStyle(color = SyntaxAttrName))
                        applyStyle(smaliTypeRegex, code, SpanStyle(color = SyntaxType))
                        applyStyle(numberRegex, code, SpanStyle(color = SyntaxNumber))
                        applyStyle(stringRegex, code, SpanStyle(color = SyntaxString))
                        applyStyle(Regex("#.*"), code, SpanStyle(color = SyntaxComment))
                    }
                    EditorFileType.JSON -> {
                        applyStyle(numberRegex, code, SpanStyle(color = SyntaxNumber))
                        applyStyle(Regex("\\b(true|false|null)\\b"), code, SpanStyle(color = SyntaxKeyword))
                        applyStyle(stringRegex, code, SpanStyle(color = SyntaxString))
                        jsonKeyRegex.findAll(code).forEach { match ->
                            val keyEnd = match.range.first + match.groupValues[1].length + 2
                            addStyle(SpanStyle(color = SyntaxAttrName), match.range.first, keyEnd)
                        }
                    }
                    EditorFileType.JAVA, EditorFileType.KOTLIN, EditorFileType.JAVASCRIPT, EditorFileType.CSS -> {
                        applyStyle(codeKeywordRegex, code, SpanStyle(color = SyntaxKeyword))
                        applyStyle(numberRegex, code, SpanStyle(color = SyntaxNumber))
                        applyStyle(stringRegex, code, SpanStyle(color = SyntaxString))
                        applyStyle(Regex("//.*"), code, SpanStyle(color = SyntaxComment))
                        applyStyle(blockCommentRegex, code, SpanStyle(color = SyntaxComment))
                    }
                    EditorFileType.PROPERTIES -> {
                        applyStyle(Regex("^[^=#\\n]+(?=\\s*=)", RegexOption.MULTILINE), code, SpanStyle(color = SyntaxAttrName))
                        applyStyle(Regex("^[#!].*", RegexOption.MULTILINE), code, SpanStyle(color = SyntaxComment))
                    }
                    EditorFileType.TXT -> {
                        // Plain text
                    }
                }
            }
        }

        private fun AnnotatedString.Builder.applyStyle(regex: Regex, input: String, style: SpanStyle) {
            regex.findAll(input).forEach { match ->
                if (match.range.first <= match.range.last && match.range.last < input.length) {
                    addStyle(style, match.range.first, match.range.last + 1)
                }
            }
        }
    }
}
