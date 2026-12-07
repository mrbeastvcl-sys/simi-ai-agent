package com.simi.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class SimiAccessibilityService : AccessibilityService() {

    companion object {
        var instance: SimiAccessibilityService? = null
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    // ফোনে ইনস্টল করা সব অ্যাপের তালিকা সংগ্রহ করা (Gemini-কে জানানোর জন্য)
    fun getInstalledAppsList(): String {
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(mainIntent, 0)
        return apps.map { it.loadLabel(packageManager).toString().trim() }
            .distinct()
            .take(70)
            .joinToString(", ")
    }

    // বর্তমানে যে অ্যাপটি খোলা আছে তার বাটন [BTN], ইনপুট বক্স [BOX] এবং লেখা পড়া
    fun readInteractiveScreen(): String {
        val root = rootInActiveWindow ?: return "No active screen"
        val pkg = root.packageName?.toString() ?: "unknown"
        val items = mutableListOf<String>()
        collectElements(root, items)
        return "ActiveApp: $pkg | Elements: " + items.distinct().take(48).joinToString(" ; ")
    }

    private fun collectElements(node: AccessibilityNodeInfo?, list: MutableList<String>) {
        if (node == null || list.size >= 55) return
        val txt = node.text?.toString()?.trim()?.replace("\n", " ") ?: ""
        val desc = node.contentDescription?.toString()?.trim()?.replace("\n", " ") ?: ""
        val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.trim() ?: "" else ""
        val label = txt.ifEmpty { desc }.ifEmpty { hint }

        when {
            node.isEditable || node.className?.contains("EditText") == true -> {
                list.add("[BOX:${label.take(35)}]")
            }
            node.isClickable && label.isNotEmpty() -> {
                list.add("[BTN:${label.take(45)}]")
            }
            label.isNotEmpty() && label.length < 55 -> {
                list.add(label)
            }
        }
        for (i in 0 until node.childCount) collectElements(node.getChild(i), list)
    }

    // ফোনের যেকোনো ইনস্টল করা অ্যাপ ওপেন করা
    fun openApp(rawName: String): Boolean {
        val lower = rawName.lowercase()
            .replace(Regex("(open|launch|start|খোলো|খুলুন|খুলো|ওপেন|করো|অ্যাপস|অ্যাপ|apps|app)"), "")
            .trim()

        val aliasMap = mapOf(
            "youtube" to "com.google.android.youtube", "ইউটিউব" to "com.google.android.youtube",
            "facebook" to "com.facebook.katana", "ফেসবুক" to "com.facebook.katana", "fb" to "com.facebook.katana",
            "messenger" to "com.facebook.orca", "মেসেঞ্জার" to "com.facebook.orca",
            "whatsapp" to "com.whatsapp", "হোয়াটসঅ্যাপ" to "com.whatsapp", "হোয়াটসঅ্যাপ" to "com.whatsapp",
            "instagram" to "com.instagram.android", "ইনস্টাগ্রাম" to "com.instagram.android",
            "tiktok" to "com.zhiliaoapp.musically", "টিকটক" to "com.zhiliaoapp.musically",
            "imo" to "com.imo.android.imoim", "ইমো" to "com.imo.android.imoim",
            "telegram" to "org.telegram.messenger", "টেলিগ্রাম" to "org.telegram.messenger",
            "chrome" to "com.android.chrome", "ক্রোম" to "com.android.chrome",
            "maps" to "com.google.android.apps.maps", "ম্যাপ" to "com.google.android.apps.maps",
            "play store" to "com.android.vending", "প্লে স্টোর" to "com.android.vending",
            "gmail" to "com.google.android.gm", "জিমেইল" to "com.google.android.gm",
            "camera" to "camera", "ক্যামেরা" to "camera",
            "gallery" to "gallery", "গ্যালারি" to "gallery", "photos" to "photos",
            "settings" to "com.android.settings", "সেটিংস" to "com.android.settings",
            "calculator" to "calculator", "ক্যালকুলেটর" to "calculator",
            "clock" to "clock", "ঘড়ি" to "clock", "অ্যালার্ম" to "clock",
            "bkash" to "com.bKash.customerapp", "বিকাশ" to "com.bKash.customerapp",
            "nagad" to "com.konasl.nagad", "নগদ" to "com.konasl.nagad"
        )

        for ((key, target) in aliasMap) {
            if (lower.contains(key)) {
                if (target.contains(".")) {
                    val intent = packageManager.getLaunchIntentForPackage(target)
                    if (intent != null) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(intent)
                        return true
                    }
                }
            }
        }

        // সব ইনস্টল করা অ্যাপের লেবেল ও প্যাকেজ নাম থেকে খুঁজে বের করা
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(mainIntent, 0)
        for (info in apps) {
            val label = info.loadLabel(packageManager).toString().lowercase()
            val pkg = info.activityInfo.packageName.lowercase()
            if (lower.isNotEmpty() && (label.contains(lower) || lower.contains(label) || pkg.contains(lower))) {
                val launch = packageManager.getLaunchIntentForPackage(info.activityInfo.packageName)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(launch)
                    return true
                }
            }
        }
        return false
    }

    fun searchInYouTube(query: String) {
        try {
            val intent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra(SearchManager.QUERY, query)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        } catch (e: Exception) {
            openApp("youtube")
        }
    }

    fun openUrl(rawUrl: String) {
        val url = if (rawUrl.startsWith("http")) rawUrl else "https://www.google.com/search?q=${Uri.encode(rawUrl)}"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(intent)
    }

    fun dialPhone(number: String) {
        val clean = number.replace(Regex("[^0-9+*#]"), "")
        if (clean.isNotEmpty()) {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            startActivity(intent)
        }
    }

    fun clickByText(targets: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (targets == "PLAY_FIRST_VIDEO") return clickFirstYouTubeVideo(root)

        val candidates = targets.split("|", ",").map { it.trim() }.filter { it.isNotEmpty() }
        for (target in candidates) {
            val nodes = root.findAccessibilityNodeInfosByText(target)
            for (node in nodes) {
                if (performClickUpwards(node)) return true
            }
            if (findAndClickByDescription(root, target.lowercase())) return true
        }
        return false
    }

    private fun findAndClickByDescription(node: AccessibilityNodeInfo?, query: String): Boolean {
        if (node == null) return false
        val desc = node.contentDescription?.toString()?.lowercase() ?: ""
        val txt = node.text?.toString()?.lowercase() ?: ""
        if (desc.contains(query) || txt.contains(query)) {
            if (performClickUpwards(node)) return true
        }
        for (i in 0 until node.childCount) {
            if (findAndClickByDescription(node.getChild(i), query)) return true
        }
        return false
    }

    private fun clickFirstYouTubeVideo(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        val desc = node.contentDescription?.toString() ?: ""
        if (node.isClickable && desc.length > 25 && !desc.contains("Search", true)) {
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        for (i in 0 until node.childCount) {
            if (clickFirstYouTubeVideo(node.getChild(i))) return true
        }
        return false
    }

    private fun performClickUpwards(node: AccessibilityNodeInfo?): Boolean {
        var curr = node
        while (curr != null) {
            if (curr.isClickable) return curr.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            curr = curr.parent
        }
        return false
    }

    fun typeText(text: String, pressEnter: Boolean = true): Boolean {
        val root = rootInActiveWindow ?: return false
        val editNode = findEditText(root) ?: return false
        editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        editNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val typed = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (typed && pressEnter && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            editNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return typed
    }

    // যেকোনো অ্যাপের ইনপুট বক্সে লিখে বাটনে (যেমন Send/Search/Post) ক্লিক করা
    fun typeAndClickButton(text: String, buttonTargets: String) {
        typeText(text, false)
        handler.postDelayed({
            if (!clickByText(buttonTargets)) {
                typeText(text, true)
            }
        }, 650)
    }

    private fun findEditText(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable || node.className?.contains("EditText") == true) return node
        for (i in 0 until node.childCount) {
            val found = findEditText(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    fun controlMedia(cmd: String) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when (cmd.lowercase()) {
            "volume_up" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "volume_down" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            else -> {
                val key = when (cmd.lowercase()) {
                    "pause", "stop" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                    "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
                    "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                    "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                }
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }
        }
    }

    // যেকোনো অ্যাপে ৪ দিকে টাচ স্ক্রল (up, down, left, right)
    fun scrollScreen(direction: String) {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val path = Path()

        when (direction.lowercase()) {
            "up" -> { path.moveTo(w / 2f, h * 0.28f); path.lineTo(w / 2f, h * 0.78f) }
            "left" -> { path.moveTo(w * 0.15f, h / 2f); path.lineTo(w * 0.85f, h / 2f) }
            "right" -> { path.moveTo(w * 0.85f, h / 2f); path.lineTo(w * 0.15f, h / 2f) }
            else -> { path.moveTo(w / 2f, h * 0.76f); path.lineTo(w / 2f, h * 0.24f) }
        }

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 340))
            .build()
        dispatchGesture(gesture, null, null)
    }

    fun doGlobal(type: String) {
        when (type.lowercase()) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        }
    }
}
