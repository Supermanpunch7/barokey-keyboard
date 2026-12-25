package com.barokey.keyboard.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeminiCorrectorTest {

    private val corrector = GeminiCorrector()

    @Test
    fun testExtractOutputTextFromInteractionsStepsSchema() {
        val json = """
            {
              "id": "v1_abc",
              "status": "completed",
              "steps": [
                {
                  "type": "thought",
                  "content": [{"type": "thought", "text": "Fix spacing"}]
                },
                {
                  "type": "model_output",
                  "content": [
                    {"type": "text", "text": "이 상태에서 키보드 쓰면 "}
                  ]
                }
              ]
            }
        """.trimIndent()

        assertEquals("이 상태에서 키보드 쓰면 ", corrector.extractOutputText(json))
    }

    @Test
    fun testExtractOutputTextHandlesEmptySteps() {
        assertNull(corrector.extractOutputText("""{"id":"v1_empty","steps":[]}"""))
    }
}
