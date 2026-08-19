package com.yiqiu.shirohaquiz.importer.wjx

import com.yiqiu.shirohaquiz.importer.model.ImportDiagnostics
import com.yiqiu.shirohaquiz.importer.model.ImportResult
import com.yiqiu.shirohaquiz.importer.model.ImportWarning
import com.yiqiu.shirohaquiz.importer.model.Question
import com.yiqiu.shirohaquiz.importer.model.QuestionType
import com.yiqiu.shirohaquiz.importer.model.WarningLevel
import com.yiqiu.shirohaquiz.importer.validate.ImportValidator
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

object WjxResultPageParser {
    private const val SELECTED_ICON = "\uE6DF"

    fun merge(initial: WjxImportPayload, resultHtml: String): WjxImportPayload {
        val document = Jsoup.parse(resultHtml, initial.sourceUrl)
        val resultBlocks = document.select(".data__items[topic]")
        if (resultBlocks.isEmpty()) {
            throw IllegalStateException("当前页面还没有答题解析。请先交卷，再展开“查看答题解析”。")
        }

        val blocksByNumber = resultBlocks.associateBy { it.attr("topic").trim() }
        var recoveredCount = 0
        val mergedQuestions = initial.result.questions.map { question ->
            val recovered = blocksByNumber[question.number]?.let { block -> recoverAnswer(question, block) }.orEmpty()
            if (recovered.isNotEmpty()) {
                recoveredCount += 1
                question.copy(answer = recovered)
            } else {
                question
            }
        }
        if (recoveredCount == 0) {
            throw IllegalStateException("找到了答题解析，但没有识别出正确答案。请确认已经展开完整解析。")
        }

        val missingAnswers = mergedQuestions.count { it.answer.isEmpty() }
        val warnings = ImportValidator.validate(mergedQuestions).toMutableList()
        if (missingAnswers > 0) {
            warnings += ImportWarning(
                level = WarningLevel.WARNING,
                message = "交卷结果页仍有 $missingAnswers 题没有显示可识别的正确答案。"
            )
        }
        val notes = initial.result.diagnostics.notes
            .filterNot { it.contains("未公开标准答案") || it.contains("只请求一次") }
            .plus("已从问卷星交卷后的答题解析页补全 $recoveredCount 题答案。")
            .distinct()
        val result = ImportResult(
            questions = mergedQuestions,
            strategyName = "问卷星交卷结果导入",
            warnings = warnings,
            diagnostics = ImportDiagnostics(
                normalizedLength = resultHtml.length,
                blockCount = resultBlocks.size,
                answeredCount = mergedQuestions.count { it.answer.isNotEmpty() },
                candidateCount = 1,
                notes = notes
            )
        )
        return initial.copy(
            previewText = WjxImportClient.toStandardText(mergedQuestions),
            result = result
        )
    }

    private fun recoverAnswer(question: Question, block: Element): List<String> {
        val optionRows = block.select(".ulradiocheck > div")
        val optionTexts = optionRows.map { row -> normalize(row.selectFirst("span")?.text().orEmpty()) }
        val shownCorrectAnswer = block.selectFirst(".answer-ansys > div")?.text()?.let(::normalize).orEmpty()
        val correctTexts = if (shownCorrectAnswer.isNotBlank()) {
            optionTexts.filter { option ->
                option.isNotBlank() && (
                    shownCorrectAnswer == option ||
                        shownCorrectAnswer.split(Regex("[,，、;；|\\n]+")).map(::normalize).contains(option)
                    )
            }
        } else if (block.selectFirst(".judge_ques_right:not(.judge_ques_false)") != null) {
            optionRows.mapIndexedNotNull { index, row ->
                optionTexts.getOrNull(index)?.takeIf { row.selectFirst("i")?.text()?.trim() == SELECTED_ICON }
            }
        } else {
            emptyList()
        }

        return when (question.type) {
            QuestionType.JUDGE -> correctTexts.firstOrNull()?.let { value ->
                when (normalize(value).lowercase()) {
                    "对", "正确", "是", "true", "t", "√", "✓" -> listOf("正确")
                    "错", "错误", "否", "false", "f", "×", "✗" -> listOf("错误")
                    else -> emptyList()
                }
            }.orEmpty()
            QuestionType.SINGLE, QuestionType.MULTIPLE -> correctTexts.mapNotNull { correctText ->
                question.options.firstOrNull { normalize(it.text) == correctText }?.key
            }.distinct()
            QuestionType.BLANK, QuestionType.SHORT -> correctTexts
        }
    }

    private fun normalize(value: String): String =
        value.replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()
}
