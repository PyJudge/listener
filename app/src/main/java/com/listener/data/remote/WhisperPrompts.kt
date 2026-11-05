package com.listener.data.remote

/**
 * Whisper `prompt`에 넣는 예시 문장.
 *
 * Whisper는 prompt를 지시문으로 읽지 않고 "앞서 받아쓴 내용"으로 보고 그 문체를 따라 한다.
 * 그래서 "마침표를 찍어라" 같은 지시는 효과가 없고, 마침표·쉼표·물음표가 정확히 찍힌
 * 문장을 여러 개 보여 주는 것이 문장부호를 남기게 하는 방법이다.
 * 문장 분리(SentenceSplitter)가 .!? 기준이므로 모든 문장은 종결 부호로 끝나야 한다.
 */
object WhisperPrompts {
    fun forLanguage(language: String?): String = when (language) {
        "en" -> "Hello, and welcome to the show. Today we have a few things to talk about. " +
            "First, let's look at the news. Then we'll answer a question from a listener. " +
            "Does that sound good? Great. Let's get started."
        "ko" -> "안녕하세요. 오늘 방송에 오신 것을 환영합니다. 오늘은 몇 가지 이야기를 나눠 보겠습니다. " +
            "먼저 소식부터 전해 드리겠습니다. 그다음, 청취자 질문에 답하겠습니다. " +
            "준비되셨나요? 좋습니다. 시작하겠습니다."
        "ja" -> "こんにちは。番組へようこそ。今日はいくつかの話をします。" +
            "まず、ニュースから始めます。次に、リスナーからの質問に答えます。" +
            "準備はいいですか？では、始めましょう。"
        "zh" -> "你好。欢迎收听本节目。今天我们聊几件事。" +
            "首先，我们来看看新闻。然后，我们回答一位听众的问题。" +
            "准备好了吗？好的，我们开始吧。"
        "es" -> "Hola, y bienvenidos al programa. Hoy tenemos varias cosas de las que hablar. " +
            "Primero, veamos las noticias. Después, responderemos la pregunta de un oyente. " +
            "¿Les parece bien? Perfecto. Empecemos."
        "fr" -> "Bonjour, et bienvenue dans l'émission. Aujourd'hui, nous avons plusieurs sujets à aborder. " +
            "D'abord, regardons l'actualité. Ensuite, nous répondrons à la question d'un auditeur. " +
            "Ça vous va ? Parfait. Commençons."
        "de" -> "Hallo und willkommen in der Sendung. Heute haben wir einige Themen. " +
            "Zuerst schauen wir uns die Nachrichten an. Dann beantworten wir die Frage eines Hörers. " +
            "Passt das? Gut. Fangen wir an."
        else -> "Hello, and welcome to the show. Today we talk about a few things. " +
            "Does that sound good? Great. Let's begin."
    }

    val supportedLanguages = listOf("en", "ko", "ja", "zh", "es", "fr", "de", null)
}
