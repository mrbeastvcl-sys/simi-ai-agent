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
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var isAutoModeActive = false
    private var isTtsSpeaking = false
    private var isProcessingCommand = false
    private var lastPartialText = ""
    private val chatHistory = mutableListOf<JSONObject>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotifChannel()
        val notif = Notification.Builder(this, "simi_channel")
            .setContentTitle("SIMI Turbo AI প্রস্তুত")
            .setContentText("বাবলে ট্যাপ করলে দ্রুত শুনবে ও কাজ করবে")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notif)
        }

        tts = TextToSpeech(this, this)
        setupFloatingBubble()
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
                    scheduleNextListenIfAuto(150L)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    isTtsSpeaking = false
                    scheduleNextListenIfAuto(150L)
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
        tts?.setSpeechRate(1.06f)
    }

    private fun setupFloatingBubble() {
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
            width = 142
            height = 142
        }

        val params = WindowManager.LayoutParams(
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
                    initX = params.x; initY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (event.rawX - touchX).toInt()
                    params.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(bubbleView, params)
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
        windowManager.addView(bubbleView, params)
    }

    private fun toggleAutoListen() {
        isAutoModeActive = !isAutoModeActive
        if (isAutoModeActive) {
            isTtsSpeaking = false
            isProcessingCommand = false
            startListening()
        } else {
            mainHandler.removeCallbacksAndMessages(null)
            isTtsSpeaking = false
            isProcessingCommand = false
            tts?.stop()
            speechRecognizer?.destroy()
            speechRecognizer = null
            setBubbleColor("#F6C453", "SIMI")
        }
    }

    private fun scheduleNextListenIfAuto(delayMs: Long = 180L) {
        if (!isAutoModeActive) {
            setBubbleColor("#F6C453", "SIMI")
            return
        }
        mainHandler.postDelayed({
            if (isAutoModeActive && !isTtsSpeaking && !isProcessingCommand) startListening()
        }, delayMs)
    }

    private fun setBubbleColor(bg: String, label: String) {
        mainHandler.post {
            bubbleView.text = label
            (bubbleView.background as? GradientDrawable)?.setColor(Color.parseColor(bg))
        }
    }

    private fun ensureRecognizer(): SpeechRecognizer {
        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) {
                    lastPartialText = ""
                    setBubbleColor("#2DD4BF", "শুনছি")
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { setBubbleColor("#FB7185", "...") }

                override fun onPartialResults(partial: Bundle?) {
                    val txt = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!txt.isNullOrBlank()) lastPartialText = txt.trim()
                }

                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                    val finalCmd = if (!text.isNullOrBlank()) text else lastPartialText
                    lastPartialText = ""
                    if (finalCmd.isNotBlank()) {
                        processVoiceCommand(finalCmd)
                    } else {
                        scheduleNextListenIfAuto(180L)
                    }
                }

                override fun onError(err: Int) {
                    if (err == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        isAutoModeActive = false
                        setBubbleColor("#F6C453", "SIMI")
                        return
                    }
                    // যদি সামান্য কথা ধরে ফেলে তারপর টাইমআউট হয়, তবুও কাজ করবে!
                    if ((err == SpeechRecognizer.ERROR_NO_MATCH || err == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) && lastPartialText.length >= 2) {
                        val fallbackCmd = lastPartialText
                        lastPartialText = ""
                        processVoiceCommand(fallbackCmd)
                        return
                    }
                    if (err == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || err == SpeechRecognizer.ERROR_CLIENT) {
                        speechRecognizer?.destroy()
                        speechRecognizer = null
                    }
                    if (isAutoModeActive && !isTtsSpeaking && !isProcessingCommand) {
                        scheduleNextListenIfAuto(220L)
                    } else if (!isAutoModeActive) {
                        setBubbleColor("#F6C453", "SIMI")
                    }
                }
                override fun onEvent(t: Int, p: Bundle?) {}
            })
        }
        return speechRecognizer!!
    }

    private fun startListening() {
        if (!isAutoModeActive || isTtsSpeaking || isProcessingCommand) return
        mainHandler.post {
            try {
                val rec = ensureRecognizer()
                val lang = getSharedPreferences("simi_prefs", Context.MODE_PRIVATE).getString("lang", "bn-BD") ?: "bn-BD"
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    // কথা শেষ করার সাথে সাথেই দ্রুত রেসপন্স পাওয়ার জন্য টাইমআউট কমানো
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 650L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 500L)
                }
                rec.startListening(intent)
            } catch (e: Exception) {
                speechRecognizer?.destroy()
                speechRecognizer = null
                scheduleNextListenIfAuto(300L)
            }
        }
    }

    private fun processVoiceCommand(userText: String) {
        isProcessingCommand = true
        val lower = userText.lowercase()
        if (lower.contains("সিমি বন্ধ হও") || lower.contains("তুমি চুপ করো") || lower.contains("stop listening")) {
            isAutoModeActive = false
            isProcessingCommand = false
            speakOut("ঠিক আছে, বিদায়।")
            return
        }

        val acc = SimiAccessibilityService.instance

        // ১) তাৎক্ষণিক ফাস্ট-পাথ কমান্ড (ইন্টারনেট ছাড়াই ০.০৩ সেকেন্ডে কাজ করবে!)
        if (tryFastLocalAction(userText, acc)) {
            isProcessingCommand = false
            return
        }

        val prefs = getSharedPreferences("simi_prefs", Context.MODE_PRIVATE)
        val key = (prefs.getString("gemini_key", "") ?: "").replace(Regex("\\s+"), "")
        val model = prefs.getString("model", "gemini-3.8-flash") ?: "gemini-3.8-flash"

        if (key.isBlank()) {
            isProcessingCommand = false
            speakOut("অ্যাপের ভেতর গিয়ে আপনার জেমিনি এপিআই কী সেভ করুন।")
            return
        }

        // ২) প্রশ্ন নাকি অ্যাপ কন্ট্রোল—তা দ্রুত আলাদা করা
        val isInfoQuestion = Regex("(কী|কিভাবে|কীভাবে|কে |কেন|কত|কখন|কোথায়|খবর|নিউজ|আবহাওয়া|খেলা|স্কোর|রেট|দাম|ব্যাখ্যা|ইতিহাস|what|who|why|how|when|where|news|weather|score|price|tell me|\\?)").containsMatchIn(lower)

        if (isInfoQuestion) {
            executor.execute {
                runLiveGroundedAnswer(userText, key, model)
            }
            return
        }

        val screenInfo = acc?.readInteractiveScreen() ?: "No screen"
        val installedApps = acc?.getInstalledAppsList() ?: ""

        executor.execute {
            try {
                val sysPrompt = """
                    You are SIMI (সিমি), a super-fast female Android phone agent.
                    Installed apps: [$installedApps]
                    Current screen: $screenInfo
                    Reply very briefly (3-6 words) in the user's language and return ONLY JSON:
                    {
                      "reply": "string",
                      "actions": [
                        {
                          "type": "open_app | youtube_search | click_text | play_first_video | type_text | type_and_click | open_url | dial_call | media_control | scroll | global | web_answer",
                          "value": "string",
                          "target": "optional button text",
                          "delayMs": 0
                        }
                      ]
                    }
                """.trimIndent()

                val tempHistory = chatHistory.toMutableList()
                val userMsgObj = JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userText)))
                tempHistory.add(userMsgObj)

                val rawOut = callGeminiWithFallback(key, model, sysPrompt, tempHistory, useJson = true, useSearch = false)
                val cmdJson = JSONObject(rawOut)
                val reply = cmdJson.optString("reply", "")
                val actions = cmdJson.optJSONArray("actions") ?: JSONArray()

                for (i in 0 until actions.length()) {
                    if (actions.getJSONObject(i).optString("type") == "web_answer") {
                        runLiveGroundedAnswer(userText, key, model)
                        return@execute
                    }
                }

                // সফল হলেই কেবল চ্যাট হিস্টোরিতে যোগ হবে
                chatHistory.add(userMsgObj)
                chatHistory.add(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", rawOut))))
                while (chatHistory.size > 6) chatHistory.removeAt(0)

                mainHandler.post {
                    isProcessingCommand = false
                    for (i in 0 until actions.length()) {
                        val act = actions.getJSONObject(i)
                        val delay = act.optLong("delayMs", i * 700L)
                        mainHandler.postDelayed({
                            executeAction(
                                act.optString("type", ""),
                                act.optString("value", ""),
                                act.optString("target", "Send|Post|Search|পাঠান|পোস্ট"),
                                acc
                            )
                        }, delay)
                    }
                    if (reply.isNotBlank()) speakOut(reply) else scheduleNextListenIfAuto(180L)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    isProcessingCommand = false
                    val msg = e.message ?: ""
                    if (msg.contains("400") || msg.contains("403") || msg.contains("API_KEY")) {
                        speakOut("এপিআই কী সঠিক নয়, অ্যাপে গিয়ে টেস্ট বাটন চাপুন।")
                    } else if (msg.contains("429")) {
                        speakOut("এপিআই লিমিট শেষ, একটু পর চেষ্টা করুন।")
                    } else {
                        speakOut("নেটওয়ার্ক ধীর, আবার বলুন।")
                    }
                }
            }
        }
    }

    private fun runLiveGroundedAnswer(userText: String, key: String, model: String) {
        try {
            setBubbleColor("#A855F7", "খুঁজছি")
            val sysPrompt = "You are SIMI (সিমি), a smart female AI voice assistant. Answer accurately using Google Search if needed. Reply concisely in 1-3 short spoken sentences in the user's language (Bangla, English, or Arabic). Plain text only, no symbols."
            val tempHistory = chatHistory.toMutableList()
            val userMsgObj = JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userText)))
            tempHistory.add(userMsgObj)

            val answer = callGeminiWithFallback(key, model, sysPrompt, tempHistory, useJson = false, useSearch = true)
                .replace("*", "").replace("#", "").trim()

            chatHistory.add(userMsgObj)
            chatHistory.add(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", answer))))
            while (chatHistory.size > 6) chatHistory.removeAt(0)

            mainHandler.post {
                isProcessingCommand = false
                speakOut(answer.ifEmpty { "দুঃখিত, উত্তরটি খুঁজে পাইনি।" })
            }
        } catch (e: Exception) {
            mainHandler.post {
                isProcessingCommand = false
                val msg = e.message ?: ""
                if (msg.contains("400") || msg.contains("403")) {
                    speakOut("আপনার এপিআই কী ভুল আছে, অ্যাপে গিয়ে টেস্ট করুন।")
                } else {
                    speakOut("উত্তর আনতে পারিনি, ইন্টারনেট দেখুন।")
                }
            }
        }
    }

    // thought:true অংশ বাদ দিয়ে এবং দরকার হলে ব্যাকআপ মডেলে অটো-সুইচ করে উত্তর আনা
    private fun callGeminiWithFallback(
        key: String,
        preferredModel: String,
        sysPrompt: String,
        contentsList: List<JSONObject>,
        useJson: Boolean,
        useSearch: Boolean
    ): String {
        val candidates = listOf(preferredModel, "gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite").distinct()
        var lastErr = "Unknown error"

        for (mdl in candidates) {
            try {
                val bodyJson = JSONObject().apply {
                    put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
                    put("contents", JSONArray(contentsList))
                    val genCfg = JSONObject()
                    if (useJson) genCfg.put("responseMimeType", "application/json")
                    genCfg.put("thinkingConfig", JSONObject().put("thinkingLevel", "MINIMAL"))
                    put("generationConfig", genCfg)
                    if (useSearch) put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
                }

                val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$mdl:generateContent?key=$key").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 10000
                    readTimeout = 15000
                    doOutput = true
                    outputStream.write(bodyJson.toString().toByteArray())
                }

                val code = conn.responseCode
                if (code >= 400) {
                    val err = conn.errorStream?.bufferedReader()?.readText() ?: ""
                    lastErr = "HTTP $code: $err"
                    if (code == 400 && err.contains("API_KEY_INVALID", true)) throw RuntimeException(lastErr)
                    if (code == 403) throw RuntimeException(lastErr)
                    continue // 404 বা অন্য মডেল সমস্যা হলে পরের মডেলে চেষ্টা করবে
                }

                val resp = conn.inputStream.bufferedReader().readText()
                val parts = JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts")

                val sb = StringBuilder()
                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    if (!p.optBoolean("thought", false) && p.has("text")) {
                        sb.append(p.getString("text"))
                    }
                }
                val result = sb.toString().trim()
                if (result.isNotEmpty()) return result
            } catch (e: Exception) {
                lastErr = e.message ?: "Error"
                if (lastErr.contains("API_KEY_INVALID", true) || lastErr.contains("403")) throw e
            }
        }
        throw RuntimeException(lastErr)
    }

    // প্রশ্ন না হলে সরাসরি ফোনে তাৎক্ষণিক কাজ করে ফেলা (<0.03 সেকেন্ডে)
    private fun tryFastLocalAction(text: String, acc: SimiAccessibilityService?): Boolean {
        val t = text.lowercase().trim()
        val isQuestion = Regex("(কী|কিভাবে|কীভাবে|কে |কেন|কত|কখন|কোথায়|খবর|নিউজ|what|who|why|how|when|where|news|\\?)").containsMatchIn(t)
        if (isQuestion) return false

        return when {
            t.contains("নিচে") || t.contains("scroll down") -> { acc?.scrollScreen("down"); speakOut("হয়েছে"); true }
            t.contains("উপরে") || t.contains("scroll up") -> { acc?.scrollScreen("up"); speakOut("হয়েছে"); true }
            t.contains("ভলিউম বাড়াও") || t.contains("আওয়াজ বাড়াও") || t.contains("volume up") -> { acc?.controlMedia("volume_up"); speakOut("বাড়াচ্ছি"); true }
            t.contains("ভলিউম কমাও") || t.contains("আওয়াজ কমাও") || t.contains("volume down") -> { acc?.controlMedia("volume_down"); speakOut("কমাচ্ছি"); true }
            t.contains("বন্ধ করো") || t.contains("থামাও") || t.contains("pause") || t.contains("stop") -> { acc?.controlMedia("pause"); speakOut("বন্ধ করেছি"); true }
            t.contains("চেঞ্জ করো") || t.contains("পরের গান") || t.contains("next") -> { acc?.controlMedia("next"); speakOut("পরেরটা দিচ্ছি"); true }
            t.contains("প্রথম ভিডিও") || t.contains("গানটা চালাও") || t == "চালু করো" -> {
                if (acc?.clickByText("PLAY_FIRST_VIDEO") == false) acc.controlMedia("play")
                speakOut("চালাচ্ছি"); true
            }
            t.contains("ব্যাক করো") || t == "ব্যাক" || t == "back" -> { acc?.doGlobal("back"); speakOut("হয়েছে"); true }
            t.contains("হোম স্ক্রিন") || t == "হোম" || t == "home" -> { acc?.doGlobal("home"); speakOut("হোমে যাচ্ছি"); true }
            t.contains("নোটিফিকেশন") -> { acc?.doGlobal("notifications"); speakOut("খুলছি"); true }
            Regex("^(open|খোলো|খুলো)\\b|\\b(খোলো|খুলো|ওপেন করো)$").containsMatchIn(t) -> {
                val ok = acc?.openApp(text) ?: false
                if (ok) { speakOut("খুলছি"); true } else false
            }
            else -> false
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
        if (clean.isEmpty()) { scheduleNextListenIfAuto(150L); return }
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
        super.onDestroy()
    }
}
