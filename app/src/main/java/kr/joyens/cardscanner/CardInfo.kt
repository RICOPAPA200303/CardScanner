package kr.joyens.cardscanner

/** 명함 한 장에서 읽어 낸 연락처 정보 */
data class CardInfo(
    var name: String = "",
    var company: String = "",
    var department: String = "",
    var title: String = "",
    var mobile: String = "",
    var phone: String = "",
    var fax: String = "",
    var email: String = "",
    var website: String = "",
    var address: String = "",
    var memo: String = "",
) {
    fun isEmpty(): Boolean = listOf(
        name, company, department, title, mobile, phone, fax, email, website, address, memo
    ).all { it.isBlank() }
}
