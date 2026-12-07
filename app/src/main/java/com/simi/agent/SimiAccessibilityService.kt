package com.simi.agent

import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class SimiAccessibilityService : AccessibilityService() {

    companion object {
        var instance: SimiAccessibilityService? = null
    }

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

    fun readScreenSummary(): String {
        val root = rootInActiveWindow ?: return "No screen access"
        val items = mutableListOf<String>()
        collectText(root, items)
        return items.distinct().take(35).joinToString(" | ")
    }

    private fun collectText(node: AccessibilityNodeInfo?, list: MutableList<String>) {
        if (node == null || list.size >= 40) return
        val txt = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (!txt.isNullOrEmpty() && txt.length < 60) list.add(txt)
        else if (!desc.isNullOrEmpty() && desc.length < 60) list.add(desc)
        for (i in 0 until node.childCount) {
            collectText(node.getChild(i), list)
        }
    }

    fun openApp(appName: String): Boolean {
        val lower = appName.lowercase().trim()
        val knownPkg = when {
            lower.contains("youtube") || lower.contains("ইউটিউব") -> "com.google.android.youtube"
            lower.contains("facebook") || lower.contains("ফেসবুক") -> "com.facebook.katana"
            lower.contains("whatsapp") || lower.contains("হোয়াটসঅ্যাপ") -> "com.whatsapp"
            lower.contains("chrome") || lower.contains("ক্রোম") -> "com.android.chrome"
            lower.contains("maps") || lower.contains("ম্যাপ") -> "com.google.android.apps.maps"
            lower.contains("instagram") -> "com.instagram.android"
            lower.contains("tiktok") -> "com.zhiliaoapp.musically"
            lower.contains("spotify") -> "com.spotify.music"
            else -> null
        }

        if (knownPkg != null) {
            val intent = packageManager.getLaunchIntentForPackage(knownPkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return true
            }
        }

        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(mainIntent, 0)
        for (info in apps) {
            val label = info.loadLabel(packageManager).toString().lowercase()
            if (label.contains(lower)) {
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

    fun clickByText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        if (target == "PLAY_FIRST_VIDEO") {
            return clickFirstYouTubeVideo(root)
        }
        val nodes = root.findAccessibilityNodeInfosByText(target)
        for (node in nodes) {
            if (performClickUpwards(node)) return true
        }
        return findAndClickByDescription(root, target.lowercase())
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

    fun scrollScreen(direction: String) {
        val root = rootInActiveWindow ?: return
        val action = if (direction == "up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        performScroll(root, action)
    }

    private fun performScroll(node: AccessibilityNodeInfo?, action: Int): Boolean {
        if (node == null) return false
        if (node.isScrollable) return node.performAction(action)
        for (i in 0 until node.childCount) {
            if (performScroll(node.getChild(i), action)) return true
        }
        return false
    }

    fun doGlobal(type: String) {
        when (type.lowercase()) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        }
    }
}
