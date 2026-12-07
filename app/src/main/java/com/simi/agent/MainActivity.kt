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
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var langSpinner: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("simi_prefs", Context.MODE_PRIVATE)

        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#07080C"))
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 80, 48, 60)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "✦ SIMI AI AGENT"
            textSize = 26f
            setTextColor(Color.parseColor("#F6C453"))
            setPadding(0, 0, 0, 12)
        }

        statusText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, 36)
            gravity = Gravity.CENTER
        }

        apiKeyInput = EditText(this).apply {
            hint = "Gemini API Key (AIzaSy...)"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            setText(prefs.getString("gemini_key", ""))
            background = makeCardBg("#10131B", "#F6C453")
            setPadding(36, 30, 36, 30)
        }

        val langs = arrayOf("bn-BD (বাংলা)", "en-US (English)", "ar-SA (العربية)")
        langSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, langs)
            val savedLang = prefs.getString("lang", "bn-BD") ?: "bn-BD"
            setSelection(if (savedLang.startsWith("en")) 1 else if (savedLang.startsWith("ar")) 2 else 0)
            setPadding(16, 20, 16, 20)
        }

        val saveBtn = makeBtn("💾 API Key ও ভাষা সেভ করুন", "#1E293B", "#F8FAFC") {
            val code = when (langSpinner.selectedItemPosition) {
                1 -> "en-US"
                2 -> "ar-SA"
                else -> "bn-BD"
            }
            prefs.edit()
                .putString("gemini_key", apiKeyInput.text.toString().trim())
                .putString("lang", code)
                .apply()
            Toast.makeText(this, "সেভ হয়েছে!", Toast.LENGTH_SHORT).show()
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
                Toast.makeText(this, "Overlay ইতিমধ্যেই চালু আছে!", Toast.LENGTH_SHORT).show()
            }
        }

        val accPermBtn = makeBtn("৩. SIMI Screen Control অন করুন", "#101827", "#FB7185") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "লিস্ট থেকে 'SIMI Screen Control' অন করুন", Toast.LENGTH_LONG).show()
        }

        val startBtn = makeBtn("🚀 SIMI ভাসমান বাবল চালু করুন", "#F6C453", "#07080C") {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "আগে ১ নম্বর মাইক্রোফোন অনুমতি দিন!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "আগে ২ নম্বর Overlay অনুমতি দিন!", Toast.LENGTH_SHORT).show()
                return@makeBtn
            }
            val intent = Intent(this, SimiFloatingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            Toast.makeText(this, "SIMI বাবল চালু হয়েছে! এখন যেকোনো অ্যাপে যান।", Toast.LENGTH_LONG).show()
            moveTaskToBack(true)
        }

        val stopBtn = makeBtn("⏹ SIMI বাবল বন্ধ করুন", "#1E1B24", "#FB7185") {
            stopService(Intent(this, SimiFloatingService::class.java))
        }

        listOf(title, statusText, apiKeyInput, langSpinner, saveBtn, micPermBtn, overlayPermBtn, accPermBtn, startBtn, stopBtn).forEach {
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 14, 0, 14)
            layout.addView(it, lp)
        }

        root.addView(layout)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val overlay = Settings.canDrawOverlays(this)
        val acc = SimiAccessibilityService.instance != null
        statusText.text = "Mic: ${if (mic) "✅" else "❌"}  |  Overlay: ${if (overlay) "✅" else "❌"}  |  Control: ${if (acc) "✅" else "❌"}"
    }

    private fun makeBtn(label: String, bgHex: String, txtHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.parseColor(txtHex))
            textSize = 14f
            isAllCaps = false
            background = makeCardBg(bgHex, "#334155")
            setPadding(24, 28, 24, 28)
            setOnClickListener { onClick() }
        }
    }

    private fun makeCardBg(fillHex: String, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            setStroke(2, Color.parseColor(strokeHex))
            cornerRadius = 28f
        }
    }
}
