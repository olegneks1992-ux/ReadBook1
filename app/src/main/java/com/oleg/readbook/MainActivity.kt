package com.oleg.readbook

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.os.Build
import android.graphics.Color
import android.graphics.Typeface
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.text.InputType
import android.text.SpannableString
import android.text.style.UnderlineSpan
import android.view.MotionEvent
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
    private var articleBold = false
    private var speechRate = 1.0f
    private var speechChunks: List<String> = emptyList()
    private var speechChunkIndex = 0
    private var speechPaused = false
    private var speechChunkStarts: MutableList<Int> = mutableListOf()
    private var speechCurrentOffset = 0
    private var speechStartOffset = 0
    private var voiceSpinner: Spinner? = null
    private val prefs by lazy { getSharedPreferences("readbook", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        buildUi()
        restoreLastSession()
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
        val frame = FrameLayout(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(250, 248, 242))
        }

        titleView = TextView(this).apply {
            text = "ReadBook"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.rgb(35, 45, 55))
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        page.addView(titleView, LinearLayout.LayoutParams(-1, dp(42)))

        articleView = TextView(this).apply {
            text = "Открой сайт и нажми «Режим чтения», чтобы читать или слушать текст."
            textSize = (14 + prefs.getInt("font", 8).coerceIn(0, 28)).toFloat()
            articleBold = prefs.getBoolean("bold", false)
            setTypeface(null, if (articleBold) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(Color.rgb(35, 35, 35))
            setPadding(dp(12), dp(8), dp(12), dp(24))
            setTextIsSelectable(true)
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP && layout != null && currentText.isNotBlank()) {
                    val line = layout.getLineForVertical((event.y - totalPaddingTop + scrollY).toInt().coerceIn(0, layout.height))
                    val offset = layout.getOffsetForHorizontal(line, (event.x - totalPaddingLeft).coerceIn(0f, width.toFloat()))
                    speechStartOffset = offset.coerceIn(0, currentText.length)
                    speechCurrentOffset = speechStartOffset
                    statusView.text = "Место выбрано. Нажми «Читать»."
                }
                false
            }
        }
        articleScroll = ScrollView(this).apply {
            addView(articleView)
            visibility = View.GONE
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                        urlInput.setText(url)
                    }
                    return false
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                        urlInput.setText(url)
                    }
                    cleanPageAds()
                    extractPage()
                }
            }
        }
        page.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(articleScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        frame.addView(page, FrameLayout.LayoutParams(-1, -1))

        // Compact browser address bar at the top; it can be hidden from the drawer.
        val addressBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setBackgroundColor(Color.rgb(245, 245, 245))
        }
        urlInput = EditText(this).apply {
            hint = "Адрес сайта"
            textSize = 14f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
        }
        addressBar.addView(urlInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        addressBar.addView(button("Перейти") { loadArticle(urlInput.text.toString().trim()) }, LinearLayout.LayoutParams(-2, dp(42)))
        addressBar.addView(button("☰") { toggleDrawer() }, LinearLayout.LayoutParams(dp(48), dp(42)))
        val addressParams = FrameLayout.LayoutParams(-1, dp(54), Gravity.TOP).apply { topMargin = dp(38) }
        frame.addView(addressBar, addressParams)

        urlInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                loadArticle(urlInput.text.toString().trim()); true
            } else false
        }
        urlInput.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN) {
                loadArticle(urlInput.text.toString().trim()); true
            } else false
        }

        // All app controls live in one slide-down drawer.
        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(18))
            setBackgroundColor(Color.rgb(248, 248, 244))
            elevation = dp(12).toFloat()
            visibility = View.GONE
        }
        val drawerScroll = ScrollView(this)
        val drawerContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        drawerScroll.addView(drawerContent)
        drawer.addView(drawerScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        drawerContent.addView(TextView(this).apply {
            text = "МЕНЮ READBOOK"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.DKGRAY)
        }, matchWrap())

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        nav.addView(button("← Назад") { if (webView.canGoBack()) webView.goBack() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        nav.addView(button("Вперёд →") { if (webView.canGoForward()) webView.goForward() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        nav.addView(button("Обновить") { if (currentUrl.isNotBlank()) webView.reload() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        drawerContent.addView(nav, matchWrap())

        drawerContent.addView(label("Голос озвучивания"), matchWrap())
        voiceSpinner = Spinner(this)
        drawerContent.addView(voiceSpinner, LinearLayout.LayoutParams(-1, dp(48)))

        drawerContent.addView(button("Установить дополнительные голоса") {
            try {
                startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
            } catch (_: Exception) {
                try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
                catch (_: Exception) { statusView.text = "Открой настройки Android → Специальные возможности → Синтез речи." }
            }
        }, matchWrap())
        drawerContent.addView(TextView(this).apply {
            text = "Здесь отображаются русские голоса, доступные в установленном движке Android. Дополнительные голоса устанавливаются через движок; само приложение не может добавить системные голоса без их голосовых пакетов и лицензии."
            textSize = 11f
            setTextColor(Color.GRAY)
        }, matchWrap())

        val readActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        readActions.addView(button("▶ Читать") { showReaderText(); speak(); closeDrawer() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        readActions.addView(button("Пауза") { pauseSpeech() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        readActions.addView(button("Продолжить") { resumeSpeech() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        readActions.addView(button("Сохранить") { saveArticle() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        drawerContent.addView(readActions, matchWrap())

        val modes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modes.addView(button("Страница сайта") { showWebPage(); closeDrawer() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        modes.addView(button("Чистый текст") { showReaderText(); closeDrawer() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        drawerContent.addView(modes, matchWrap())

        drawerContent.addView(label("Размер текста"), matchWrap())
        val fontSeek = SeekBar(this).apply { max = 28; progress = prefs.getInt("font", 8).coerceIn(0, 28) }
        drawerContent.addView(fontSeek, matchWrap())
        fontSeek.setOnSeekBarChangeListener(simpleSeek { articleView.textSize = (14 + it).toFloat() })

        val fontStyleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fontStyleRow.addView(label("Начертание текста"), LinearLayout.LayoutParams(0, dp(42), 1f))
        lateinit var boldButton: Button
        boldButton = button(if (articleBold) "Жирный: ВКЛ" else "Жирный: ВЫКЛ") {
            articleBold = !articleBold
            articleView.setTypeface(null, if (articleBold) Typeface.BOLD else Typeface.NORMAL)
            prefs.edit().putBoolean("bold", articleBold).apply()
            boldButton.text = if (articleBold) "Жирный: ВКЛ" else "Жирный: ВЫКЛ"
        }
        fontStyleRow.addView(boldButton, LinearLayout.LayoutParams(-2, dp(42)))
        drawerContent.addView(fontStyleRow, matchWrap())

        drawerContent.addView(label("Расстояние между строками"), matchWrap())
        val spacingSeek = SeekBar(this).apply { max = 20; progress = prefs.getInt("spacing_compact", 10).coerceIn(0, 20) }
        drawerContent.addView(spacingSeek, matchWrap())
        spacingSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                articleView.setLineSpacing(0f, 0.75f + progress * 0.025f)
                prefs.edit().putInt("spacing_compact", progress).apply()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        articleView.setLineSpacing(0f, 0.75f + spacingSeek.progress * 0.025f)

        drawerContent.addView(label("Скорость речи"), matchWrap())
        val rateSeek = SeekBar(this).apply { max = 30; progress = prefs.getInt("speech_rate", 10).coerceIn(0, 30) }
        drawerContent.addView(rateSeek, matchWrap())
        rateSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                speechRate = 0.5f + progress * 0.05f
                prefs.edit().putInt("speech_rate", progress).apply()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        speechRate = 0.5f + rateSeek.progress * 0.05f

        val misc = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        misc.addView(button("Тёмная тема") { toggleTheme(page) }, LinearLayout.LayoutParams(0, dp(42), 1f))
        misc.addView(button("Библиотека") { showLibrary(); closeDrawer() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        drawerContent.addView(misc, matchWrap())

        statusView = TextView(this).apply {
            text = "Готово к работе"
            textSize = 12f
            setTextColor(Color.GRAY)
            setPadding(0, dp(8), 0, dp(4))
        }
        drawerContent.addView(statusView, matchWrap())
        drawer.addView(button("Закрыть меню") { closeDrawer() }, matchWrap())
        val drawerParams = FrameLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.78f).toInt(), Gravity.TOP)
        drawerParams.topMargin = dp(72)
        frame.addView(drawer, drawerParams)
        drawer.bringToFront()
        drawer.tag = "readbook_drawer"
        addressBar.tag = "readbook_address"
        setContentView(frame)
    }

    private fun toggleDrawer() {
        val drawer = findViewById<View>(android.R.id.content).findViewWithTag<View>("readbook_drawer")
        if (drawer != null) drawer.visibility = if (drawer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun closeDrawer() {
        val drawer = findViewById<View>(android.R.id.content).findViewWithTag<View>("readbook_drawer")
        drawer?.visibility = View.GONE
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

    // Cosmetic cleanup only: hide likely ad widgets without deleting page navigation or article content.
    private fun cleanPageAds() {
        val js = """
            (function() {
              if (window.__readbookAdCleanupInstalled) return;
              window.__readbookAdCleanupInstalled = true;
              const selectors = [
                'iframe[src*="doubleclick"]','iframe[src*="googlesyndication"]',
                'iframe[src*="adservice"]','[id^="google_ads"]',
                '[class*="advertisement"]','[id*="advertisement"]',
                '[class*="ad-banner"]','[id*="ad-banner"]',
                '[class*="adsbygoogle"]','ins.adsbygoogle',
                '[aria-label*="advertisement" i]','[aria-label*="реклам" i]'
              ];
              function hideAds() {
                document.querySelectorAll(selectors.join(',')).forEach(el => {
                  if (el.closest('article, main, [role="main"]')) return;
                  el.style.setProperty('display', 'none', 'important');
                });
              }
              hideAds();
              const observer = new MutationObserver(() => hideAds());
              observer.observe(document.documentElement, {childList:true, subtree:true});
              setTimeout(() => observer.disconnect(), 30000);
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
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
                speechStartOffset = 0
                speechCurrentOffset = 0
                statusView.text = if (currentText.isNotBlank()) "Страница загружена. Символов: ${currentText.length}" else "На странице не найден текст."
            } catch (_: Exception) {
                statusView.text = "Не получилось обработать страницу. Попробуй другую ссылку."
            }
        }
    }

    private fun loadAvailableVoices() {
        // Show every Russian voice exposed by the selected Android TTS engine.
        val voices = tts.voices?.filter { it.locale.language == "ru" }
            ?.sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.name }) ?: emptyList()
        val spinner = voiceSpinner ?: return
        val labels = mutableListOf("Голос Android по умолчанию")
        labels.addAll(voices.map {
            val installState = if (it.features?.contains("notInstalled") == true) " · не установлен" else ""
            it.name + " · качество " + it.quality + installState
        })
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
        statusView.text = if (voices.isEmpty()) "Нет русских голосов в выбранном движке Android. Открой настройки синтеза речи и установи русский пакет." else "Найдено русских голосов: " + voices.size + ". Список зависит от установленных движков и пакетов."
    }

    private fun restoreLastSession() {
        currentUrl = prefs.getString("last_url", "") ?: ""
        currentTitle = prefs.getString("last_title", "") ?: ""
        currentText = prefs.getString("last_text", "") ?: ""
        speechStartOffset = prefs.getInt("last_offset", 0).coerceIn(0, currentText.length)
        speechCurrentOffset = speechStartOffset
        if (currentText.isNotBlank()) {
            titleView.text = currentTitle.ifBlank { "ReadBook" }
            articleView.text = currentText
            urlInput.setText(currentUrl)
            showReaderText()
            articleScroll.post { articleScroll.scrollTo(0, prefs.getInt("last_scroll", 0).coerceAtLeast(0)) }
            statusView.text = "Восстановлено последнее чтение. Место: $speechStartOffset из ${currentText.length}."
        } else if (currentUrl.isNotBlank()) {
            urlInput.setText(currentUrl)
        }
    }

    private fun saveLastSession() {
        if (!::articleView.isInitialized) return
        val scroll = if (::articleScroll.isInitialized) articleScroll.scrollY else 0
        prefs.edit()
            .putString("last_url", currentUrl)
            .putString("last_title", currentTitle)
            .putString("last_text", currentText)
            .putInt("last_offset", speechCurrentOffset.coerceIn(0, currentText.length))
            .putInt("last_scroll", scroll)
            .apply()
        if (currentUrl.isNotBlank()) prefs.edit().putInt("progress_" + currentUrl.hashCode(), speechCurrentOffset.coerceIn(0, currentText.length)).apply()
    }

    private fun openTtsSettings() {
        try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
        catch (_: Exception) {
            try { startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) }
            catch (_: Exception) { statusView.text = "Открой настройки Android → Специальные возможности → Синтез речи." }
        }
    }

    private fun speak() {
        if (!ttsReady) { statusView.text = "Система озвучивания ещё запускается."; return }
        if (currentText.isBlank()) { statusView.text = "Сначала загрузи статью."; return }
        startSpeechFrom(speechStartOffset.coerceIn(0, currentText.length))
    }

    private fun startSpeechFrom(offset: Int) {
        tts.stop()
        startReadingService()
        tts.setSpeechRate(speechRate)
        speechPaused = false
        speechCurrentOffset = offset.coerceIn(0, currentText.length)
        speechStartOffset = speechCurrentOffset
        speechChunks = splitForSpeech(currentText, speechCurrentOffset, speechChunkStarts)
        speechChunkIndex = 0
        speakNextChunk()
    }

    private fun splitForSpeech(source: String, from: Int, starts: MutableList<Int>): List<String> {
        val chunks = mutableListOf<String>()
        starts.clear()
        var position = from.coerceIn(0, source.length)
        while (position < source.length) {
            var end = minOf(position + 3500, source.length)
            if (end < source.length) {
                val space = source.lastIndexOf(' ', end)
                if (space > position + 1000) end = space
                val sentence = source.lastIndexOf('.', end)
                if (sentence > position + 1000) end = sentence + 1
            }
            starts.add(position)
            chunks.add(source.substring(position, end))
            position = end
            while (position < source.length && source[position].isWhitespace()) position++
        }
        return chunks
    }

    private fun highlightSpeechRange(start: Int, length: Int) {
        if (!::articleView.isInitialized || currentText.isBlank()) return
        val safeStart = start.coerceIn(0, currentText.length)
        val safeEnd = (safeStart + length.coerceAtLeast(1)).coerceAtMost(currentText.length)
        speechCurrentOffset = safeStart
        val styled = SpannableString(currentText)
        styled.setSpan(UnderlineSpan(), safeStart, safeEnd, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        articleView.text = styled
        articleView.post {
            val textLayout = articleView.layout ?: return@post
            val line = textLayout.getLineForOffset(safeStart)
            val target = (textLayout.getLineTop(line) + textLayout.getLineBottom(line)) / 2 - articleScroll.height / 2
            articleScroll.smoothScrollTo(0, target.coerceAtLeast(0))
        }
    }

    private fun speakNextChunk() {
        if (!ttsReady || speechPaused || speechChunkIndex >= speechChunks.size) {
            if (speechChunkIndex >= speechChunks.size) {
                statusView.text = "Чтение завершено."
                speechCurrentOffset = currentText.length
                stopReadingService()
            }
            return
        }
        val id = "readbook_chunk_$speechChunkIndex"
        tts.speak(speechChunks[speechChunkIndex], TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private fun startReadingService() {
        val intent = Intent(this, ReadingService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
    }

    private fun stopReadingService() {
        stopService(Intent(this, ReadingService::class.java))
    }

    private fun pauseSpeech() {
        if (tts.isSpeaking) {
            speechPaused = true
            tts.stop()
            speechStartOffset = speechCurrentOffset.coerceIn(0, currentText.length)
            stopReadingService()
            statusView.text = "Пауза. Продолжение с этого места."
        }
    }

    private fun resumeSpeech() {
        if (speechPaused || speechCurrentOffset > 0) startSpeechFrom(speechStartOffset.coerceIn(0, currentText.length))
        else speak()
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
            speechStartOffset = prefs.getInt("progress_" + currentUrl.hashCode(), 0).coerceIn(0, currentText.length)
            speechCurrentOffset = speechStartOffset
            saveLastSession()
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
                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    val index = utteranceId?.substringAfterLast("_")?.toIntOrNull() ?: return
                    val base = speechChunkStarts.getOrNull(index) ?: return
                    val absoluteOffset = base + start
                    speechCurrentOffset = absoluteOffset.coerceIn(0, currentText.length)
                    prefs.edit().putInt("last_offset", speechCurrentOffset).apply()
                    runOnUiThread { if (!speechPaused) highlightSpeechRange(absoluteOffset, end - start) }
                }
                override fun onDone(utteranceId: String?) {
                    runOnUiThread {
                        if (utteranceId?.startsWith("readbook_chunk_") == true && !speechPaused) {
                            speechChunkIndex++
                            speechCurrentOffset = speechChunkStarts.getOrNull(speechChunkIndex) ?: currentText.length
                            speechStartOffset = speechCurrentOffset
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

    override fun onPause() {
        saveLastSession()
        super.onPause()
    }

    override fun onStop() {
        saveLastSession()
        super.onStop()
    }

    override fun onDestroy() {
        saveLastSession()
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        stopReadingService()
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
