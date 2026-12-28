package com.flownote.learning.model

/**
 * 端侧启发式规则词表（D3）。
 *
 * 旧实现只有中文 / 英文两份；这里集中维护并按语言合并，供疑点发现、题型启发式与分词停用词共用。
 * 中英保持原有词表不变；其余先覆盖主要语种的高频功能词，后续翻译流水线补齐词表时
 * 只需往对应语言集合追加，所有规则自动生效（不区分界面语言，混合语言笔记同样适用）。
 */
object LanguageLexicon {

    private val uncertain: List<String> = listOf(
        // 中文
        "好像", "大概", "可能", "似乎", "不确定", "??", "？", "约", "或许",
        // 英文
        "maybe", "perhaps", "probably", "possibly", "might", "may be", "unsure", "not sure", "uncertain", "i think", "guess", "?",
        // 德文
        "vielleicht", "wahrscheinlich", "möglicherweise", "unsicher", "ich glaube", "vermutlich",
        // 法文
        "peut-être", "probablement", "incertain", "je pense", "sans doute",
        // 西班牙文 / 葡萄牙文
        "quizás", "tal vez", "probablemente", "no estoy seguro", "talvez", "não tenho certeza",
        // 意大利文
        "forse", "probabilmente", "non sono sicuro",
        // 日文
        "たぶん", "おそらく", "かもしれない", "不明", "恐らく",
        // 韩文
        "아마", "아마도", "아닐까", "불확실", "글쎄",
        // 俄文
        "возможно", "наверное", "может быть", "не уверен", "вероятно",
        // 阿拉伯文
        "ربما", "لعل", "قد يكون", "غير متأكد", "محتمل"
    )

    private val question: List<String> = listOf(
        // 中文
        "为什么", "怎么", "如何", "是否", "难道", "吗", "？", "?", "什么", "哪",
        // 英文
        "why", "how", "what", "which", "whether", "is it", "are there", "could it", "should it",
        // 德文
        "warum", "wieso", "wie", "was", "welche", "welcher", "ob", "wann", "wo",
        // 法文
        "pourquoi", "comment", "quoi", "quel", "quelle", "est-ce que", "si ",
        // 西班牙文 / 葡萄牙文
        "por qué", "cómo", "qué", "cuál", "por que", "qual", "como",
        // 意大利文
        "perché", "come", "cosa", "quale",
        // 日文
        "なぜ", "どうして", "どう", "何", "どれ", "か？", "ですか", "ますか",
        // 韩文
        "왜", "어떻게", "무엇", "어느", "인가요", "까요",
        // 俄文
        "почему", "зачем", "как", "что", "какой", "какая", "ли ",
        // 阿拉伯文
        "لماذا", "كيف", "ماذا", "ما هو", "أي", "هل",
        // 印地文
        "क्यों", "कैसे", "क्या", "कौन"
    )

    private val contrast: List<String> = listOf(
        // 中文
        "但是", "然而", "不过", "可是", "其实", "实际上", "相反", "反而", "却", "只是", "问题是", "容易混淆", "注意",
        // 英文
        "but", "however", "although", "though", "actually", "in fact", "on the other hand", "instead", "whereas", "note that", "careful", "easily confused", "it seems",
        // 德文
        "aber", "jedoch", "allerdings", "tatsächlich", "hingegen", "stattdessen", "obwohl", "im gegensatz",
        // 法文
        "mais", "cependant", "toutefois", "en fait", "au lieu de", "bien que", "par contre",
        // 西班牙文 / 葡萄牙文
        "pero", "sin embargo", "aunque", "en realidad", "en cambio", "mas", "porém", "no entanto", "na verdade",
        // 意大利文
        "ma", "tuttavia", "invece", "in realtà", "sebbene",
        // 日文
        "しかし", "でも", "ところが", "実は", "一方", "注意", "混同",
        // 韩文
        "하지만", "그러나", "그런데", "사실은", "반면", "주의",
        // 俄文
        "но", "однако", "хотя", "на самом деле", "вместо", "наоборот",
        // 阿拉伯文
        "لكن", "ومع ذلك", "رغم أن", "في الواقع", "بدلا من", "انتبه",
        // 印地文
        "लेकिन", "हालांकि", "पर", "वास्तव में"
    )

    private val process: List<String> = listOf(
        // 中文
        "步骤", "过程", "流程", "算法", "公式", "方程", "方法", "首先", "然后", "接着", "最后", "遍历", "更新", "实现",
        // 英文
        "step", "process", "algorithm", "formula", "method", "procedure", "update", "iterate", "first", "then", "finally",
        // 德文
        "schritt", "prozess", "algorithmus", "formel", "methode", "verfahren", "zuerst", "dann", "schließlich",
        // 法文
        "étape", "processus", "algorithme", "formule", "méthode", "procédure", "d'abord", "ensuite", "enfin",
        // 西班牙文 / 葡萄牙文
        "paso", "proceso", "algoritmo", "fórmula", "método", "procedimiento", "primeiro", "depois", "por fim",
        // 意大利文
        "passo", "processo", "algoritmo", "formula", "metodo", "procedura",
        // 日文
        "手順", "プロセス", "アルゴリズム", "公式", "方法", "まず", "次に", "最後",
        // 韩文
        "단계", "과정", "알고리즘", "공식", "방법", "먼저", "그다음", "마지막",
        // 俄文
        "шаг", "процесс", "алгоритм", "формула", "метод", "сначала", "затем", "наконец",
        // 阿拉伯文
        "خطوة", "عملية", "خوارزمية", "صيغة", "طريقة", "أولا", "ثم", "أخيرا",
        // 印地文
        "चरण", "प्रक्रिया", "एल्गोरिदम", "सूत्र", "विधि", "पहले", "फिर"
    )

