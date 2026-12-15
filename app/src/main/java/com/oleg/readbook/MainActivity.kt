package com.oleg.readbook

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.text.InputType
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var urlInput: EditText
    private lateinit var titleView: TextView
    private lateinit var articleView: TextView
    private lateinit var statusView: TextView
    private lateinit var webView: WebView
    private lateinit var articleScroll: ScrollView
    private lateinit var tts: TextToSpeech
    private var ttsReady = false
    private var currentTitle = ""
    private var currentUrl = ""
    private var currentText = ""
    private var dark = false
    private var speechRate = 1.0f
    private var speechChunks: List<String> = emptyList()
    private var speechChunkIndex = 0
    private var speechPaused = false
    private var voiceSpinner: Spinner? = null
    private val prefs by lazy { getSharedPreferences("readbook", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        buildUi()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val incoming = when (intent?.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        }
        if (!incoming.isNullOrBlank()) {
            val url = Regex("https?://\\S+").find(incoming)?.value ?: incoming.trim()
            urlInput.setText(url)
            loadArticle(url)
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(Color.rgb(250, 248, 242))
        }
        val header = TextView(this).apply {
            text = "ReadBook"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.rgb(35, 45, 55))
        }
        root.addView(header)
        urlInput = EditText(this).apply {
            hint = "Вставь ссылку на статью или форум"
            textSize = 14f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
        }
        root.addView(urlInput, LinearLayout.LayoutParams(-1, dp(52)))
        val navigation = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        navigation.addView(button("Открыть") { loadArticle(urlInput.text.toString().trim()) }, LinearLayout.LayoutParams(0, dp(44), 1.3f))
        navigation.addView(button("Назад") { if (webView.canGoBack()) webView.goBack() else statusView.text = "Нет предыдущей страницы." }, LinearLayout.LayoutParams(0, dp(44), 1f))
        navigation.addView(button("Вперёд") { if (webView.canGoForward()) webView.goForward() else statusView.text = "Нет следующей страницы." }, LinearLayout.LayoutParams(0, dp(44), 1f))
        navigation.addView(button("Обновить") { if (currentUrl.isNotBlank()) webView.reload() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        root.addView(navigation)
        root.addView(label("Голос озвучивания"))
        voiceSpinner = Spinner(this)
        root.addView(voiceSpinner, LinearLayout.LayoutParams(-1, dp(48)))
        urlInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) { loadArticle(urlInput.text.toString().trim()); true } else false
        }
        urlInput.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN) { loadArticle(urlInput.text.toString().trim()); true } else false
        }
        statusView = TextView(this).apply {
            text = "Вставь ссылку или отправь её сюда из браузера."
            textSize = 12f
            setTextColor(Color.GRAY)
            setPadding(0, dp(6), 0, dp(6))
        }
        root.addView(statusView)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(button("▶ Читать") { speak() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actions.addView(button("Пауза") { pauseSpeech() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actions.addView(button("Дальше") { resumeSpeech() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        actions.addView(button("Сохранить") { saveArticle() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        root.addView(actions)
        val settings = TextView(this).apply {
            text = "НАСТРОЙКИ ТЕКСТА"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.GRAY)
            setPadding(0, dp(12), 0, dp(2))
        }
        root.addView(settings)
        val fontRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fontRow.addView(label("Размер шрифта"), LinearLayout.LayoutParams(dp(125), -2))
        val fontSeek = SeekBar(this).apply { max = 28; progress = prefs.getInt("font", 8).coerceIn(0, 28) }
        fontRow.addView(fontSeek, LinearLayout.LayoutParams(0, dp(38), 1f))
        root.addView(fontRow)
        fontSeek.setOnSeekBarChangeListener(simpleSeek { articleView.textSize = (14 + it).toFloat() })
        val spacingRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        spacingRow.addView(label("Между строк"), LinearLayout.LayoutParams(dp(125), -2))
        val spacingSeek = SeekBar(this).apply { max = 20; progress = prefs.getInt("spacing", 6).coerceIn(0, 20) }
        spacingRow.addView(spacingSeek, LinearLayout.LayoutParams(0, dp(38), 1f))
        root.addView(spacingRow)
        spacingSeek.setOnSeekBarChangeListener(simpleSeek { articleView.setLineSpacing(it * 0.8f, 1.0f) })
        val extra = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        extra.addView(button("Тёмная тема") { toggleTheme(root) }, LinearLayout.LayoutParams(0, dp(42), 1f))
        extra.addView(button("− Скорость") { speechRate = (speechRate - 0.1f).coerceAtLeast(0.5f); statusView.text = "Скорость речи: %.1fx".format(speechRate) }, LinearLayout.LayoutParams(0, dp(42), 1f))
        extra.addView(button("+ Скорость") { speechRate = (speechRate + 0.1f).coerceAtMost(2.0f); statusView.text = "Скорость речи: %.1fx".format(speechRate) }, LinearLayout.LayoutParams(0, dp(42), 1f))
        root.addView(extra)
        val rateRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        rateRow.addView(label("Скорость речи"), LinearLayout.LayoutParams(dp(125), -2))
        val rateSeek = SeekBar(this).apply { max = 30; progress = prefs.getInt("speech_rate", 10).coerceIn(0, 30) }
        rateRow.addView(rateSeek, LinearLayout.LayoutParams(0, dp(42), 1f))
        root.addView(rateRow)
        rateSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { speechRate = 0.5f + progress * 0.05f; prefs.edit().putInt("speech_rate", progress).apply() }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        speechRate = 0.5f + rateSeek.progress * 0.05f
        titleView = TextView(this).apply {
            text = "Твоя библиотека и статьи"
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.rgb(35, 45, 55))
            setPadding(0, dp(14), 0, dp(6))
        }
        root.addView(titleView)
        articleView = TextView(this).apply {
            text = "После загрузки страницы её очищенный текст появится здесь. Можно будет увеличить буквы, уменьшить расстояние между строками и включить озвучивание."
            textSize = (14 + fontSeek.progress).toFloat()
            setTextColor(Color.rgb(35, 35, 35))
            setLineSpacing(spacingSeek.progress * 0.8f, 1.0f)
            setPadding(dp(2), dp(4), dp(2), dp(24))
            setTextIsSelectable(true)
        }
        articleScroll = ScrollView(this).apply { addView(articleView); visibility = View.GONE }
        root.addView(articleScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(button("Моя библиотека") { showLibrary() }, matchWrap())
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modeRow.addView(button("Страница сайта") { showWebPage() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        modeRow.addView(button("Режим чтения") { showReaderText() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        root.addView(modeRow)
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    if (!url.isNullOrBlank()) { currentUrl = url; urlInput.setText(url) }
                    return false
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!url.isNullOrBlank()) { currentUrl = url; urlInput.setText(url) }
                    extractPage()
                }
            }
        }
        root.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        fontSeek.progress = prefs.getInt("font", 8).coerceIn(0, 28)
        spacingSeek.progress = prefs.getInt("spacing", 6).coerceIn(0, 20)
    }

    private fun simpleSeek(change: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            change(progress)
            prefs.edit().putInt(if (seekBar?.max == 28) "font" else "spacing", progress).apply()
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    private fun showWebPage() {
        webView.visibility = View.VISIBLE
        articleScroll.visibility = View.GONE
        statusView.text = "Режим страницы: нажимай стрелки глав прямо на сайте."
    }

    private fun showReaderText() {
        webView.visibility = View.GONE
        articleScroll.visibility = View.VISIBLE
        statusView.text = "Режим чтения: текст подготовлен для озвучивания."
    }

    private fun loadArticle(raw: String) {
        if (raw.isBlank()) { statusView.text = "Сначала вставь ссылку."; return }
        val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        currentUrl = url
        currentText = ""
        statusView.text = "Загружаю страницу…"
        showWebPage()
        webView.loadUrl(url)
    }

    private fun extractPage() {
        val js = """
            (function() {
              const main = document.querySelector('article, main, [role="main"]') || document.body;
              const title = document.title || location.hostname;
              const text = (main.innerText || document.body.innerText || '').replace(/\\n{3,}/g, '\\n\\n').trim();
              return JSON.stringify({title:title, text:text});
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { value ->
            try {
                val jsonString = JSONTokener(value).nextValue() as String
                val obj = JSONObject(jsonString)
                currentTitle = obj.optString("title", "Без названия")
                currentText = obj.optString("text", "").trim()
                if (currentText.length > 100000) currentText = currentText.take(100000)
                titleView.text = currentTitle
                articleView.text = currentText.ifBlank { "Не удалось извлечь текст. Некоторые сайты защищают содержимое или загружают его особым способом." }
                statusView.text = if (currentText.isNotBlank()) "Страница загружена. Символов: ${currentText.length}" else "На странице не найден текст."
            } catch (_: Exception) {
                statusView.text = "Не получилось обработать страницу. Попробуй другую ссылку."
            }
        }
    }

    private fun loadAvailableVoices() {
        val voices = tts.voices?.filter { it.locale.language == "ru" }?.sortedWith(compareByDescending<android.speech.tts.Voice> { Regex("male|man|mascul|муж", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }.thenByDescending { it.quality }.thenBy { it.name }) ?: emptyList()
        val spinner = voiceSpinner ?: return
        val labels = mutableListOf("Голос Android по умолчанию")
        labels.addAll(voices.map { it.name + " · качество " + it.quality })
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        val saved = prefs.getString("voice_name", "") ?: ""
        val idx = voices.indexOfFirst { it.name == saved }
        spinner.setSelection(if (idx >= 0) idx + 1 else 0)
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                val voice = voices.getOrNull(position - 1)
                if (position == 0) { tts.setLanguage(Locale("ru", "RU")); prefs.edit().remove("voice_name").apply() }
                else if (voice != null && tts.setVoice(voice) == TextToSpeech.SUCCESS) { prefs.edit().putString("voice_name", voice.name).apply(); statusView.text = "Выбран голос: " + voice.name }
            }
        }
        statusView.text = if (voices.isEmpty()) "Нет дополнительных русских голосов в движке Android. Установи их в настройках синтеза речи." else "Доступно русских голосов: " + voices.size + ". Количество зависит от Android."
    }

    private fun speak() {
        if (!ttsReady) { statusView.text = "Система озвучивания ещё запускается."; return }
        if (currentText.isBlank()) { statusView.text = "Сначала загрузи статью."; return }
        tts.stop()
        tts.setSpeechRate(speechRate)
        speechChunks = splitForSpeech(prepareTextForSpeech(currentText))
        speechChunkIndex = 0
        speechPaused = false
        speakNextChunk()
    }

    private fun prepareTextForSpeech(source: String): String {
        return source
            .replace(Regex("[«»„“”\\\"‘’]"), "")
            .replace(Regex("\\.{2,}|…"), ", ")
            .replace(Regex("(?m)^\\s*[—–-]\\s*"), "")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex(" *([,.!?]) *"), "$1 ")
            .replace(Regex("(,\\s*){2,}"), ", ")
            .trim()
    }
    private fun splitForSpeech(text: String): List<String> {
        val chunks = mutableListOf<String>()
        var remaining = text.trim()
        while (remaining.isNotEmpty()) {
            if (remaining.length <= 3500) {
                chunks.add(remaining)
                break
            }
            var cut = remaining.lastIndexOf(' ', 3500).takeIf { it > 1000 } ?: 3500
            val sentenceCut = remaining.lastIndexOf('.', cut)
            if (sentenceCut > 1000) cut = sentenceCut + 1
            chunks.add(remaining.substring(0, cut).trim())
            remaining = remaining.substring(cut).trim()
        }
        return chunks
    }

    private fun speakNextChunk() {
        if (!ttsReady || speechPaused || speechChunkIndex >= speechChunks.size) {
            if (speechChunkIndex >= speechChunks.size) statusView.text = "Чтение завершено."
            return
        }
        val id = "readbook_chunk_$speechChunkIndex"
        tts.speak(speechChunks[speechChunkIndex], TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private fun pauseSpeech() {
        if (tts.isSpeaking) {
            speechPaused = true
            tts.stop()
            statusView.text = "Чтение остановлено. Нажми «Дальше», чтобы продолжить."
        }
    }

    private fun resumeSpeech() {
        if (speechChunks.isNotEmpty() && speechChunkIndex < speechChunks.size) {
            speechPaused = false
            speakNextChunk()
        } else {
            speak()
        }
    }

    private fun saveArticle() {
        if (currentText.isBlank()) { statusView.text = "Нет текста для сохранения."; return }
        val list = readSaved()
        val item = JSONObject().put("title", currentTitle).put("url", currentUrl).put("text", currentText)
        val updated = JSONArray()
        for (i in 0 until list.length()) {
            val old = list.optJSONObject(i)
            if (old?.optString("url") != currentUrl) updated.put(old)
        }
        updated.put(item)
        prefs.edit().putString("library", updated.toString()).apply()
        statusView.text = "Сохранено в библиотеку."
    }

    private fun readSaved(): JSONArray = try { JSONArray(prefs.getString("library", "[]")) } catch (_: Exception) { JSONArray() }

    private fun showLibrary() {
        val list = readSaved()
        if (list.length() == 0) { statusView.text = "Библиотека пока пуста."; return }
        val titles = ArrayList<String>()
        for (i in 0 until list.length()) titles.add(list.getJSONObject(i).optString("title", "Статья"))
        AlertDialogBuilder.show(this, titles) { index ->
            val item = list.getJSONObject(index)
            currentTitle = item.optString("title")
            currentUrl = item.optString("url")
            currentText = item.optString("text")
            titleView.text = currentTitle
            articleView.text = currentText
            showReaderText()
            statusView.text = "Открыто из библиотеки. Доступно без интернета."
        }
    }

    private fun toggleTheme(root: LinearLayout) {
        dark = !dark
        val bg = if (dark) Color.rgb(28, 30, 34) else Color.rgb(250, 248, 242)
        val fg = if (dark) Color.rgb(235, 235, 235) else Color.rgb(35, 35, 35)
        root.setBackgroundColor(bg)
        articleView.setTextColor(fg)
        titleView.setTextColor(fg)
        statusView.setTextColor(if (dark) Color.LTGRAY else Color.GRAY)
    }

    private fun button(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 12f
        isAllCaps = false
        setOnClickListener { action() }
    }
    private fun label(text: String) = TextView(this).apply { this.text = text; textSize = 13f }
    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3); bottomMargin = dp(3) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            var result = tts.setLanguage(Locale("ru", "RU"))
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                result = tts.setLanguage(Locale.getDefault())
            }
            ttsReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    runOnUiThread {
                        if (utteranceId?.startsWith("readbook_chunk_") == true && !speechPaused) {
                            speechChunkIndex++
                            speakNextChunk()
                        }
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    runOnUiThread { statusView.text = "Ошибка озвучивания. Проверь движок синтеза речи Android." }
                }
            })
            if (!ttsReady) statusView.text = "Не найден русский голос. Установи голосовые данные в настройках Android."
            else { statusView.text = "Озвучивание готово."; loadAvailableVoices() }
        }
    }

    override fun onDestroy() {
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }
}

private object AlertDialogBuilder {
    fun show(activity: Activity, titles: List<String>, onPick: (Int) -> Unit) {
        android.app.AlertDialog.Builder(activity)
            .setTitle("Моя библиотека")
            .setItems(titles.toTypedArray()) { _, which -> onPick(which) }
            .setNegativeButton("Закрыть", null)
            .show()
    }
}
