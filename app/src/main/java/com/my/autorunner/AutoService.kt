package com.my.autorunner

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AutoService : AccessibilityService() {
    companion object {
        @Volatile var instance: AutoService? = null
        const val CHATGPT_PACKAGE = "com.openai.chatgpt"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var sendAttempts = 0
    private var sendCheckScheduled = false
    private var responseCheckScheduled = false
    private var lastResponseCandidate = ""
    private var stableCheck: Runnable? = null
    private val sendPromptCheck = Runnable {
        sendCheckScheduled = false
        sendPendingPrompt()
    }
    private val responseCheck = Runnable {
        responseCheckScheduled = false
        inspectChatGPTResponse()
    }
    private val responseTimeout = Runnable {
        val prefs = getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
        if (prefs.getString(AutomationFlow.STATE, AutomationFlow.IDLE) ==
            AutomationFlow.WAITING_CHATGPT) {
            failChatGPT("لم يصل رد ChatGPT في الوقت المحدد")
        }
    }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        handler.removeCallbacksAndMessages(null)
        sendCheckScheduled = false
        responseCheckScheduled = false
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e?.packageName?.toString() != CHATGPT_PACKAGE) return
        val state = getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
            .getString(AutomationFlow.STATE, AutomationFlow.IDLE)
        when (state) {
            AutomationFlow.SEND_PROMPT -> {
                if (!sendCheckScheduled) {
                    sendCheckScheduled = true
                    handler.postDelayed(sendPromptCheck, 500)
                }
            }
            AutomationFlow.WAITING_CHATGPT -> if (!responseCheckScheduled) {
                responseCheckScheduled = true
                handler.postDelayed(responseCheck, 400)
            }
        }
    }

    override fun onInterrupt() {}

    private fun sendPendingPrompt() {
        val prefs = getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
        if (prefs.getString(AutomationFlow.STATE, AutomationFlow.IDLE) !=
            AutomationFlow.SEND_PROMPT) return
        val prompt = prefs.getString(AutomationFlow.PROMPT, "").orEmpty()
        if (prompt.isBlank()) {
            failChatGPT("نص الطلب غير موجود")
            return
        }
        val root = rootInActiveWindow
        val input = root?.let { findEditable(it) }
        if (input == null) {
            retrySend("افتح ChatGPT وسجّل الدخول أولًا")
            return
        }
        input.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt)
        }
        if (!input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            retrySend("لم أستطع الكتابة في مربع ChatGPT")
            return
        }
        val sendButton = root?.let { findSendButton(it) }
        if (sendButton == null || !sendButton.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            retrySend("لم أتعرف على زر الإرسال في ChatGPT")
            return
        }
        sendAttempts = 0
        handler.removeCallbacks(responseTimeout)
        handler.removeCallbacks(responseCheck)
        responseCheckScheduled = false
        stableCheck?.let(handler::removeCallbacks)
        stableCheck = null
        prefs.edit()
            .putString(AutomationFlow.STATE, AutomationFlow.WAITING_CHATGPT)
            .putString(AutomationFlow.SENT_PROMPT, prompt)
            .remove(AutomationFlow.PROMPT)
            .apply()
        lastResponseCandidate = ""
        handler.removeCallbacks(responseTimeout)
        handler.postDelayed(responseTimeout, 240_000)
    }

    private fun retrySend(error: String) {
        sendAttempts++
        if (sendAttempts >= 30) {
            failChatGPT(error)
        } else if (!sendCheckScheduled) {
            sendCheckScheduled = true
            handler.postDelayed(sendPromptCheck, 1000)
        }
    }

    private fun inspectChatGPTResponse() {
        val prefs = getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
        if (prefs.getString(AutomationFlow.STATE, AutomationFlow.IDLE) !=
            AutomationFlow.WAITING_CHATGPT) return
        val root = rootInActiveWindow ?: return
        if (isGenerating(root)) return
        val prompt = prefs.getString(AutomationFlow.SENT_PROMPT, "").orEmpty()
        val response = responseAfterPrompt(root, prompt)
        if (response.isBlank()) return
        if (response != lastResponseCandidate) {
            lastResponseCandidate = response
            stableCheck?.let(handler::removeCallbacks)
            stableCheck = Runnable { finishIfResponseStable(response) }.also {
                handler.postDelayed(it, 5000)
            }
        }
    }

    private fun finishIfResponseStable(expected: String) {
        val prefs = getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
        if (prefs.getString(AutomationFlow.STATE, AutomationFlow.IDLE) !=
            AutomationFlow.WAITING_CHATGPT) return
        val root = rootInActiveWindow ?: return
        if (isGenerating(root)) {
            stableCheck = Runnable { finishIfResponseStable(expected) }.also {
                handler.postDelayed(it, 1500)
            }
            return
        }
        val prompt = prefs.getString(AutomationFlow.SENT_PROMPT, "").orEmpty()
        val current = responseAfterPrompt(root, prompt)
        if (current != expected) {
            inspectChatGPTResponse()
            return
        }
        prefs.edit()
            .putString(AutomationFlow.STATE, AutomationFlow.REVIEW_COMMAND)
            .putString(AutomationFlow.RESPONSE, current)
            .apply()
        handler.removeCallbacks(responseTimeout)
        notifyFlow("رد ChatGPT جاهز", "ارجع إلى AutoRunner لمراجعة الأمر قبل تشغيله")
    }

    private fun failChatGPT(message: String) {
        sendAttempts = 0
        handler.removeCallbacks(responseCheck)
        responseCheckScheduled = false
        stableCheck?.let(handler::removeCallbacks)
        stableCheck = null
        getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE).edit()
            .putString(AutomationFlow.STATE, AutomationFlow.ERROR)
            .putString(AutomationFlow.ERROR_MESSAGE, message)
            .apply()
        handler.removeCallbacks(responseTimeout)
        notifyFlow("تعذر إكمال خطوة ChatGPT", message)
    }

    private fun notifyFlow(title: String, message: String) {
        FlowNotification.show(this, title, message, returnToApp = true)
    }

    private fun findEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isVisibleToUser && node.isEnabled && isChatComposer(node)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = node.getChild(i)?.let { findEditable(it) }
            if (found != null) return found
        }
        return null
    }

    private fun isChatComposer(node: AccessibilityNodeInfo): Boolean {
        val label = listOfNotNull(
            node.hintText?.toString(),
            node.contentDescription?.toString(),
            node.viewIdResourceName
        ).joinToString(" ").lowercase()
        if (listOf("password", "email", "username", "login", "search", "كلمة المرور", "البريد")
                .any { label.contains(it) }) return false
        return listOf("message", "composer", "prompt", "ask", "اكتب", "رسالة", "اسأل")
            .any { label.contains(it) }
    }

    private fun findSendButton(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val text = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
            .joinToString(" ").trim().lowercase()
        val viewId = node.viewIdResourceName.orEmpty().lowercase()
        val isSend = viewId.contains("send") ||
            text in setOf("send", "send message", "إرسال", "ارسال", "إرسال رسالة", "ارسال رسالة")
        if (isSend && node.isVisibleToUser && node.isEnabled) {
            var clickable: AccessibilityNodeInfo? = node
            while (clickable != null && !clickable.isClickable) clickable = clickable.parent
            if (clickable != null) return clickable
        }
        for (i in 0 until node.childCount) {
            val found = node.getChild(i)?.let { findSendButton(it) }
            if (found != null) return found
        }
        return null
    }

    private fun isGenerating(node: AccessibilityNodeInfo): Boolean {
        val label = listOfNotNull(
            node.text?.toString(),
            node.contentDescription?.toString(),
            node.viewIdResourceName
        ).joinToString(" ").lowercase()
        if (label.contains("stop generating") || label.contains("stop response") ||
            label.contains("إيقاف التوليد") || label.contains("إيقاف الإجابة") ||
            label.contains("stop-generating")) return true
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null && isGenerating(child)) return true
        }
        return false
    }

    private fun responseAfterPrompt(root: AccessibilityNodeInfo, prompt: String): String {
        if (prompt.isBlank()) return ""
        val texts = ArrayList<String>()
        collectText(root, texts)
        val visibleText = texts.joinToString("\n")
        val promptPattern = prompt.trim()
            .split(Regex("\\s+"))
            .joinToString("\\s+") { Regex.escape(it) }
        val match = Regex(promptPattern).findAll(visibleText).lastOrNull() ?: return ""
        return visibleText.substring(match.range.last + 1).trim().takeLast(12_000)
    }

    private fun collectText(node: AccessibilityNodeInfo, texts: MutableList<String>) {
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (it !in texts) texts.add(it)
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectText(it, texts) }
        }
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val p = Path().apply { moveTo(x1, y1); if (x1 != x2 || y1 != y2) lineTo(x2, y2) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, maxOf(ms, 1L))).build()
        val latch = CountDownLatch(1)
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { latch.countDown() }
            override fun onCancelled(d: GestureDescription?) { latch.countDown() }
        }, null)
        if (ok) latch.await(ms + 3000, TimeUnit.MILLISECONDS)
        return ok
    }

    fun tap(x: Float, y: Float) = swipe(x, y, x, y, 50)

    fun typeText(t: String): Boolean {
        val n = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val old = if (n.isShowingHintText) "" else (n.text?.toString() ?: "")
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, old + t)
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun clickText(t: String): Boolean {
        val root = rootInActiveWindow ?: return false
        for (n in root.findAccessibilityNodeInfosByText(t)) {
            var c: AccessibilityNodeInfo? = n
            while (c != null && !c.isClickable) c = c.parent
            if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        return false
    }
}
