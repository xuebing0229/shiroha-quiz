package com.yiqiu.shirohaquiz.state

import com.yiqiu.shirohaquiz.importer.model.Option
import com.yiqiu.shirohaquiz.importer.model.Question
import com.yiqiu.shirohaquiz.importer.model.QuestionType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuizRepositoryMasteredReviewTest {

    @After
    fun tearDown() {
        QuizRepository.resetForTesting()
    }

    @Test
    fun `mastered warmup keeps wrong book state when answered incorrectly`() {
        val question = Question(
            id = "q-mastered",
            number = "1",
            type = QuestionType.SINGLE,
            question = "正确答案是 A",
            options = listOf(Option("A", "正确"), Option("B", "错误")),
            answer = listOf("A"),
            analysis = "测试解析"
        )
        val bank = QuizBank("bank-mastered", "已掌握题库", listOf(question), "测试分组")
        val masteredEntry = WrongQuestionEntry(
            bankId = bank.id,
            bankName = bank.name,
            question = question,
            lastAnswer = listOf("A"),
            source = "练习",
            timestamp = 100L,
            wrongCount = 3,
            rightCount = 4,
            reviewRightCount = 2,
            streakCorrectCount = 2,
            status = WrongStatus.MASTERED.label,
            reviewLevel = 2
        )
        QuizRepository.banks += bank
        QuizRepository.activeBankId = bank.id
        QuizRepository.wrongBook += masteredEntry

        val started = QuizRepository.startWrongBookPractice(
            entries = listOf(masteredEntry),
            includeMastered = true,
            preserveMasteredState = true,
            sourceLabel = "已掌握温习"
        )
        QuizRepository.toggleAnswer("B", multiple = false)
        val result = QuizRepository.submitPracticeQuestion()

        assertTrue(started)
        assertNotNull(result)
        assertFalse(result!!.correct)
        assertEquals(WrongStatus.MASTERED.label, QuizRepository.wrongBook.single().status)
        assertEquals(3, QuizRepository.wrongBook.single().wrongCount)
        assertEquals(2, QuizRepository.wrongBook.single().streakCorrectCount)
    }
}
