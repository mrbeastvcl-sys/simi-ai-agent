package com.simi.agent

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.*
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.*
import java.util.concurrent.Executors
import kotlin.math.abs

class SimiFloatingService : Service(), TextToSpeech.OnInitListener {

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleView: TextView
    private lateinit var answerCard: TextView
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var isAutoModeActive = false
    private var isTtsSpeaking = false
    private val chatHistory = mutableListOf<JSONObject>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotifChannel()
        val notif = Notification.Builder(this, "simi_channel")
            .setContentTitle("SIMI Universal AI প্রস্তুত")
            .setContentText("বাবলে ট্যাপ করলে অটো শুনতে থাকবে")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notif)
        }

        tts = TextToSpeech(this, this)
        setupFloatingUI()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val lang = getSharedPreferences("simi_prefs", Context.MODE_PRIVATE).getString("lang", "bn-BD") ?: "bn-BD"
            applyFemaleVoice(lang)

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isTtsSpeaking = true
                    setBubbleColor("#F6C453", "বলছি")
                }

                override fun onDone(utteranceId: String?) {
                    isTtsSpeaking = false
                    scheduleNextListenIfAuto()
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    isTtsSpeaking = false
                    scheduleNextListenIfAuto()
                }
            })
        }
    }

    private fun applyFemaleVoice(langTag: String) {
        val locale = Locale.forLanguageTag(langTag)
        tts?.language = locale
        val prefix = locale.language
        val voices = tts?.voices?.filter { it.locale.language == prefix } ?: emptyList()

        val female = voices.firstOrNull { v ->
            val n = v.name.lowercase()
            (n.contains("female") || n.contains("ban") || n.contains("bnf") || n.contains("sfg") || n.contains("tpf")) && !n.contains("-male")
        } ?: voices.firstOrNull { v ->
            val n = v.name.lowercase()
            !n.contains("male") && !n.contains("bdb") && !n.contains("bng")
        } ?: voices.firstOrNull()

        if (female != null) tts?.voice = female
        tts?.setPitch(1.14f)
        tts?.setSpeechRate(0.95f)
    }

    private fun setupFloatingUI() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        bubbleView = TextView(this).apply {
            text = "SIMI"
            textSize = 13f
            setTextColor(Color.parseColor("#07080C"))
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#F6C453"))
                setStroke(5, Color.parseColor("#2DD4BF"))
            }
            width = 148
            height = 148
        }

        val bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 350
        }

        var initX = 0; var initY = 0; var touchX = 0f; var touchY = 0f
        bubbleView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = bubbleParams.x; initY = bubbleParams.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    bubbleParams.x = initX + (event.rawX - touchX).toInt()
                    bubbleParams.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(bubbleView, bubbleParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(event.rawX - touchX) > 15 || abs(event.rawY - touchY) > 15
                    if (!moved) toggleAutoListen()
                    true
                }
                else -> false
            }
        }
        windowManager.addView(bubbleView, bubbleParams)

        // খবর বা উত্তর দেখানোর ভাসমান গ্লাস কার্ড (ট্যাপ করলে হাইড হবে)
        answerCard = TextView(this).apply {
            visibility = View.GONE
            textSize = 13.5f
            setTextColor(Color.parseColor("#F8FAFC"))
            setPadding(34, 24, 34, 24)
            maxWidth = (resources.displayMetrics.widthPixels * 0.85).toInt()
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E60B101B"))
                setStroke(2, Color.parseColor("#F6C453"))
                cornerRadius = 32f
            }
            setOnClickListener { visibility = View.GONE }
        }

        val cardParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 140
        }
        windowManager.addView(answerCard, cardParams)
    }

    private fun showAnswerPopup(text: String) {
        mainHandler.post {
            answerCard.text = "✦ $text\n(বন্ধ করতে ট্যাপ করুন)"
            answerCard.visibility = View.VISIBLE
        }
    }

    private fun toggleAutoListen() {
        isAutoModeActive = !isAutoModeActive
        if (isAutoModeActive) {
            speakOut("আমি শুনছি, বলুন।")
        } else {
            mainHandler.removeCallbacksAndMessages(null)
            isTtsSpeaking = false
            tts?.stop()
            speechRecognizer?.destroy()
            speechRecognizer = null
            answerCard.visibility = View.GONE
            setBubbleColor("#F6C453", "SIMI")
        }
    }

    private fun scheduleNextListenIfAuto() {
        if (!isAutoModeActive) {
            setBubbleColor("#F6C453", "SIMI")
            return
        }
        mainHandler.postDelayed({
            if (isAutoModeActive && !isTtsSpeaking) startListening()
        }, 420)
    }

    private fun setBubbleColor(bg: String, label: String) {
        mainHandler.post {
            bubbleView.text = label
            (bubbleView.background as? GradientDrawable)?.setColor(Color.parseColor(bg))
        }
    }

    private fun startListening() {
        if (!isAutoModeActive || isTtsSpeaking) return
        mainHandler.post {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            val lang = getSharedPreferences("simi_prefs", Context.MODE_PRIVATE).getString("lang", "bn-BD") ?: "bn-BD"

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            }

            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { setBubbleColor("#2DD4BF", "শুনছি") }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { setBubbleColor("#FB7185", "ভাবছি") }
                override fun onError(err: Int) {
                    if (err == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        isAutoModeActive = false
                        setBubbleColor("#F6C453", "SIMI")
                    } else if (isAutoModeActive && !isTtsSpeaking) {
                        mainHandler.postDelayed({ startListening() }, 550)
                    } else {
                        setBubbleColor("#F6C453", "SIMI")
                    }
                }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) processVoiceCommand(text) else scheduleNextListenIfAuto()
                }
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            speechRecognizer?.startListening(intent)
        }
    }

    private fun processVoiceCommand(userText: String) {
        val lower = userText.lowercase()
        if (lower.contains("সিমি বন্ধ হও") || lower.contains("তুমি চুপ করো") || lower.contains("stop listening")) {
            isAutoModeActive = false
            speakOut("ঠিক আছে, আমাকে চাইলে আবার ট্যাপ করবেন।")
            return
        }

        val prefs = getSharedPreferences("simi_prefs", Context.MODE_PRIVATE)
        val key = prefs.getString("gemini_key", "") ?: ""
        val model = prefs.getString("model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
        val acc = SimiAccessibilityService.instance
        val screenInfo = acc?.readInteractiveScreen() ?: "Accessibility Off"
        val installedApps = acc?.getInstalledAppsList() ?: ""

        if (key.isBlank()) {
            handleOfflineCommands(userText, acc, noKeyWarning = true)
            return
        }

        executor.execute {
            try {
                val sysPrompt = """
                    You are SIMI (সিমি), a smart female AI phone agent & assistant.
                    Installed apps on user's phone: [$installedApps]
                    Current screen UI: $screenInfo

                    Decide what to do:
                    1) If the user wants to control ANY phone app, open an app, click any [BTN:...], type into any [BOX:...], scroll, go back/home, control media/volume, search YouTube, or dial a call:
                       Return JSON with "actions" array. You can chain multiple steps using "delayMs".
                    2) If the user asks about TODAY'S NEWS, WEATHER, LIVE SCORES, CURRENT PRICES, or ANY factual/difficult question needing live web search or detailed Gemini knowledge:
                       Return ONLY action type "web_answer" with the search/question in "value", and keep "reply" empty "".
                    3) For casual chat/greetings, answer warmly and briefly in the user's language (Bangla/English/Arabic) with empty actions [].

                    Return ONLY valid JSON:
                    {
                      "reply": "string (brief friendly response)",
                      "actions": [
                        {
                          "type": "open_app | youtube_search | click_text | play_first_video | type_text | type_and_click | open_url | dial_call | media_control | scroll | global | web_answer",
                          "value": "string",
                          "target": "optional button text for type_and_click (e.g. Send|Post|Search)",
                          "delayMs": 0
                        }
                      ]
                    }
                """.trimIndent()

                chatHistory.add(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userText))))
                if (chatHistory.size > 6) chatHistory.removeAt(0)

                val bodyJson = JSONObject().apply {
                    put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
                    put("contents", JSONArray(chatHistory))
                    put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
                }

                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 12000
                    readTimeout = 15000
                    doOutput = true
                    outputStream.write(bodyJson.toString().toByteArray())
                }

                if (conn.responseCode >= 400) {
                    mainHandler.post { handleOfflineCommands(userText, acc, apiError = "HTTP ${conn.responseCode}") }
                    return@execute
                }

                val resp = conn.inputStream.bufferedReader().readText()
                val rawOut = JSONObject(resp)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                    .getString("text")

                val cmdJson = JSONObject(rawOut)
                val reply = cmdJson.optString("reply", "")
                val actions = cmdJson.optJSONArray("actions") ?: JSONArray()

                // যদি লাইভ নিউজ বা কঠিন প্রশ্ন হয় -> Google Search Grounding চালাবে!
                for (i in 0 until actions.length()) {
                    val act = actions.getJSONObject(i)
                    if (act.optString("type") == "web_answer") {
                        val query = act.optString("value", userText)
                        runLiveGroundedAnswer(userText, query, key, model)
                        return@execute
                    }
                }

                chatHistory.add(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", rawOut))))

                mainHandler.post {
                    for (i in 0 until actions.length()) {
                        val act = actions.getJSONObject(i)
                        val type = act.optString("type", "")
                        val value = act.optString("value", "")
                        val target = act.optString("target", "Send|Post|Search|পাঠান|পোস্ট")
                        val delay = act.optLong("delayMs", i * 800L)
                        mainHandler.postDelayed({ executeAction(type, value, target, acc) }, delay)
                    }
                    if (reply.isNotBlank()) {
                        showAnswerPopup(reply)
                        speakOut(reply)
                    } else {
                        scheduleNextListenIfAuto()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post { handleOfflineCommands(userText, acc, apiError = e.message) }
            }
        }
    }

    // লাইভ খবর, তথ্য ও যেকোনো প্রশ্নের জন্য Google Search Grounding সহ Gemini কল
    private fun runLiveGroundedAnswer(userText: String, query: String, key: String, model: String) {
        try {
            setBubbleColor("#A855F7", "খুঁজছি")
            val sysPrompt = "You are SIMI (সিমি), a smart, accurate female AI assistant. Answer the user's question accurately using live Google Search when needed. Reply clearly and concisely (2-4 sentences) in the user's language (Bangla, English, or Arabic). Do NOT use markdown stars or formatting."
            val bodyJson = JSONObject().apply {
                put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
                put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "$userText (Query: $query)")))))
                put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            }

            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 15000
                readTimeout = 20000
                doOutput = true
                outputStream.write(bodyJson.toString().toByteArray())
            }

            if (conn.responseCode >= 400) {
                mainHandler.post { speakOut("লাইভ তথ্য আনতে সমস্যা হয়েছে, আপনার এপিআই কী বা ইন্টারনেট দেখুন।") }
                return
            }

            val resp = conn.inputStream.bufferedReader().readText()
            val parts = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")

            val fullText = StringBuilder()
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.has("text")) fullText.append(p.getString("text"))
            }

            val answer = fullText.toString().replace("*", "").trim().ifEmpty { "দুঃখিত, এই তথ্যটি এখন পাওয়া যায়নি।" }
            chatHistory.add(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", answer))))

            mainHandler.post {
                showAnswerPopup(answer)
                speakOut(answer)
            }
        } catch (e: Exception) {
            mainHandler.post { speakOut("উত্তর আনতে সমস্যা হয়েছে, দয়া করে ইন্টারনেট সংযোগ দেখুন।") }
        }
    }

    private fun handleOfflineCommands(text: String, acc: SimiAccessibilityService?, noKeyWarning: Boolean = false, apiError: String? = null) {
        val t = text.lowercase()
        when {
            t.contains("নিচে") || t.contains("scroll down") -> { acc?.scrollScreen("down"); speakOut("নিচে স্ক্রল করছি।") }
            t.contains("উপরে") || t.contains("scroll up") -> { acc?.scrollScreen("up"); speakOut("উপরে স্ক্রল করছি।") }
            t.contains("ভলিউম বাড়াও") || t.contains("আওয়াজ বাড়াও") || t.contains("volume up") -> { acc?.controlMedia("volume_up"); speakOut("সাউন্ড বাড়াচ্ছি।") }
            t.contains("ভলিউম কমাও") || t.contains("আওয়াজ কমাও") || t.contains("volume down") -> { acc?.controlMedia("volume_down"); speakOut("সাউন্ড কমাচ্ছি।") }
            t.contains("বন্ধ") || t.contains("থামাও") || t.contains("pause") || t.contains("stop") -> { acc?.controlMedia("pause"); speakOut("বন্ধ করেছি।") }
            t.contains("চেঞ্জ") || t.contains("পরের") || t.contains("next") -> { acc?.controlMedia("next"); speakOut("পরেরটি চালাচ্ছি।") }
            t.contains("ব্যাক") || t.contains("পেছনে") || t.contains("back") -> { acc?.doGlobal("back"); speakOut("পেছনে যাচ্ছি।") }
            t.contains("হোম") || t.contains("home") -> { acc?.doGlobal("home"); speakOut("হোম স্ক্রিনে যাচ্ছি।") }
            t.contains("নোটিফিকেশন") || t.contains("notification") -> { acc?.doGlobal("notifications"); speakOut("নোটিফিকেশন খুলছি।") }
            t.contains("খোলো") || t.contains("খুলো") || t.contains("ওপেন") || t.contains("open") -> {
                val ok = acc?.openApp(text) ?: false
                speakOut(if (ok) "অ্যাপটি খুলছি।" else "এই নামের অ্যাপটি খুঁজে পাইনি।")
            }
            noKeyWarning -> speakOut("খবর ও যেকোনো প্রশ্নের সঠিক উত্তর পেতে অ্যাপে গিয়ে আপনার ফ্রি Gemini API Key সেভ করুন।")
            apiError != null -> speakOut("এপিআই কী বা ইন্টারনেটে সমস্যা হচ্ছে, দয়া করে সেটিংস দেখুন।")
            else -> scheduleNextListenIfAuto()
        }
    }

    private fun executeAction(type: String, value: String, target: String, acc: SimiAccessibilityService?) {
        when (type) {
            "open_app" -> acc?.openApp(value)
            "youtube_search" -> acc?.searchInYouTube(value)
            "click_text" -> acc?.clickByText(value)
            "play_first_video" -> acc?.clickByText("PLAY_FIRST_VIDEO")
            "type_text" -> acc?.typeText(value, true)
            "type_and_click" -> acc?.typeAndClickButton(value, target)
            "open_url" -> acc?.openUrl(value)
            "dial_call" -> acc?.dialPhone(value)
            "media_control" -> acc?.controlMedia(value)
            "scroll" -> acc?.scrollScreen(value)
            "global" -> acc?.doGlobal(value)
        }
    }

    private fun speakOut(msg: String) {
        val clean = msg.trim()
        if (clean.isEmpty()) { scheduleNextListenIfAuto(); return }
        val lang = when {
            Regex("[\\u0600-\\u06FF]").containsMatchIn(clean) -> "ar-SA"
            Regex("[\\u0980-\\u09FF]").containsMatchIn(clean) -> "bn-BD"
            else -> "en-US"
        }
        applyFemaleVoice(lang)
        val params = Bundle().apply { putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "simi_utt") }
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, params, "simi_utt")
    }

    private fun createNotifChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("simi_channel", "SIMI Agent", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        isAutoModeActive = false
        mainHandler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        tts?.shutdown()
        try { if (::bubbleView.isInitialized) windowManager.removeView(bubbleView) } catch (_: Exception) {}
        try { if (::answerCard.isInitialized) windowManager.removeView(answerCard) } catch (_: Exception) {}
        super.onDestroy()
    }
}
