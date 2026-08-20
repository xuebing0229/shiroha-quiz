package com.yiqiu.shirohaquiz.importer.wjx

import org.junit.Assert.assertEquals
import org.junit.Test

class WjxResultPageParserTest {
    @Test
    fun mergesWrongAndCorrectAnswersFromExpandedResultPage() {
        val initial = WjxImportClient.parseHtml(
            """
            <html><head><title>练习题</title></head><body><div id="divQuestion">
              <div topic="1" type="3"><div class="topichtml">1. 氧含量约为</div><div class="ui-controlgroup">
                <div><span class="label">17%</span></div><div><span class="label">21%</span></div>
              </div></div>
              <div topic="2" type="3"><div class="topichtml">2. 安全第一</div><div class="ui-controlgroup">
                <div><span class="label">对</span></div><div><span class="label">错</span></div>
              </div></div>
            </div></body></html>
            """.trimIndent()
        )
        val resultHtml = """
            <html><body>
              <div class="data__items" topic="1">
                <div class="ulradiocheck"><div><i>${'\uE6DF'}</i><span>17%</span></div><div><i>${'\uE6E0'}</i><span>21%</span></div></div>
                <div class="judge_ques_right judge_ques_false">回答错误</div>
                <div class="answer-ansys"><font>正确答案:</font><div>21%</div></div>
              </div>
              <div class="data__items" topic="2">
                <div class="ulradiocheck"><div><i>${'\uE6DF'}</i><span>对</span></div><div><i>${'\uE6E0'}</i><span>错</span></div></div>
                <div class="judge_ques_right">回答正确</div>
              </div>
            </body></html>
        """.trimIndent()

        val merged = WjxResultPageParser.merge(initial, resultHtml)

        assertEquals(listOf("B"), merged.result.questions[0].answer)
        assertEquals(listOf("正确"), merged.result.questions[1].answer)
        assertEquals(2, merged.result.diagnostics.answeredCount)
        assertEquals("问卷星交卷结果导入", merged.result.strategyName)
    }
}
