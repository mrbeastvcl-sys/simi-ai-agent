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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotifChannel()
        val notif = Notification.Builder(this, "simi_channel")
            .setContentTitle("SIMI AI চালু আছে")
            .setContentText("ভাসমান বাবলে ট্যাপ করে কথা বলুন")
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
            tts?.language = Locale.forLanguageTag(lang)
        }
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
                setStroke(4, Color.parseColor("#2DD4BF"))
            }
            width = 145
            height = 145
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
                    if (!moved) startListening()
                    true
                }
                else -> false
            }
        }

        windowManager.addView(bubbleView, params)
    }

    private fun setBubbleColor(bg: String, label: String) {
        mainHandler.post {
            bubbleView.text = label
            (bubbleView.background as? GradientDrawable)?.setColor(Color.parseColor(bg))
        }
    }

    private fun startListening() {
        mainHandler.post {
            tts?.stop()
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
                override fun onEndOfSpeech() { setBubbleColor("#FB7185", "...") }
                override fun onError(err: Int) { setBubbleColor("#F6C453", "SIMI") }
                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!text.isNullOrBlank()) processVoiceCommand(text)
                    else setBubbleColor("#F6C453", "SIMI")
                }
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            speechRecognizer?.startListening(intent)
        }
    }

    private fun processVoiceCommand(userText: String) {
        val prefs = getSharedPreferences("simi_prefs", Context.MODE_PRIVATE)
        val key = prefs.getString("gemini_key", "") ?: ""
        val acc = SimiAccessibilityService.instance
        val screenInfo = acc?.readScreenSummary() ?: "Accessibility Off"

        if (key.isBlank()) {
            handleOfflineFallback(userText, acc)
            return
        }

        executor.execute {
            try {
                val sysPrompt = """
                    You are SIMI, an Android voice agent controlling the user's phone.
                    Current screen items: $screenInfo
                    Reply briefly in the user's language (Bangla/English/Arabic) and return ONLY JSON:
                    {
                      "reply": "string",
                      "action": "none | open_app | youtube_search | click_text | play_first_video | type_text | media_control | scroll | global",
                      "payload": "string (app name, song name, button text, media: pause/play/next/previous, scroll: down/up, global: back/home)"
                    }
                """.trimIndent()

                val bodyJson = JSONObject().apply {
                    put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysPrompt))))
                    put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userText)))))
                    put("generationConfig", JSONObject().put("responseMimeType", "application/json"))
                }

                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent?key=$key")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    outputStream.write(bodyJson.toString().toByteArray())
                }

                val resp = conn.inputStream.bufferedReader().readText()
                val rawOut = JSONObject(resp)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                    .getString("text")

                val cmdJson = JSONObject(rawOut)
                val reply = cmdJson.optString("reply", "ঠিক আছে")
                val action = cmdJson.optString("action", "none")
                val payload = cmdJson.optString("payload", "")

                mainHandler.post {
                    executeOnPhone(action, payload, acc)
                    speakOut(reply)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    handleOfflineFallback(userText, acc)
                }
            }
        }
    }

    private fun handleOfflineFallback(text: String, acc: SimiAccessibilityService?) {
        val t = text.lowercase()
        when {
            t.contains("বন্ধ") || t.contains("থামাও") || t.contains("pause") || t.contains("stop") -> {
                acc?.controlMedia("pause"); speakOut("বন্ধ করেছি।")
            }
            t.contains("চেঞ্জ") || t.contains("পরের") || t.contains("next") -> {
                acc?.controlMedia("next"); speakOut("পরের গান দিচ্ছি।")
            }
            t.contains("চালু") || t.contains("চালাও") || t.contains("play") -> {
                if (acc?.clickByText("PLAY_FIRST_VIDEO") == false) acc?.controlMedia("play")
                speakOut("চালু করছি।")
            }
            t.contains("সার্চ") || t.contains("search") -> {
                val q = text.replace(Regex("সার্চ|দাও|করো|search", RegexOption.IGNORE_CASE), "").trim()
                if (q.length > 2) acc?.searchInYouTube(q) else acc?.clickByText("Search")
                speakOut("সার্চ করছি।")
            }
            t.contains("ইউটিউব") || t.contains("youtube") -> {
                acc?.openApp("youtube"); speakOut("YouTube খুলছি।")
            }
            t.contains("ব্যাক") || t.contains("back") -> {
                acc?.doGlobal("back"); speakOut("পেছনে যাচ্ছি।")
            }
            else -> speakOut("বুঝতে পেরেছি: $text")
        }
    }

    private fun executeOnPhone(action: String, payload: String, acc: SimiAccessibilityService?) {
        when (action) {
            "open_app" -> acc?.openApp(payload)
            "youtube_search" -> acc?.searchInYouTube(payload)
            "click_text" -> acc?.clickByText(payload)
            "play_first_video" -> acc?.clickByText("PLAY_FIRST_VIDEO")
            "type_text" -> acc?.typeText(payload, true)
            "media_control" -> acc?.controlMedia(payload)
            "scroll" -> acc?.scrollScreen(payload)
            "global" -> acc?.doGlobal(payload)
        }
    }

    private fun speakOut(msg: String) {
        setBubbleColor("#F6C453", "SIMI")
        tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "simi_tts")
    }

    private fun createNotifChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel("simi_channel", "SIMI Agent", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        speechRecognizer?.destroy()
        tts?.shutdown()
        if (::bubbleView.isInitialized) windowManager.removeView(bubbleView)
        super.onDestroy()
    }
}
