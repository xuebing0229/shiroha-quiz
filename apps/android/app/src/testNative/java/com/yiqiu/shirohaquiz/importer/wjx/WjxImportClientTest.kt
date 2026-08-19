package com.yiqiu.shirohaquiz.importer.wjx

import com.yiqiu.shirohaquiz.importer.model.QuestionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WjxImportClientTest {
    @Test
    fun parsesChoiceAnswersJudgeAndTextQuestions() {
        val html = """
            <html><head><title>练习题 - 问卷星</title></head><body>
              <div id="divTitle"><h1>安全练习</h1></div>
              <div id="divQuestion"><fieldset>
                <div topic="1" id="div1" type="3">
                  <div class="topichtml">1. 安全帽的主要作用是</div>
                  <div class="ui-controlgroup">
                    <div><span class="label" ans="1">保护头部</span></div>
                    <div><span class="label">装饰</span></div>
                  </div>
                </div>
                <div topic="2" id="div2" type="4">
                  <div class="topichtml">2. 雨天驾驶应当</div>
                  <div class="ui-controlgroup">
                    <div ans="1"><span class="label">减速</span></div>
                    <div><span class="label">急刹车</span></div>
                    <div ans="1"><span class="label">拉大车距</span></div>
                  </div>
                </div>
                <div topic="3" id="div3" type="3">
                  <div class="topichtml">3. 安全第一</div>
                  <ul><li ans="1">正确</li><li>错误</li></ul>
                </div>
                <div topic="4" id="div4" type="1"><div class="topichtml">4. 填写法规名称</div><input type="text" /></div>
                <div topic="5" id="div5" type="2"><div class="topichtml">5. 简述处置流程</div><textarea></textarea></div>
                <div topic="6" id="div6" type="6"><div class="topichtml">6. 矩阵题</div></div>
              </fieldset></div>
            </body></html>
        """.trimIndent()

        val payload = WjxImportClient.parseHtml(html)

        assertEquals("安全练习", payload.surveyTitle)
        assertEquals(5, payload.result.questions.size)
        assertEquals(listOf("A"), payload.result.questions[0].answer)
        assertEquals(QuestionType.MULTIPLE, payload.result.questions[1].type)
        assertEquals(listOf("A", "C"), payload.result.questions[1].answer)
        assertEquals(QuestionType.JUDGE, payload.result.questions[2].type)
        assertEquals(listOf("正确"), payload.result.questions[2].answer)
        assertEquals(QuestionType.BLANK, payload.result.questions[3].type)
        assertEquals(QuestionType.SHORT, payload.result.questions[4].type)
        assertTrue(payload.result.warnings.any { it.message.contains("类型 6") })
        assertTrue(payload.result.questions.all { it.source.contains("wjx.com") })
    }
}
