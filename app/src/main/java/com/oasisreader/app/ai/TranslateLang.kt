package com.oasisreader.app.ai

/**
 * 110: the language a book is translated into (chosen per book). [name] is said in the prompt
 * ("${name}로 번역합니다"), [names] is how people's and places' names are written in it.
 * [already] tells a paragraph that is in this language already (not sent); for languages written
 * in Latin letters that cannot be told from the letters, so every paragraph with letters is sent.
 */
enum class TranslateLang(
    val code: String, val label: String, val names: String, private val script: Script,
    /** 묻기: the one answer when what is asked is not in what has been read, in this language. */
    val notYet: String,
) {
    KO("ko", "한국어", "한글", Script.HANGUL, "읽은 데까지는 안 나와요"),
    EN("en", "영어", "영어 표기", Script.LATIN, "That hasn't come up in what you've read so far."),
    JA("ja", "일본어", "일본어 표기", Script.KANA, "読んだところまでには出てきません。"),
    ZH_HANS("zh-Hans", "중국어(간체)", "중국어 간체 표기", Script.HAN, "读到的部分里还没有出现。"),
    ZH_HANT("zh-Hant", "중국어(번체)", "중국어 번체 표기", Script.HAN, "讀到的部分裡還沒有出現。"),
    ES("es", "스페인어", "스페인어 표기", Script.LATIN, "Eso todavía no aparece en lo que has leído."),
    FR("fr", "프랑스어", "프랑스어 표기", Script.LATIN, "Cela n'apparaît pas encore dans ce que vous avez lu."),
    DE("de", "독일어", "독일어 표기", Script.LATIN, "Das kommt im bisher Gelesenen noch nicht vor.");

    private enum class Script { HANGUL, KANA, HAN, LATIN }

    /** Whether [text] reads as this language already. */
    fun already(text: String): Boolean {
        var letters = 0
        var hangul = 0
        var kana = 0
        var han = 0
        for (c in text) {
            if (!Character.isLetter(c)) continue
            letters++
            when {
                c in '가'..'힣' || c in 'ㄱ'..'ㆎ' -> hangul++
                c in '぀'..'ヿ' -> kana++
                c in '一'..'鿿' || c in '㐀'..'䶿' -> han++
            }
        }
        if (letters == 0) return true
        return when (script) {
            Script.HANGUL -> hangul * 2 >= letters
            Script.KANA -> kana * 4 >= letters             // Japanese prose: kana between the kanji
            Script.HAN -> kana == 0 && han * 2 >= letters
            Script.LATIN -> false
        }
    }

    /**
     * The book says it is in this language ([bookLang]: the OPF's dc:language) and the text reads
     * so too. Only asked for languages in Latin letters, where [already] cannot tell: some books
     * carry a wrong dc:language, so the letters must agree as well.
     */
    fun sameAsBook(bookLang: String?, text: String): Boolean {
        if (script != Script.LATIN || bookLang.isNullOrBlank()) return false
        val primary = bookLang.trim().lowercase().substringBefore('-').substringBefore('_')
        if (primary != code.substringBefore('-')) return false
        var letters = 0
        var latin = 0
        for (c in text) {
            if (!Character.isLetter(c)) continue
            letters++
            if (c < '\u0250') latin++
        }
        return letters > 0 && latin * 10 >= letters * 9
    }

    companion object {
        val DEFAULT = KO
        fun of(code: String?): TranslateLang? = entries.firstOrNull { it.code == code }
    }
}
