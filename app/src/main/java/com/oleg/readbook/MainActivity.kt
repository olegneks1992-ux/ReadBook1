package com.oleg.readbook

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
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
        tts = TextToSpeech(this, this)
        val runtime = GeckoRuntime.create(this)
        session = GeckoSession()
        session.open(runtime)
        buildUi()
        val incoming = intent?.dataString
        if (!incoming.isNullOrBlank()) load(incoming)
        else load("https://www.mozilla.org")
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(250,248,242))
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        address = EditText(this).apply {
            hint = "Адрес сайта"; singleLine = true; textSize = 14f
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
            textSize = 18f; setTextColor(Color.DKGRAY); setPadding(dp(16),dp(16),dp(16),dp(32))
            setTextIsSelectable(true)
        }
        scroll.addView(reader)
        root.addView(scroll, LinearLayout.LayoutParams(-1,0,1f))

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(Button(this).apply { text = "Читать"; setOnClickListener { extractPage() } }, LinearLayout.LayoutParams(0,dp(48),1f))
        controls.addView(Button(this).apply { text = "Пауза"; setOnClickListener { tts.stop(); status.text = "Пауза" } }, LinearLayout.LayoutParams(0,dp(48),1f))
        controls.addView(Button(this).apply { text = "Стоп"; setOnClickListener { tts.stop(); index=0; status.text="Остановлено" } }, LinearLayout.LayoutParams(0,dp(48),1f))
        controls.addView(Button(this).apply { text = "Сайт"; setOnClickListener { browser.visibility=View.VISIBLE; scroll.visibility=View.GONE } }, LinearLayout.LayoutParams(0,dp(48),1f))
        root.addView(controls)
        status = TextView(this).apply { text="Firefox engine / GeckoView готов"; textSize=12f; setPadding(dp(8),dp(4),dp(8),dp(8)) }
        root.addView(status)
        setContentView(root)
    }

    private fun load(raw: String) {
        var url=raw.trim()
        if (url.isBlank()) return
        if (!url.startsWith("http://") && !url.startsWith("https://")) url="https://$url"
        address.setText(url)
        browser.visibility=View.VISIBLE
        scroll.visibility=View.GONE
        status.text="Загрузка страницы…"
        session.loadUri(url)
    }

    private fun extractPage() {
        status.text="Извлекаю текст страницы…"
        val js = """JSON.stringify({title:document.title||location.hostname,text:(document.querySelector('article,main,[role=main]')||document.body).innerText||''})"""
        session.evaluateJS(js).then({ value ->
            runOnUiThread {
                try {
                    val raw = value?.toString() ?: "{}"
                    val obj = org.json.JSONObject(raw)
                    title=obj.optString("title","ReadBook")
                    pageText=obj.optString("text","").replace(Regex("\\n{3,}"),"\n\n").trim()
                    if (pageText.isBlank()) { status.text="Текст не найден на странице"; return@runOnUiThread }
                    reader.text=pageText
                    browser.visibility=View.GONE
                    scroll.visibility=View.VISIBLE
                    sentences=Regex("[^.!?\\n]+[.!?]?").findAll(pageText).map { it.value.trim() }.filter { it.isNotBlank() }.toList()
                    index=0
                    status.text="$title · фрагментов: ${sentences.size}"
                    speakNext()
                } catch (e: Exception) { status.text="Не удалось обработать страницу: ${e.message}" }
            }
            null
        }, { error ->
            runOnUiThread { status.text="Ошибка чтения страницы: ${error.message}" }
            null
        })
    }

    private fun speakNext() {
        if (!ready || index >= sentences.size) { if (index >= sentences.size) status.text="Чтение завершено"; return }
        val part=sentences[index]
        tts.setSpeechRate(rate)
        tts.speak(part,TextToSpeech.QUEUE_FLUSH,null,"sentence_$index")
    }

    override fun onInit(result: Int) {
        if (result != TextToSpeech.SUCCESS) return
        ready=true
        tts.language=Locale("ru","RU")
        tts.setOnUtteranceProgressListener(object: UtteranceProgressListener() {
            override fun onStart(id:String?) {}
            override fun onDone(id:String?) { runOnUiThread { index++; if (index<sentences.size) speakNext() else status.text="Чтение завершено" } }
            override fun onError(id:String?) { runOnUiThread { status.text="Ошибка синтеза речи Android" } }
        })
    }

    private fun dp(v:Int)= (v*resources.displayMetrics.density).toInt()
    override fun onDestroy() { if (::tts.isInitialized) { tts.stop(); tts.shutdown() }; if (::session.isInitialized) session.close(); super.onDestroy() }
}