    private val definition: List<String> = listOf(
        "是指", "定义", "refers to", "is defined as", "defined as", " means ", "definition",
        "bedeutet", "ist definiert als", "wird definiert als", "définition", "désigne", "se définit",
        "se define como", "significa", "significa que", "definizione", "si definisce", "significa",
        "とは", "定義", "を指す", "意味する", "정의", "뜻한다", "означает", "определяется как", "это",
        "يعني", "يعرف بأنه", "تعريف", "का अर्थ", "परिभाषा"
    )

    private val stopWordSet: Set<String> = setOf(
        // 中文
        "这个", "那个", "这样", "那样", "这些", "那些", "什么", "怎么", "为什么",
        "我们", "你们", "他们", "自己", "大家", "同学", "老师",
        "可以", "应该", "需要", "然后", "因为", "所以", "但是", "如果", "虽然",
        "就是", "不是", "没有", "一个", "一些", "一下", "时候", "东西", "问题",
        "地方", "方面", "情况", "内容", "部分", "方式", "方法", "过程", "结果",
        // 英文
        "the", "and", "for", "with", "that", "this", "these", "those", "from", "have", "has", "had",
        "are", "was", "were", "will", "would", "can", "could", "should", "about", "into", "over",
        "under", "than", "then", "when", "where", "which", "what", "who", "how", "why", "not", "but",
        "you", "your", "they", "them", "their", "its", "our", "we", "use", "used", "using", "also",
        "such", "there", "here", "more", "most", "some", "any", "all", "one", "two", "each", "other",
        // 德文
        "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer", "und", "oder",
        "aber", "ist", "sind", "war", "mit", "von", "zu", "im", "in", "auf", "für", "nicht", "auch", "als",
        "dass", "wenn", "aus", "bei", "nach", "über", "sich", "werden", "wird", "kann", "muss",
        // 法文
        "le", "la", "les", "un", "une", "des", "du", "de", "et", "ou", "mais", "est", "sont", "avec",
        "pour", "dans", "sur", "pas", "plus", "que", "qui", "ce", "cette", "ces", "au", "aux", "par",
        "se", "sa", "son", "ses", "il", "elle", "ils", "elles", "nous", "vous", "être", "avoir",
        // 西班牙文 / 葡萄牙文
        "el", "la", "los", "las", "un", "una", "unos", "unas", "y", "o", "pero", "es", "son", "con",
        "por", "para", "en", "no", "más", "que", "se", "su", "sus", "del", "al", "como", "este", "esta",
        "os", "as", "um", "uma", "e", "ou", "é", "são", "com", "não", "mais", "do", "da", "dos", "das",
        "em", "para", "como", "seu", "sua", "seus", "suas",
        // 意大利文
        "il", "lo", "la", "i", "gli", "le", "un", "uno", "una", "e", "o", "ma", "è", "sono", "con",
        "per", "in", "su", "non", "più", "che", "di", "del", "della", "dei", "delle", "si", "suo", "sua",
        // 日文 / 韩文
        "これ", "それ", "あれ", "この", "その", "あの", "こと", "もの", "ため", "ので", "そして", "しかし",
        "그리고", "그것", "이것", "저것", "때문에", "하지만", "또는", "그래서", "있는", "없는", "하는",
        // 俄文
        "и", "в", "во", "не", "на", "я", "с", "со", "что", "как", "а", "то", "все", "она", "так",
        "его", "но", "да", "ты", "к", "у", "же", "вы", "за", "бы", "по", "только", "ее", "мне",
        // 阿拉伯文
        "في", "من", "على", "إلى", "عن", "مع", "هذا", "هذه", "ذلك", "التي", "الذي", "الذين", "لا",
        "ما", "أن", "إن", "هو", "هي", "كان", "كانت", "كل", "بعد", "قبل", "أو", "و",
        // 印地文
        "और", "का", "की", "के", "में", "से", "को", "यह", "वह", "है", "हैं", "था", "थी", "थे", "नहीं", "पर"
    )

    private fun local(): LexiconSet? = GeneratedLanguageLexicon.forTag(currentLanguage())

    private fun merge(base: List<String>, extra: List<String>): List<String> {
        if (extra.isEmpty()) return base
        val set = LinkedHashSet<String>(base.size + extra.size)
        set.addAll(base)
        set.addAll(extra)
        return set.toList()
    }

    // 中英基线词表始终保留（兼容混合语言笔记）；当前界面语言的本地词表来自翻译流水线生成结果，
    // 避免把全部 168 种语言的短词都并集匹配导致跨语言误命中。
    val uncertainWords: List<String> get() = merge(uncertain, local()?.uncertain.orEmpty())
    val questionWords: List<String> get() = merge(question, local()?.question.orEmpty())
    val contrastWords: List<String> get() = merge(contrast, local()?.contrast.orEmpty())
    val processWords: List<String> get() = merge(process, local()?.process.orEmpty())
    val definitionWords: List<String> get() = merge(definition, local()?.definition.orEmpty())
    val stopWords: Set<String> get() {
        val extra = local()?.stopWords.orEmpty()
        if (extra.isEmpty()) return stopWordSet
        val set = LinkedHashSet<String>(stopWordSet.size + extra.size)
        set.addAll(stopWordSet)
        set.addAll(extra)
        return set
    }
}
