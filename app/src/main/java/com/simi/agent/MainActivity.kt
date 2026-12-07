package com.simi.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.*
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var statusText: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var langSpinner: Spinner
    private lateinit var modelSpinner: Spinner
    private var testTts: TextToSpeech? = null
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("simi_prefs", Context.MODE_PRIVATE)
        testTts = TextToSpeech(this, this)

        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#07080C"))
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(46, 65, 46, 60)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "✦ SIMI TURBO AI"
            textSize = 23f
            setTextColor(Color.parseColor("#F6C453"))
            setPadding(0, 0, 0, 10)
        }

        statusText = TextView(this).apply {
            textSize = 13.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 24)
            gravity = Gravity.CENTER
        }

        apiKeyInput = EditText(this).apply {
            hint = "Gemini API Key (AQ... বা AIza...)"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setText(prefs.getString("gemini_key", ""))
            background = makeCardBg("#10131B", "#F6C453")
            setPadding(34, 28, 34, 28)
        }

        val langs = arrayOf("bn-BD (বাংলা)", "en-US (English)", "ar-SA (العربية)")
        langSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, langs)
            val savedLang = prefs.getString("lang", "bn-BD") ?: "bn-BD"
            setSelection(if (savedLang.startsWith("en")) 1 else if (savedLang.startsWith("ar")) 2 else 0)
            setPadding(14, 16, 14, 16)
        }

        val models = arrayOf("gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-4-hydrogen", "gemini-3.8-flash")
        modelSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, models)
            val savedModel = prefs.getString("model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
            val idx = models.indexOf(savedModel)
            setSelection(if (idx >= 0) idx else 0)
            setPadding(14, 16, 14, 16)
        }

        val saveBtn = makeBtn("💾 API Key, ভাষা ও মডেল সেভ করুন", "#1E293B", "#F8FAFC") {
            val code = when (langSpinner.selectedItemPosition) {
                1 -> "en-US"
                2 -> "ar-SA"
                else -> "bn-BD"
            }
            val cleanKey = apiKeyInput.text.toString().replace(Regex("\\s+"), "")
            apiKeyInput.setText(cleanKey)
            prefs.edit()
                .putString("gemini_key", cleanKey)
                .putString("lang", code)
                .putString("model", models[modelSpinner.selectedItemPosition])
                .apply()
            Toast.makeText(this, "সেভ হয়েছে!", Toast.LENGTH_SHORT).show()
        }

        val testApiBtn = makeBtn("🧪 API Key ঠিক আছে কি না টেস্ট করুন", "#0F172A", "#38BDF8") {
            val cleanKey = apiKeyInput.text.toString().replace(Regex("\\s+"), "")
            val mdl = models[modelSpinner.selectedItemPosition]
            if (cleanKey.isBlank()) {
                Toast.makeText(this, "আগে বক্সে API Key বসান!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            prefs.edit().putString("gemini_key", cleanKey).putString("model", mdl).apply()
            statusText.text = "API টেস্ট হচ্ছে..."
            executor.execute {
                try {
                    val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Hi")))))
                    val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$mdl:generateContent").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("x-goog-api-key", cleanKey)
                        connectTimeout = 10000
                        readTimeout = 10000
                        doOutput = true
                        outputStream.write(body.toString().toByteArray())
                    }
                    val code = conn.responseCode
                    val msg = if (code == 200) "✅ দারুণ! আপনার API Key ও $mdl ১০০% কাজ করছে!"
                              else "❌ ত্রুটি ($code): " + (conn.errorStream?.bufferedReader()?.readText()?.take(130) ?: "Error")
                    runOnUiThread {
                        statusText.text = msg
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    runOnUiThread { statusText.text = "❌ নেটওয়ার্ক সমস্যা: ${e.message}" }
                }
            }
        }

        val testVoiceBtn = makeBtn("🔊 বাংলা মেয়েলি কণ্ঠ টেস্ট করুন", "#111827", "#F6C453") {
            applyFemaleBanglaVoice()
            testTts?.speak("হ্যালো! আমি সিমি। এখন আমি সাথে সাথেই আপনার সব প্রশ্নের উত্তর ও ফোনের কাজ করে দেব।", TextToSpeech.QUEUE_FLUSH, null, "test")
        }

        val micPermBtn = makeBtn("১. মাইক্রোফোন অনুমতি দিন", "#101827", "#2DD4BF") {
            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), 101)
        }

        val overlayPermBtn = makeBtn("২. স্ক্রিনের উপর ভাসার অনুমতি দিন", "#101827", "#2DD4BF") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                Toast.makeText(this, "Overlay চালু আছে!", Toast.LENGTH_SHORT).show()
            }
        }

        val accPermBtn = makeBtn("৩. SIMI Screen Control অন করুন", "#101827", "#FB7185") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        val startBtn = makeBtn("🚀 SIMI ফাস্ট ভয়েস বাবল চালু করুন", "#F6C453", "#07080C") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "আগে মাইক্রোফোন অনুমতি দিন!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "আগে Overlay অনুমতি দিন!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            val intent = Intent(this, SimiFloatingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            Toast.makeText(this, "SIMI চালু হয়েছে! বাবলে ট্যাপ করে কথা বলুন।", Toast.LENGTH_LONG).show()
            moveTaskToBack(true)
        }

        val stopBtn = makeBtn("⏹ SIMI বাবল বন্ধ করুন", "#1E1B24", "#FB7185") {
            stopService(Intent(this, SimiFloatingService::class.java))
        }

        listOf(title, statusText, apiKeyInput, langSpinner, modelSpinner, saveBtn, testApiBtn, testVoiceBtn, micPermBtn, overlayPermBtn, accPermBtn, startBtn, stopBtn).forEach {
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 11, 0, 11)
            layout.addView(it, lp)
        }

        root.addView(layout)
        setContentView(root)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) applyFemaleBanglaVoice()
    }

    private fun applyFemaleBanglaVoice() {
        testTts?.language = Locale.forLanguageTag("bn-BD")
        val voices = testTts?.voices?.filter { it.locale.language == "bn" } ?: emptyList()
        val female = voices.firstOrNull { v ->
            val n = v.name.lowercase()
            (n.contains("female") || n.contains("ban") || n.contains("bnf") || n.contains("sfg") || n.contains("tpf")) && !n.contains("-male")
        } ?: voices.firstOrNull { v ->
            val n = v.name.lowercase()
            !n.contains("male") && !n.contains("bdb") && !n.contains("bng")
        } ?: voices.firstOrNull()
        if (female != null) testTts?.voice = female
        testTts?.setPitch(1.14f)
        testTts?.setSpeechRate(1.06f)
    }

    override fun onResume() {
        super.onResume()
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val overlay = Settings.canDrawOverlays(this)
        val acc = SimiAccessibilityService.instance != null
        statusText.text = "Mic: ${if (mic) "✅" else "❌"}  |  Overlay: ${if (overlay) "✅" else "❌"}  |  Control: ${if (acc) "✅" else "❌"}"
    }

    override fun onDestroy() {
        testTts?.shutdown()
        super.onDestroy()
    }

    private fun makeBtn(label: String, bgHex: String, txtHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.parseColor(txtHex))
            textSize = 14f
            isAllCaps = false
            background = makeCardBg(bgHex, "#334155")
            setPadding(24, 24, 24, 24)
            setOnClickListener { onClick() }
        }
    }

    private fun makeCardBg(fillHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            setStroke(2, Color.parseColor(strokeHex))
            cornerRadius = 26f
        }
    }
}
