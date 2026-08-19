package com.yiqiu.shirohaquiz.importer.wjx

import com.yiqiu.shirohaquiz.importer.model.ImportDiagnostics
import com.yiqiu.shirohaquiz.importer.model.ImportResult
import com.yiqiu.shirohaquiz.importer.model.ImportWarning
import com.yiqiu.shirohaquiz.importer.model.Option
import com.yiqiu.shirohaquiz.importer.model.Question
import com.yiqiu.shirohaquiz.importer.model.QuestionType
import com.yiqiu.shirohaquiz.importer.model.WarningLevel
import com.yiqiu.shirohaquiz.importer.validate.ImportValidator
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Connection
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

data class WjxImportPayload(
    val surveyTitle: String,
    val sourceUrl: String,
    val previewText: String,
    val result: ImportResult
)

object WjxImportClient {
    private const val MAX_BODY_SIZE = 10 * 1024 * 1024
    private val allowedDomains = listOf("wjx.cn", "wjx.com", "wjx.top")

    suspend fun fetch(rawUrl: String): WjxImportPayload = withContext(Dispatchers.IO) {
        val url = normalizeUrl(rawUrl)
        val response = Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36")
            .referrer("https://www.wjx.cn/")
            .timeout(20_000)
            .maxBodySize(MAX_BODY_SIZE)
            .followRedirects(true)
            .ignoreHttpErrors(true)
            .method(Connection.Method.GET)
            .execute()
        if (response.statusCode() !in 200..299) {
            throw IllegalStateException("问卷页面请求失败（HTTP ${response.statusCode()}）。")
        }
        val finalUrl = response.url().toString()
        requireAllowedWjxUrl(finalUrl)
        parse(response.parse(), finalUrl)
    }

    internal fun parseHtml(html: String, sourceUrl: String = "https://ks.wjx.com/vm/example.aspx"): WjxImportPayload =
        parse(Jsoup.parse(html, sourceUrl), sourceUrl)

    private fun parse(document: Document, sourceUrl: String): WjxImportPayload {
        val container = document.selectFirst("#divQuestion")
            ?: throw IllegalStateException("页面中没有找到问卷题目，链接可能已停止、未开放或需要登录。")
        val questionBlocks = container.select("div[topic]").filter { block ->
            block.parents().none { parent -> parent !== container && parent.hasAttr("topic") }
        }
        if (questionBlocks.isEmpty()) {
            throw IllegalStateException("页面已打开，但没有找到可解析的问卷题目。")
        }

        val skippedTypes = mutableMapOf<String, Int>()
        val questions = questionBlocks.mapNotNull { block ->
            parseQuestion(block, sourceUrl)?.also { parsed ->
                if (parsed.type == null) {
                    skippedTypes[parsed.typeCode] = (skippedTypes[parsed.typeCode] ?: 0) + 1
                }
            }?.question
        }
        if (questions.isEmpty()) {
            throw IllegalStateException("没有可导入的单选、多选、判断、填空或简答题。")
        }

        val title = extractSurveyTitle(document).ifBlank { "问卷星题库" }
        val warnings = ImportValidator.validate(questions).toMutableList()
        if (skippedTypes.isNotEmpty()) {
            val summary = skippedTypes.entries.sortedBy { it.key }
                .joinToString("、") { (type, count) -> "类型 $type：$count 题" }
            warnings += ImportWarning(
                level = WarningLevel.WARNING,
                message = "已跳过当前题库结构无法无损表示的问卷星题型（$summary）。"
            )
        }
        val missingAnswers = questions.count { question -> question.answer.isEmpty() }
        val notes = buildList {
            add("来源：$sourceUrl")
            add("问卷星页面只请求一次，解析服务器直接返回的题目结构。")
            if (missingAnswers > 0) add("有 $missingAnswers 题的页面未公开标准答案，请在预览中核对或补充。")
            if (skippedTypes.isNotEmpty()) add("部分矩阵、排序或其他特殊题型已跳过。")
        }
        val result = ImportResult(
            questions = questions,
            strategyName = "问卷星链接导入",
            warnings = warnings,
            diagnostics = ImportDiagnostics(
                normalizedLength = document.html().length,
                blockCount = questionBlocks.size,
                answeredCount = questions.count { it.answer.isNotEmpty() },
                candidateCount = 1,
                notes = notes
            )
        )
        return WjxImportPayload(
            surveyTitle = title,
            sourceUrl = sourceUrl,
            previewText = toStandardText(questions),
            result = result
        )
    }

    private data class ParsedQuestion(
        val typeCode: String,
        val type: QuestionType?,
        val question: Question?
    )

