package kr.joyens.cardscanner

/**
 * 문자 인식(OCR) 결과 줄들을 명함 항목으로 나누는 규칙 기반 분석기.
 * 기기 안 인식(ML Kit)을 쓸 때 사용한다.
 */
object CardParser {

    /** OCR 한 줄: 글자와 글자 높이(픽셀). 높이가 클수록 명함에서 크게 인쇄된 글씨. */
    data class Line(val text: String, val height: Int)

    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+\s?@\s?[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+""")
    private val WEB = Regex(
        """((https?://)?www\.[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+(/\S*)?)|(https?://[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+(/\S*)?)|([A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.(com|net|org|kr|io|ai|co)(/\S*)?)""",
        RegexOption.IGNORE_CASE
    )
    private val PHONE = Regex("""(\+\s?82[\s.-]?\(?0?\)?\s?|\(?0)\d{1,2}\)?[\s.)-]*\d{3,4}[\s.-]*\d{4}|1[5-9]\d{2}[\s.-]\d{4}""")

    private val MOBILE_LABELS = setOf("m", "mobile", "mob", "hp", "cp", "cell", "c", "휴대폰", "핸드폰", "휴대전화", "휴대", "핸드폰번호")
    private val FAX_LABELS = setOf("f", "fax", "팩스", "facsimile")

    private val TITLES = listOf(
        "대표이사", "대표", "회장", "부회장", "사장", "부사장", "전무", "상무", "이사", "감사",
        "본부장", "센터장", "실장", "팀장", "부장", "차장", "과장", "대리", "주임", "사원",
        "선임연구원", "책임연구원", "수석연구원", "연구원", "선임", "책임", "수석", "매니저",
        "원장", "교수", "강사", "소장", "국장", "위원", "변호사", "세무사", "회계사", "변리사", "노무사",
        "CEO", "CTO", "CFO", "COO", "Manager", "Director", "President"
    )
    private val COMPANY_MARKS = listOf(
        "(주)", "㈜", "주식회사", "(유)", "유한회사", "(사)", "사단법인", "재단법인", "협회", "협동조합",
        "Co.", "Inc", "Corp", "Ltd", "LLC", "대학교", "학교", "병원", "의원", "법무법인", "세무법인"
    )
    private val DEPT_SUFFIX = listOf("팀", "부", "실", "본부", "사업부", "센터", "연구소", "그룹", "파트", "과")
    private val REGIONS = listOf(
        "서울", "부산", "대구", "인천", "광주", "대전", "울산", "세종", "경기", "강원",
        "충북", "충남", "충청", "전북", "전남", "전라", "경북", "경남", "경상", "제주"
    )
    private val HANGUL_NAME = Regex("""^[가-힣]{2,4}$""")

    fun parse(lines: List<Line>): CardInfo {
        val info = CardInfo()
        val extraPhones = mutableListOf<String>()
        val rest = mutableListOf<Line>()

        for (line in lines) {
            var t = line.text.trim()
            if (t.isEmpty()) continue

            // 1) 이메일
            EMAIL.findAll(t).forEach { m ->
                val e = m.value.replace(" ", "")
                if (info.email.isEmpty()) info.email = e else extraPhones += e
            }
            t = EMAIL.replace(t, " ")

            // 2) 전화번호 (앞의 라벨로 휴대폰/팩스/일반 구분)
            var consumed = 0
            val sb = StringBuilder()
            for (m in PHONE.findAll(t)) {
                val label = labelBefore(t.substring(consumed, m.range.first))
                sb.append(t.substring(consumed, m.range.first)).append(' ')
                consumed = m.range.last + 1
                val num = formatPhone(m.value)
                if (num.length < 9) continue
                val kind = when {
                    label in FAX_LABELS -> "fax"
                    label in MOBILE_LABELS -> "mobile"
                    num.startsWith("01") && label.isEmpty() -> "mobile"
                    num.startsWith("01") && label in setOf("t", "tel", "전화") -> "mobile"
                    else -> "phone"
                }
                when (kind) {
                    "mobile" -> if (info.mobile.isEmpty()) info.mobile = num else extraPhones += num
                    "fax" -> if (info.fax.isEmpty()) info.fax = num else extraPhones += num
                    else -> if (info.phone.isEmpty()) info.phone = num else extraPhones += num
                }
            }
            sb.append(t.substring(consumed))
            t = sb.toString()

            // 3) 웹사이트
            WEB.find(t)?.let { m ->
                if (info.website.isEmpty()) info.website = m.value
                t = t.replace(m.value, " ")
            }

            // 남은 라벨 기호 정리 (Tel. / M. / E-mail: 등)
            t = t.replace(Regex("""(?i)\b(tel|fax|mobile|mob|hp|h\.p|c\.p|e-?mail|web|homepage|t|f|m|e|w)\s*[.:)]"""), " ")
                .replace(Regex("""(휴대폰|핸드폰|전화|팩스|이메일|홈페이지|주소)\s*[:.]?"""), " ")
                .replace(Regex("""[|·•]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (t.length >= 2) rest += Line(t, line.height)
        }

        val used = mutableSetOf<Int>()

        // 4) 주소
        val addr = mutableListOf<String>()
        rest.forEachIndexed { i, l ->
            if (looksLikeAddress(l.text)) {
                addr += l.text; used += i
            }
        }
        info.address = addr.joinToString(" ")

        // 5) 이름 (+ 같은 줄의 직책). 가장 크게 인쇄된 한글 2~4자를 이름으로 본다.
        var best = -1
        var bestName = ""
        var bestTitle = ""
        rest.forEachIndexed { i, l ->
            if (i in used) return@forEachIndexed
            val (n, ti) = nameAndTitle(l.text) ?: return@forEachIndexed
            if (best == -1 || l.height > rest[best].height) {
                best = i; bestName = n; bestTitle = ti
            }
        }
        if (best >= 0) {
            info.name = bestName
            if (bestTitle.isNotEmpty()) info.title = bestTitle
            used += best
        }

        // 6) 회사 / 부서 / 직책
        rest.forEachIndexed { i, l ->
            if (i in used) return@forEachIndexed
            val text = l.text
            when {
                info.company.isEmpty() && COMPANY_MARKS.any { text.contains(it, ignoreCase = true) } -> {
                    info.company = text; used += i
                }
                info.title.isEmpty() && TITLES.any { text == it || text.endsWith(" $it") || text.startsWith("$it ") } -> {
                    val ti = TITLES.first { text == it || text.endsWith(" $it") || text.startsWith("$it ") }
                    info.title = ti
                    val left = text.replace(ti, "").trim()
                    if (left.isNotEmpty() && isDepartment(left) && info.department.isEmpty()) info.department = left
                    used += i
                }
                info.department.isEmpty() && isDepartment(text) -> {
                    info.department = text; used += i
                }
            }
        }

        // 7) 회사를 못 찾았으면 남은 줄 중 가장 크게 인쇄된 줄(대개 로고/회사명)
        if (info.company.isEmpty()) {
            rest.withIndex()
                .filter { it.index !in used && it.value.text.any { c -> c.isLetter() } }
                .maxByOrNull { it.value.height }
                ?.let { info.company = it.value.text; used += it.index }
        }

        // 8) 나머지는 메모로
        val memo = mutableListOf<String>()
        rest.forEachIndexed { i, l -> if (i !in used && l.text.any { it.isLetterOrDigit() }) memo += l.text }
        if (extraPhones.isNotEmpty()) memo += "기타: " + extraPhones.joinToString(", ")
        info.memo = memo.joinToString("\n")
        return info
    }

    /** 전화번호 바로 앞의 라벨(예: "M.", "Tel", "휴대폰")을 소문자로 */
    private fun labelBefore(prefix: String): String {
        val token = prefix.trim().split(Regex("""[\s|/,]+""")).lastOrNull() ?: return ""
        return token.lowercase().replace(Regex("""[.:)(\[\]]"""), "").trim()
    }

    /** +82 → 0 으로 바꾸고 하이픈 넣어 정리 */
    fun formatPhone(raw: String): String {
        var d = raw.filter { it.isDigit() }
        if (raw.trim().startsWith("+")) {
            d = d.removePrefix("82")
            if (!d.startsWith("0")) d = "0$d"
        }
        return when {
            d.length == 8 && d.startsWith("1") -> "${d.take(4)}-${d.drop(4)}"
            d.startsWith("02") && d.length == 9 -> "02-${d.substring(2, 5)}-${d.substring(5)}"
            d.startsWith("02") && d.length == 10 -> "02-${d.substring(2, 6)}-${d.substring(6)}"
            d.length == 10 -> "${d.take(3)}-${d.substring(3, 6)}-${d.substring(6)}"
            d.length == 11 -> "${d.take(3)}-${d.substring(3, 7)}-${d.substring(7)}"
            else -> d
        }
    }

    private fun looksLikeAddress(t: String): Boolean {
        val startsRegion = REGIONS.any { t.startsWith(it) }
        val hasUnit = Regex("""[가-힣]+(시|군|구)\s""").containsMatchIn(t + " ")
        val hasRoad = Regex("""[가-힣0-9]+(로|길|동|읍|면|리)\s?\d""").containsMatchIn(t)
        val hasFloor = Regex("""\d+\s?(층|호)""").containsMatchIn(t)
        return (startsRegion && (hasRoad || hasUnit)) || (hasUnit && hasRoad) || (hasRoad && hasFloor)
    }

    private fun isDepartment(t: String): Boolean {
        if (!t.any { it in '가'..'힣' }) return false
        val last = t.split(" ").last()
        return DEPT_SUFFIX.any { last.endsWith(it) } && last.length >= 2
    }

    /** "홍길동", "홍 길 동", "홍길동 대표", "대표 홍길동" 형태를 이름/직책으로 */
    private fun nameAndTitle(t: String): Pair<String, String>? {
        val compact = t.replace(" ", "")
        if (HANGUL_NAME.matches(compact) && compact !in TITLES && !isDepartment(compact) &&
            COMPANY_MARKS.none { compact.contains(it) }) {
            // 띄어 쓴 글자가 모두 한 글자씩이거나(홍 길 동) 띄어쓰기가 없을 때만
            val parts = t.trim().split(Regex("""\s+"""))
            if (parts.size == 1 || parts.all { it.length == 1 }) return compact to ""
        }
        val parts = t.trim().split(Regex("""\s+"""))
        if (parts.size in 2..3) {
            val title = parts.firstOrNull { p -> TITLES.any { it.equals(p, ignoreCase = true) } }
            val name = parts.firstOrNull { HANGUL_NAME.matches(it) && it != title && it !in TITLES }
            if (title != null && name != null) return name to title
        }
        return null
    }
}
