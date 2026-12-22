package com.oleg.readbook

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
    private var sentences = listOf<String>()
    private var index = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep Android's status and navigation bars outside the app content.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(true)
        }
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

                // Sites often open OAuth providers in a popup/new tab. This app has
                // one browser surface, so load that destination in the current tab.
                if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW &&
                    (scheme == "http" || scheme == "https")
                ) {
                    session.loadUri(requestedUri)
                    return GeckoResult.deny()
                }

                // Hand app/deep links (for example vk:// or intent://) to Android.
                if (scheme !in setOf("http", "https", "about", "data", "blob", "javascript")) {
                    try {
                        val externalIntent = if (scheme == "intent") {
                            Intent.parseUri(requestedUri, Intent.URI_INTENT_SCHEME)
                        } else {
                            Intent(Intent.ACTION_VIEW, Uri.parse(requestedUri))
                        }
                        externalIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(externalIntent)
                    } catch (_: Exception) {
                        runOnUiThread {
                            status.text = "Не удалось открыть ссылку во внешнем приложении"
                        }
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
            override fun onMessage(
                nativeApp: String,
                message: Any,
                sender: WebExtension.MessageSender
            ): GeckoResult<Any>? {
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

        runtime.webExtensionController
            .ensureBuiltIn("resource://android/assets/readbook/", "readbook@local")
            .accept(
                { extension ->
                    if (extension != null) {
                        session.webExtensionController.setMessageDelegate(extension, delegate, "browser")
                        runOnUiThread { status.text = "Firefox engine / ReadBook подключён" }
                    } else {
                        runOnUiThread { status.text = "Не удалось подключить расширение ReadBook" }
                    }
                },
                { error ->
                    runOnUiThread { status.text = "Ошибка расширения: ${error?.message ?: "неизвестная ошибка"}" }
                }
            )
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(250,248,242))
            // Extra breathing room: address bar below the status area and controls
            // above the Android gesture/three-button navigation area.
            setOnApplyWindowInsetsListener { view, insets ->
                val topInset: Int
                val bottomInset: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    topInset = bars.top
                    bottomInset = bars.bottom
                } else {
                    @Suppress("DEPRECATION")
                    val top = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    val bottom = insets.systemWindowInsetBottom
                    topInset = top
                    bottomInset = bottom
                }
                view.setPadding(0, topInset + dp(24), 0, bottomInset + dp(8))
                insets
            }
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        address = EditText(this).apply {
            hint = "Адрес сайта"
            setSingleLine(true)
            textSize = 14f
            imeOptions = EditorInfo.IME_ACTION_GO
        }
        bar.addView(address, LinearLayout.LayoutParams(0, dp(48), 1f))
        bar.addView(Button(this).apply { text = "Открыть"; setOnClickListener { load(address.text.toString()) } })
        root.addView(bar)
        address.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_GO) { load(address.text.toString()); true } else false
        }

        browser = GeckoView(this)
        browser.setSession(session)
        root.addView(browser, LinearLayout.LayoutParams(-1, 0, 1f))

        scroll = ScrollView(this).apply { visibility = View.GONE }
        reader = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.DKGRAY)
            setPadding(dp(16), dp(16), dp(16), dp(32))
            setTextIsSelectable(true)
        }
        scroll.addView(reader)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(Button(this).apply {
            text = "Читать"
            setOnClickListener {
                if (pageText.isBlank()) status.text = "Подожди загрузки текста страницы"
                else startReading()
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(Button(this).apply { text = "Пауза"; setOnClickListener { tts.stop(); status.text = "Пауза" } }, LinearLayout.LayoutParams(0, dp(48), 1f))
        controls.addView(Button(this).apply { text = "Стоп"; setOnClickListener { tts.stop(); index=0; status.text="Остановлено" } }, LinearLayout.LayoutParams(0, dp(48), 1f))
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
        status.text="Загрузка страницы…"
        session.loadUri(url)
    }

    private fun startReading() {
        reader.text = pageText
        browser.visibility = View.GONE
        scroll.visibility = View.VISIBLE
        sentences = Regex("[^.!?\\n]+[.!?]?").findAll(pageText)
            .map { it.value.trim() }.filter { it.isNotBlank() }.toList()
        index = 0
        status.text = "$title · фрагментов: ${sentences.size}"
        speakNext()
    }

    private fun speakNext() {
        if (!ready || index >= sentences.size) {
            if (index >= sentences.size) status.text = "Чтение завершено"
            return
        }
        tts.setSpeechRate(rate)
        tts.speak(sentences[index], TextToSpeech.QUEUE_FLUSH, null, "sentence_$index")
    }

    override fun onInit(result: Int) {
        if (result != TextToSpeech.SUCCESS) return
        ready=true
        tts.language=Locale("ru","RU")
        tts.setOnUtteranceProgressListener(object: UtteranceProgressListener() {
            override fun onStart(id:String?) {}
            override fun onDone(id:String?) {
                runOnUiThread { index++; if (index<sentences.size) speakNext() else status.text="Чтение завершено" }
            }
            override fun onError(id:String?) { runOnUiThread { status.text="Ошибка синтеза речи Android" } }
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