    private fun parseQuestion(block: Element, sourceUrl: String): ParsedQuestion? {
        val typeCode = block.attr("type").ifBlank { "0" }
        val number = block.attr("topic").ifBlank {
            Regex("\\d+").find(block.id())?.value.orEmpty()
        }
        val title = extractQuestionTitle(block, number)
        if (title.isBlank()) return null

        val optionElements = choiceOptionElements(block)
        val options = optionElements.mapIndexedNotNull { index, element ->
            val text = extractOptionText(element)
            text.takeIf { it.isNotBlank() }?.let { Option(optionKey(index), it) }
        }
        val correctIndices = optionElements.mapIndexedNotNull { index, element ->
            index.takeIf { element.attr("ans") == "1" || element.select("[ans=1]").isNotEmpty() }
        }.filter { it < options.size }

        val mappedType = when (typeCode) {
            "3", "5", "7" -> if (correctIndices.size > 1) QuestionType.MULTIPLE else QuestionType.SINGLE
            "4" -> QuestionType.MULTIPLE
            "1" -> QuestionType.BLANK
            "2" -> QuestionType.SHORT
            else -> null
        }
        if (mappedType == null) return ParsedQuestion(typeCode, null, null)

        val judgeType = mappedType == QuestionType.SINGLE && isJudgeOptions(options)
        val finalType = if (judgeType) QuestionType.JUDGE else mappedType
        val answer = when (finalType) {
            QuestionType.JUDGE -> correctIndices.firstOrNull()?.let { index ->
                val text = options.getOrNull(index)?.text.orEmpty()
                when {
                    isJudgeTrue(text) -> listOf("正确")
                    isJudgeFalse(text) -> listOf("错误")
                    else -> emptyList()
                }
            }.orEmpty()
            QuestionType.SINGLE, QuestionType.MULTIPLE -> correctIndices.mapNotNull { options.getOrNull(it)?.key }
            QuestionType.BLANK, QuestionType.SHORT -> emptyList()
        }
        val finalOptions = if (finalType == QuestionType.JUDGE && options.size < 2) {
            listOf(Option("A", "正确"), Option("B", "错误"))
        } else {
            options
        }
        val question = Question(
            number = number,
            type = finalType,
            question = title,
            options = finalOptions,
            answer = answer,
            tags = listOf("问卷星"),
            source = sourceUrl
        )
        return ParsedQuestion(typeCode, finalType, question)
    }

    private fun choiceOptionElements(block: Element): List<Element> {
        val controlOptions = block.select(".ui-controlgroup > div")
        if (controlOptions.isNotEmpty()) return controlOptions
        val listOptions = block.select("ul > li")
        if (listOptions.isNotEmpty()) return listOptions
        return block.select("select > option").filterIndexed { index, option ->
            index > 0 || option.attr("value").isNotBlank()
        }
    }

    private fun extractOptionText(element: Element): String {
        val text = element.selectFirst(".label")?.text().orEmpty().ifBlank {
            element.selectFirst("label")?.text().orEmpty()
        }.ifBlank {
            element.text()
        }.ifBlank {
            listOf("title", "data-title", "data-text", "aria-label", "value")
                .firstNotNullOfOrNull { attribute -> element.attr(attribute).takeIf { it.isNotBlank() } }
                .orEmpty()
        }
        return normalizeText(text).replace(Regex("^[A-Za-zＡ-Ｚａ-ｚ][.、．:：)）]\\s*"), "")
    }

    private fun extractQuestionTitle(block: Element, number: String): String {
        val raw = block.selectFirst(".topichtml")?.text().orEmpty().ifBlank {
            block.selectFirst(".field-label")?.text().orEmpty()
        }
        return normalizeText(raw)
            .replace(Regex("^\\s*(?:第\\s*)?${Regex.escape(number)}\\s*(?:题)?[.、．:：)）]?\\s*"), "")
            .replace("【单选题】", "")
            .replace("【多选题】", "")
            .trim()
    }

    private fun extractSurveyTitle(document: Document): String {
        val selectors = listOf(
            "#divTitle h1", "#divTitle", ".surveytitle", ".survey-title",
            ".surveyTitle", ".wjdcTitle", ".htitle", ".topic_tit", "#htitle", "#lbTitle"
        )
        val raw = selectors.firstNotNullOfOrNull { selector ->
            document.selectFirst(selector)?.text()?.takeIf { it.isNotBlank() }
        }.orEmpty().ifBlank { document.title() }
        return normalizeText(raw)
            .replace(Regex("\\s*[-_|]?\\s*问卷星\\s*$", RegexOption.IGNORE_CASE), "")
            .trim(' ', '-', '_', '|')
    }

    private fun normalizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) throw IllegalArgumentException("请先粘贴问卷星链接。")
        val candidate = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        requireAllowedWjxUrl(candidate)
        return candidate
    }

    private fun requireAllowedWjxUrl(url: String) {
        val uri = runCatching { URI(url) }.getOrNull()
            ?: throw IllegalArgumentException("问卷星链接格式不正确。")
        if (uri.scheme !in listOf("http", "https")) {
            throw IllegalArgumentException("问卷星链接必须使用 http 或 https。")
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank() || allowedDomains.none { domain -> host == domain || host.endsWith(".$domain") }) {
            throw IllegalArgumentException("请输入 wjx.cn、wjx.com 或 wjx.top 的问卷链接。")
        }
    }

    private fun isJudgeOptions(options: List<Option>): Boolean {
        if (options.size != 2) return false
        val texts = options.map { normalizeText(it.text) }
        return texts.any(::isJudgeTrue) && texts.any(::isJudgeFalse)
    }

    private fun isJudgeTrue(value: String): Boolean =
        normalizeText(value).lowercase() in setOf("正确", "对", "是", "√", "✓", "true", "t")

    private fun isJudgeFalse(value: String): Boolean =
        normalizeText(value).lowercase() in setOf("错误", "错", "否", "×", "✗", "false", "f")

    private fun normalizeText(value: String): String = value.replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()

    private fun optionKey(index: Int): String = ('A'.code + index).toChar().toString()

    internal fun toStandardText(questions: List<Question>): String = questions.joinToString("\n\n") { question ->
        buildString {
            append(question.number.ifBlank { (questions.indexOf(question) + 1).toString() })
            append(". ")
            appendLine(question.question)
            question.options.forEach { option -> appendLine("${option.key}. ${option.text}") }
            if (question.answer.isNotEmpty()) append("答案：${question.answer.joinToString("")}")
        }.trimEnd()
    }
}
