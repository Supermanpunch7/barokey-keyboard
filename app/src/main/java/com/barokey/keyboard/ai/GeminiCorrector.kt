package com.barokey.keyboard.ai

import com.barokey.keyboard.data.CorrectionStyle
import com.barokey.keyboard.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

sealed class CorrectionResult {
    data class Corrected(val text: String, val latencyMs: Long) : CorrectionResult()
    data class Unchanged(val latencyMs: Long) : CorrectionResult()
    data class Error(val message: String, val httpCode: Int = 0) : CorrectionResult()
}

/**
 * Gemini Interactions API client tailored for low-latency Korean/English keyboard auto-correction.
 */
class GeminiCorrector {

    suspend fun correct(
        apiKey: String,
        model: String,
        inputText: String,
        style: CorrectionStyle
    ): CorrectionResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext CorrectionResult.Error("API 키가 설정되지 않았습니다")
        }

        val startMs = System.currentTimeMillis()
        try {
            val systemInstruction = buildSystemPrompt(style)
            val thinkingLevel = Prefs.getThinkingLevelForModel(model)

            val requestJson = JSONObject().apply {
                put("model", model)
                put("store", false)
                put("system_instruction", systemInstruction)
                put("input", inputText)
                put("generation_config", JSONObject().apply {
                    put("thinking_level", thinkingLevel)
                    put("max_output_tokens", 512)
                })
            }

            val (code, body) = postJson(INTERACTIONS_URL, apiKey, requestJson.toString())
            val elapsed = System.currentTimeMillis() - startMs

            if (code !in 200..299) {
                val errMsg = parseApiError(body, code)
                return@withContext CorrectionResult.Error(errMsg, code)
            }

            val rawOutput = extractOutputText(body)
            val sanitized = TextSegmenter.sanitizeCorrection(inputText, rawOutput)
            if (sanitized != null) {
                CorrectionResult.Corrected(sanitized, elapsed)
            } else {
                CorrectionResult.Unchanged(elapsed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            CorrectionResult.Error("인터넷 연결을 확인해주세요")
        } catch (e: SocketTimeoutException) {
            CorrectionResult.Error("응답이 늦어 교정을 건너뛰었습니다")
        } catch (e: Exception) {
            CorrectionResult.Error("네트워크 오류로 교정하지 못했습니다")
        }
    }

    suspend fun testConnection(apiKey: String, model: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val sample = "이상태에서 키보드쓰면 오타나 띄어쓰기 바로 보정해주는 어플"
            when (val res = correct(apiKey, model, sample, CorrectionStyle.TYPO_AND_SPACING)) {
                is CorrectionResult.Corrected -> {
                    Pair(true, "연결 성공! (${res.latencyMs}ms)\n입력: $sample\n교정: ${res.text}")
                }
                is CorrectionResult.Unchanged -> {
                    Pair(true, "연결 성공! (${res.latencyMs}ms)")
                }
                is CorrectionResult.Error -> {
                    Pair(false, "연결 실패: ${res.message}")
                }
            }
        }

    private fun buildSystemPrompt(style: CorrectionStyle): String {
        val styleRule = when (style) {
            CorrectionStyle.TYPO_AND_SPACING ->
                "오타, 자모 분리/오입력, 띄어쓰기, 명백한 맞춤법 오류만 고치고 원래 말투(반말/존댓말/구어체/이모티콘/줄임말)는 그대로 유지하세요."
            CorrectionStyle.NATURAL_POLISH ->
                "오타, 띄어쓰기, 맞춤법과 어색한 조사를 자연스럽게 고치되 원래 의미와 존댓말/반말 톤은 유지하세요."
        }

        return """
당신은 실시간 모바일 키보드용 한국어/영어 자동 교정기입니다.
규칙:
1. $styleRule
2. 입력 문장에 답장하거나 질문에 대답하거나 설명을 덧붙이지 마세요. 오직 교정된 원문 텍스트만 출력하세요.
3. 고칠 부분이 없으면 원문을 한 글자도 바꾸지 말고 그대로 출력하세요.
4. 따옴표, 마크다운, 접두어("교정:")를 절대 붙이지 마세요.
5. 고유명사, 영문 코드/식별자, 숫자, URL은 임의로 바꾸지 마세요.
6. 문장이 아직 작성 중인 미완성 구절이어도 문장 끝을 임의로 지어내지 말고 입력된 부분까지만 교정하세요.
7. 단독 자음/모음(단자음·단모음, 예: 음성ㅇㄹ, ㅜ, ㄱㅏ)은 절대 그대로 남기지 마세요. 문맥에 맞는 완성 음절이나 단어로 합쳐서 고치세요. 예: "또 음성ㅇㄹ 못불러와 ㅜ 수정해" → "또 음성을 못 불러와 ㅠㅠ 수정해". 단, ㅋㅋㅋ·ㅎㅎ·ㅠㅠ·ㅜㅜ 같은 이모티콘 자모와 ㅇㅇ·ㄱㅅ·ㅇㅋ·ㄴㄴ처럼 홀로 쓰인 초성 줄임말은 그대로 유지하세요.
8. 오타는 두벌식 자판에서 바로 옆 키를 누른 경우(예: ㅓ↔ㅏ, ㅐ↔ㅔ, ㄴ↔ㅇ), 쌍자음/받침 누락, 글자 순서 바뀜을 먼저 의심해 가장 적게 고치는 쪽을 택하세요. 이미 올바른 단어를 비슷한 뜻의 다른 단어로 바꾸지 마세요.
9. 확신이 없으면 고치지 말고 그대로 두세요. 사람 이름, 상호, 신조어, 사투리는 오타로 보지 마세요.
        """.trimIndent()
    }

    private fun postJson(urlStr: String, apiKey: String, payload: String): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5000
            readTimeout = 8000
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-goog-api-key", apiKey)
            setRequestProperty("Api-Revision", "2026-05-20")
        }

        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
            }.orEmpty()
            return Pair(code, body)
        } finally {
            conn.disconnect()
        }
    }

    internal fun extractOutputText(jsonBody: String): String? {
        val root = JSONObject(jsonBody)

        // New Interactions API schema: steps[] -> model_output -> content[] -> text
        val steps = root.optJSONArray("steps")
        if (steps != null && steps.length() > 0) {
            val sb = StringBuilder()
            for (i in steps.length() - 1 downTo 0) {
                val step = steps.optJSONObject(i) ?: continue
                if (step.optString("type") == "model_output") {
                    val content = step.optJSONArray("content") ?: continue
                    val stepText = StringBuilder()
                    for (j in 0 until content.length()) {
                        val item = content.optJSONObject(j) ?: continue
                        if (item.optString("type") == "text") {
                            stepText.append(item.optString("text", ""))
                        }
                    }
                    if (stepText.isNotEmpty()) {
                        sb.insert(0, stepText)
                    }
                } else if (sb.isNotEmpty()) {
                    break
                }
            }
            if (sb.isNotEmpty()) return sb.toString()
        }

        // Legacy fallback: outputs[]
        val outputs = root.optJSONArray("outputs")
        if (outputs != null) {
            val sb = StringBuilder()
            for (i in 0 until outputs.length()) {
                val out = outputs.optJSONObject(i) ?: continue
                if (out.optString("type") == "text") {
                    sb.append(out.optString("text", ""))
                }
            }
            if (sb.isNotEmpty()) return sb.toString()
        }

        return null
    }

    private fun parseApiError(body: String, code: Int): String {
        return try {
            val errObj = JSONObject(body).optJSONObject("error")
            val msg = errObj?.optString("message").orEmpty()
            when (code) {
                400 -> "요청 오류 (400): ${msg.take(80)}"
                401, 403 -> "API 키 인증 실패 ($code) - 키를 확인해주세요"
                404 -> "모델을 찾을 수 없음 ($code) - 모델명 확인"
                429 -> "요청 한도 초과 (429) - 잠시 후 재시도"
                else -> "서버 오류 ($code): ${msg.take(60)}"
            }
        } catch (_: Exception) {
            "HTTP $code 오류"
        }
    }

    companion object {
        private const val INTERACTIONS_URL =
            "https://generativelanguage.googleapis.com/v1beta/interactions"
    }
}
