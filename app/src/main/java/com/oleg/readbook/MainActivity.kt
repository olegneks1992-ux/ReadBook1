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
        session.open(runtime)
        buildUi()
        installReaderExtension()
        val incoming = intent?.dataString
        if (!incoming.isNullOrBlank()) load(incoming) else load("https://www.mozilla.org")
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
                            pageText = text
                            title = pageTitle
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
        scroll.addView(reader, android.widget.FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(Button(this).apply {
            text = "Читать"
            setOnClickListener { if (pageText.isBlank()) status.text = "Подожди загрузки текста страницы" else startReading() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(Button(this).apply { text = "Пауза"; setOnClickListener { pauseReading() } }, LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(Button(this).apply { text = "Стоп"; setOnClickListener { tts.stop(); isPaused=false; readingPrepared=false; index=0; resumeOffset=0; clearHighlight(); status.text="Остановлено" } }, LinearLayout.LayoutParams(0, dp(48), 1f))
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
        pageText = ""
        readingPrepared = false
        isPaused = false
        index = 0
        resumeOffset = 0
        status.text="Загрузка страницы…"
        session.loadUri(url)
    }

    private fun startReading() {
        if (!readingPrepared) {
            tts.stop()
            parts = Regex("[^.!?\\n]+[.!?]?").findAll(pageText)
                .map { SpeechPart(it.value.trim(), it.range.first + (it.value.indexOf(it.value.trim()).coerceAtLeast(0))) }
                .filter { it.text.isNotBlank() }.toList()
            index = 0
            resumeOffset = 0
            readingPrepared = true
        }
        reader.text = pageText
        browser.visibility = View.GONE
        scroll.visibility = View.VISIBLE
        status.text = "$title · фрагментов: ${parts.size}"
        if (parts.isEmpty()) return
        isPaused = false
        speakNext()
    }

    private fun pauseReading() {
        if (!readingPrepared || index !in parts.indices || isPaused) return
        isPaused = true
        tts.stop()
        status.text = "Пауза · нажми «Читать», чтобы продолжить"
    }

    private fun speakNext() {
        if (!ready || index >= parts.size) {
            if (index >= parts.size) { readingPrepared = false; isPaused = false; resumeOffset = 0; clearHighlight(); status.text = "Чтение завершено" }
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
                        if (index < parts.size) speakNext()
                        else { readingPrepared=false; clearHighlight(); status.text="Чтение завершено" }
                    }
                }
            }
            override fun onError(id:String?) { if (id == activeId) runOnUiThread { status.text="Ошибка синтеза речи Android" } }
        })
    }

    private fun dp(v:Int)= (v*resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        if (::session.isInitialized) session.close()
        if (::runtime.isInitialized) runtime.shutdown()
        super.onDestroy()
    }
}
