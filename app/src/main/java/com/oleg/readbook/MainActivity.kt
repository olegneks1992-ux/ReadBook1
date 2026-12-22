package com.oleg.readbook

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.SpannableString
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private data class SpeechPart(val text: String, val start: Int)

    private lateinit var runtime: GeckoRuntime
    private lateinit var session: GeckoSession
    private lateinit var browser: GeckoView
    private lateinit var address: EditText
    private lateinit var reader: TextView
    private lateinit var scroll: ScrollView
    private lateinit var status: TextView
    private lateinit var tts: TextToSpeech
    private var ready = false
    private var pageText = ""
    private var title = "ReadBook"
    private var rate = 1.0f
    private var parts = listOf<SpeechPart>()
    private var index = 0
    private var activeStart = 0
    private var activeId = ""
    private var readingPrepared = false
    private var isPaused = false
    private var resumeOffset = 0
    private var activeBaseOffset = 0
    private val prefs by lazy { getSharedPreferences("readbook_state", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var touchX = 0f
    private var touchY = 0f
    private var touchAt = 0L
    private var retryCount = 0
    private var savedPageHash = 0
    private var lastProgressSaveAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) window.setDecorFitsSystemWindows(true)
        tts = TextToSpeech(this, this)
        runtime = GeckoRuntime.create(this)
        session = GeckoSession()
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny> {
                val requestedUri = request.uri
                val scheme = Uri.parse(requestedUri).scheme?.lowercase(Locale.ROOT).orEmpty()
                if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW &&
                    (scheme == "http" || scheme == "https")) {
                    session.loadUri(requestedUri)
                    return GeckoResult.deny()
                }
                if (scheme !in setOf("http", "https", "about", "data", "blob", "javascript")) {
                    try {
                        val externalIntent = if (scheme == "intent") Intent.parseUri(requestedUri, Intent.URI_INTENT_SCHEME)
                        else Intent(Intent.ACTION_VIEW, Uri.parse(requestedUri))
                        externalIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(externalIntent)
                    } catch (_: Exception) {
                        runOnUiThread { status.text = "Не удалось открыть ссылку во внешнем приложении" }
                    }
                    return GeckoResult.deny()
                }
                return GeckoResult.allow()
            }
        }
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                prefs.edit().putString("last_url", url).apply()
                runOnUiThread { if (::address.isInitialized) address.setText(url) }
            }
        }
        session.open(runtime)
        buildUi()
        restoreReaderState()
        installReaderExtension()
        val incoming = intent?.dataString
        val savedUrl = prefs.getString("last_url", null)
        val firstUrl = incoming?.takeIf { it.isNotBlank() } ?: savedUrl?.takeIf { it.isNotBlank() } ?: "https://www.mozilla.org"
        address.setText(firstUrl)
        session.loadUri(firstUrl)
    }

    private fun installReaderExtension() {
        val delegate = object : WebExtension.MessageDelegate {
            override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
                val data = message as? JSONObject ?: return null
                if (data.optString("type") == "READBOOK_PAGE") {
                    val text = data.optString("text", "").trim()
                    val pageTitle = data.optString("title", "ReadBook")
                    runOnUiThread {
                        if (text.isNotBlank()) {
                            val oldText = pageText
                            pageText = text
                            title = pageTitle
                            if (oldText.isBlank() || oldText != text) {
                                readingPrepared = false
                                index = 0
                                resumeOffset = 0
                            }
                            reader.text = pageText
                            saveReaderState()
                            status.text = "Страница готова к чтению"
                        }
                    }
                }
                return null
            }
        }
        runtime.webExtensionController.ensureBuiltIn("resource://android/assets/readbook/", "readbook@local")
            .accept(
                { extension ->
                    if (extension != null) {
                        session.webExtensionController.setMessageDelegate(extension, delegate, "browser")
                        runOnUiThread { status.text = "Firefox engine / ReadBook подключён" }
                    } else runOnUiThread { status.text = "Не удалось подключить расширение ReadBook" }
                },
                { error -> runOnUiThread { status.text = "Ошибка расширения: ${error?.message ?: "неизвестная ошибка"}" } }
            )
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(250,248,242))
            setOnApplyWindowInsetsListener { view, insets ->
                val topInset: Int
                val bottomInset: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    topInset = bars.top
                    bottomInset = bars.bottom
                } else {
                    @Suppress("DEPRECATION") val top = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION") val bottom = insets.systemWindowInsetBottom
                    topInset = top
                    bottomInset = bottom
                }
                view.setPadding(0, topInset + dp(24), 0, bottomInset + dp(8))
                insets
            }
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        address = EditText(this).apply { hint = "Адрес сайта"; setSingleLine(true); textSize = 14f; imeOptions = EditorInfo.IME_ACTION_GO }
        bar.addView(address, LinearLayout.LayoutParams(0, dp(48), 1f))
        bar.addView(Button(this).apply { text = "Открыть"; setOnClickListener { load(address.text.toString()) } })
        root.addView(bar)
        address.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) { load(address.text.toString()); true } else false
        }
        browser = GeckoView(this)
        browser.setSession(session)
        root.addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))
        scroll = ScrollView(this).apply { visibility = View.GONE; isFillViewport = true }
        reader = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.DKGRAY)
            setPadding(dp(16), dp(16), dp(16), dp(32))
            setTextIsSelectable(true)
        }
        reader.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchX = event.x
                    touchY = event.y
                    touchAt = System.currentTimeMillis()
                }
                MotionEvent.ACTION_UP -> {
                    val quickTap = System.currentTimeMillis() - touchAt < 400L
                    val smallMove = kotlin.math.abs(event.x - touchX) < dp(14) && kotlin.math.abs(event.y - touchY) < dp(14)
                    val layout = reader.layout
                    if (quickTap && smallMove && layout != null && pageText.isNotBlank()) {
                        val y = (event.y - reader.totalPaddingTop + reader.scrollY).toInt().coerceAtLeast(0)
                        val line = layout.getLineForVertical(y.coerceAtMost((layout.height - 1).coerceAtLeast(0)))
                        val offset = layout.getOffsetForHorizontal(line, (event.x - reader.totalPaddingLeft).coerceAtLeast(0f))
                        startReadingFrom(offset.coerceIn(0, pageText.length))
                    }
                }
            }
            false
        }
        scroll.addView(reader, android.widget.FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(Button(this).apply {
            text = "Читать"
            setOnClickListener { if (pageText.isBlank()) status.text = "Подожди загрузки текста страницы" else startReading() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(Button(this).apply { text = "Пауза"; setOnClickListener { pauseReading() } }, LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(Button(this).apply { text = "Стоп"; setOnClickListener { tts.stop(); stopReadingService(); isPaused=false; readingPrepared=false; index=0; resumeOffset=0; saveReaderState(); clearHighlight(); status.text="Остановлено" } }, LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(Button(this).apply { text = "Сайт"; setOnClickListener { browser.visibility=View.VISIBLE; scroll.visibility=View.GONE } }, LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(controls)
        status = TextView(this).apply { text="Запуск Firefox engine…"; textSize=12f; setPadding(dp(8), dp(4), dp(8), dp(8)) }
        root.addView(status)
        setContentView(root)
        root.requestApplyInsets()
    }

    private fun load(raw: String) {
        var url=raw.trim()
        if (url.isBlank()) return
        if (!url.startsWith("http://") && !url.startsWith("https://")) url="https://$url"
        address.setText(url)
        browser.visibility=View.VISIBLE
        scroll.visibility=View.GONE
        prefs.edit().putString("last_url", url).apply()
        pageText = ""
        readingPrepared = false
        isPaused = false
        index = 0
        resumeOffset = 0
        saveReaderState()
        status.text="Загрузка страницы…"
        session.loadUri(url)
    }

    private fun prepareReading() {
        parts = Regex("[^.!?\\n]+[.!?]?").findAll(pageText)
            .map { SpeechPart(it.value.trim(), it.range.first + (it.value.indexOf(it.value.trim()).coerceAtLeast(0))) }
            .filter { it.text.isNotBlank() }.toList()
        readingPrepared = true
    }

    private fun startReading() {
        if (!readingPrepared) {
            tts.stop()
            prepareReading()
            index = index.coerceIn(0, parts.size)
            resumeOffset = resumeOffset.coerceAtLeast(0)
            if (index in parts.indices) resumeOffset = resumeOffset.coerceAtMost(parts[index].text.length)
        }
        reader.text = pageText
        browser.visibility = View.GONE
        scroll.visibility = View.VISIBLE
        status.text = "$title · фрагментов: ${parts.size}"
        if (parts.isEmpty()) return
        isPaused = false
        startReadingService()
        saveReaderState()
        speakNext()
    }

    private fun startReadingFrom(offset: Int) {
        if (pageText.isBlank()) return
        if (!readingPrepared) prepareReading()
        val target = offset.coerceIn(0, pageText.length)
        val found = parts.indexOfFirst { it.start + it.text.length > target }
        index = if (found >= 0) found else parts.size
        resumeOffset = if (index in parts.indices) (target - parts[index].start).coerceIn(0, parts[index].text.length) else 0
        isPaused = false
        startReading()
    }

    private fun startReadingService() {
        val serviceIntent = Intent(this, ReadingService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
        else startService(serviceIntent)
    }

    private fun stopReadingService() {
        stopService(Intent(this, ReadingService::class.java))
    }

    private fun saveReaderState() {
        try {
            if (pageText.isNotBlank() && pageText.hashCode() != savedPageHash) {
                openFileOutput("last_page.txt", MODE_PRIVATE).use { it.write(pageText.toByteArray(Charsets.UTF_8)) }
                savedPageHash = pageText.hashCode()
            }
            val now = System.currentTimeMillis()
            if (now - lastProgressSaveAt >= 800L || isPaused || !readingPrepared) {
                prefs.edit()
                    .putString("last_url", prefs.getString("last_url", "") ?: "")
                    .putString("last_title", title)
                    .putInt("speech_index", index)
                    .putInt("resume_offset", resumeOffset)
                    .apply()
                lastProgressSaveAt = now
            }
        } catch (_: Exception) { }
    }

    private fun restoreReaderState() {
        try {
            val file = java.io.File(filesDir, "last_page.txt")
            if (file.exists()) {
                pageText = file.readText(Charsets.UTF_8)
                savedPageHash = pageText.hashCode()
                title = prefs.getString("last_title", "ReadBook") ?: "ReadBook"
                index = prefs.getInt("speech_index", 0).coerceAtLeast(0)
                resumeOffset = prefs.getInt("resume_offset", 0).coerceAtLeast(0)
                reader.text = pageText
                status.text = "Последняя страница восстановлена"
            }
        } catch (_: Exception) { }
    }

    private fun pauseReading() {
        if (!readingPrepared || index !in parts.indices || isPaused) return
        isPaused = true
        tts.stop()
        stopReadingService()
        saveReaderState()
        status.text = "Пауза · нажми «Читать», чтобы продолжить"
    }

    private fun speakNext() {
        if (!ready || index >= parts.size) {
            if (index >= parts.size) { readingPrepared = false; isPaused = false; resumeOffset = 0; saveReaderState(); stopReadingService(); clearHighlight(); status.text = "Чтение завершено" }
            return
        }
        val part = parts[index]
        val offset = resumeOffset.coerceIn(0, part.text.length)
        val remaining = part.text.substring(offset)
        activeBaseOffset = offset
        activeStart = part.start + offset
        activeId = "read_${index}_${part.start}_$offset"
        highlight(activeStart, activeStart + remaining.length, true)
        tts.setSpeechRate(rate)
        val result = tts.speak(remaining, TextToSpeech.QUEUE_FLUSH, null, activeId)
        if (result == TextToSpeech.ERROR) status.text = "Не удалось запустить чтение"
    }

    private fun highlight(start: Int, end: Int, center: Boolean) {
        if (!::reader.isInitialized || pageText.isEmpty()) return
        val safeStart = start.coerceIn(0, pageText.length)
        val safeEnd = end.coerceIn(safeStart, pageText.length)
        val styled = SpannableString(pageText)
        if (safeEnd > safeStart) {
            styled.setSpan(BackgroundColorSpan(Color.rgb(205, 207, 210)), safeStart, safeEnd, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
            styled.setSpan(ForegroundColorSpan(Color.BLACK), safeStart, safeEnd, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        reader.text = styled
        if (center) centerOffset(safeStart)
    }

    private fun centerOffset(offset: Int) {
        scroll.post {
            val layout = reader.layout ?: return@post
            if (layout.lineCount == 0) return@post
            val line = layout.getLineForOffset(offset.coerceIn(0, reader.text.length))
            val lineTop = layout.getLineTop(line)
            val lineBottom = layout.getLineBottom(line)
            val target = reader.top + (lineTop + lineBottom) / 2 - scroll.height / 2
            scroll.smoothScrollTo(0, target.coerceAtLeast(0))
        }
    }

    private fun clearHighlight() {
        if (::reader.isInitialized && pageText.isNotEmpty()) reader.text = pageText
    }

    override fun onInit(result: Int) {
        if (result != TextToSpeech.SUCCESS) return
        ready=true
        tts.language=Locale("ru","RU")
        tts.setOnUtteranceProgressListener(object: UtteranceProgressListener() {
            override fun onStart(id:String?) {
                if (id == activeId && !isPaused && index in parts.indices) runOnUiThread {
                    val part = parts[index]
                    highlight(activeStart, part.start + part.text.length, true)
                }
            }
            override fun onRangeStart(id:String?, start:Int, end:Int, frame:Int) {
                if (id == activeId && index in parts.indices) runOnUiThread {
                    val part = parts[index]
                    val fromOffset = (activeBaseOffset + start).coerceIn(0, part.text.length)
                    val toOffset = (activeBaseOffset + end).coerceIn(fromOffset, part.text.length)
                    resumeOffset = fromOffset
                    saveReaderState()
                    val from = part.start + fromOffset
                    val to = part.start + toOffset
                    if (to > from) highlight(from, to, true)
                }
            }
            override fun onDone(id:String?) {
                runOnUiThread {
                    if (id == activeId && !isPaused) {
                        index++
                        resumeOffset = 0
                        retryCount = 0
                        saveReaderState()
                        if (index < parts.size) speakNext()
                        else { readingPrepared=false; stopReadingService(); saveReaderState(); clearHighlight(); status.text="Чтение завершено" }
                    }
                }
            }
            override fun onError(id:String?) {
                if (id == activeId) runOnUiThread {
                    if (!isPaused && retryCount < 2) {
                        retryCount++
                        status.text = "Сбой голоса — повторяю фразу…"
                        handler.postDelayed({ if (!isPaused && readingPrepared) speakNext() }, 800L)
                    } else {
                        isPaused = true
                        stopReadingService()
                        saveReaderState()
                        status.text = "Голос остановился. Место сохранено — нажми «Читать» для продолжения."
                    }
                }
            }
        })
    }

    private fun dp(v:Int)= (v*resources.displayMetrics.density).toInt()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.takeIf { it.isNotBlank() }?.let { load(it) }
    }

    // Persisted last URL is used when Android recreates the Activity.
    override fun onSaveInstanceState(outState: Bundle) {
        saveReaderState()
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        saveReaderState()
        // While the foreground playback service is active, do not stop the TTS engine
        // merely because Android temporarily destroys the browser Activity.
        if (::tts.isInitialized && (!readingPrepared || isPaused || isFinishing)) {
            if (isPaused || !readingPrepared) { tts.stop(); tts.shutdown() }
        }
        if (::session.isInitialized) session.close()
        if (::runtime.isInitialized) runtime.shutdown()
        super.onDestroy()
    }
}
