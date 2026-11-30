package kr.joyens.cardscanner

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** (선택 기능) Anthropic API로 Claude에게 명함 사진을 보내 항목을 읽어 온다. */
object ClaudeReader {

    private const val MODEL = "claude-haiku-5-5"

    private const val PROMPT = """이 이미지는 명함 사진입니다. 명함에 적힌 연락처 정보를 정확히 읽어 JSON 객체 하나로만 답하세요. 다른 말은 쓰지 마세요. 없는 항목은 빈 문자열("")로 두세요.
규칙:
- name: 사람 이름(한글 이름이 있으면 한글)
- mobile: 휴대폰(010 등), phone: 회사 대표·직통 전화, fax: 팩스. 번호는 하이픈을 넣어 적기.
- company, department, title(직책/직위), email, website, address(한 줄)
- memo: 영문 이름, 추가 번호, SNS 등 위 칸에 못 넣은 유용한 정보를 짧게
형식: {"name":"","company":"","department":"","title":"","mobile":"","phone":"","fax":"","email":"","website":"","address":"","memo":""}"""

    suspend fun read(bitmap: Bitmap, apiKey: String): CardInfo = withContext(Dispatchers.IO) {
        val jpeg = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            out.toByteArray()
        }
        val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)

        val content = JSONArray()
            .put(JSONObject()
                .put("type", "image")
                .put("source", JSONObject()
                    .put("type", "base64")
                    .put("media_type", "image/jpeg")
                    .put("data", b64)))
            .put(JSONObject().put("type", "text").put("text", PROMPT))
        val body = JSONObject()
            .put("model", MODEL)
            .put("max_tokens", 1024)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))

        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 60_000
            doOutput = true
            setRequestProperty("content-type", "application/json")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrNull()
                throw IllegalStateException(
                    when (code) {
                        401 -> "API 키가 올바르지 않아요"
                        429 -> "요청이 많아요. 잠시 후 다시"
                        else -> "오류 $code ${msg ?: ""}".trim()
                    }
                )
            }
            val answer = JSONObject(text).getJSONArray("content").let { arr ->
                (0 until arr.length()).map { arr.getJSONObject(it) }
                    .filter { it.optString("type") == "text" }
                    .joinToString("") { it.optString("text") }
            }
            val start = answer.indexOf('{')
            val end = answer.lastIndexOf('}')
            if (start < 0 || end <= start) throw IllegalStateException("답을 해석하지 못했어요")
            val j = JSONObject(answer.substring(start, end + 1))
            CardInfo(
                name = j.optString("name"),
                company = j.optString("company"),
                department = j.optString("department"),
                title = j.optString("title"),
                mobile = j.optString("mobile"),
                phone = j.optString("phone"),
                fax = j.optString("fax"),
                email = j.optString("email"),
                website = j.optString("website"),
                address = j.optString("address"),
                memo = j.optString("memo"),
            )
        } finally {
            conn.disconnect()
        }
    }
}
