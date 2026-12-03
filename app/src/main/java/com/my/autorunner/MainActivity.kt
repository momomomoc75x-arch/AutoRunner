package com.my.autorunner

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.text.InputType
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class MainActivity : Activity() {
    private lateinit var script: EditText
    private lateinit var pin: EditText
    private lateinit var big: Button
    private lateinit var status: TextView
    private lateinit var endpoint: EditText
    private lateinit var voice: SpeechRecognizer
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { refresh(); h.postDelayed(this, 500) } }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 23)
            requestPermissions(arrayOf(
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.RECORD_AUDIO,
                "com.termux.permission.RUN_COMMAND"
            ), 1)
        val sp = getSharedPreferences("cfg", MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        script = EditText(this).apply {
            hint = "اكتب الأوامر هنا، كل أمر في سطر"
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(sp.getString("script", "toast مرحبا\nvibrate 300\nwait 2\ntorch on\nwait 2\ntorch off"))
        }
        root.addView(script, LinearLayout.LayoutParams(-1, 0, 1f))
        val talk = EditText(this).apply { hint = "قول اللي عايزه بالعربي، مثلاً: افتح واتساب ثم استنى 3 ثواني" }
        root.addView(talk)
        endpoint = EditText(this).apply {
            hint = "عنوان خادم الذكاء، مثلاً https://your-space.hf.space"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setText(securePrefs(this@MainActivity).getString(
                "brain_endpoint",
                "https://hamo-dev-20265-autorunner-arabic-brain.hf.space"
            ))
        }
        root.addView(endpoint)
        root.addView(btn("🎙 أمر بالصوت وتنفيذ") { startVoice(talk) })
        root.addView(btn("🧠 فهّم وحوّل لأوامر") {
            val text = talk.text.toString().trim()
            if (text.isEmpty()) {
                say("اكتب الأمر أولًا")
            } else {
                askCloudBrain(text) { commands ->
                    script.setText(script.text.toString().trimEnd() + "\n" + commands)
                    talk.setText("")
                }
            }
        })
        pin = EditText(this).apply {
            hint = "الرقم السري لأمر unlock (يتخزن مشفّر)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        root.addView(pin)
        root.addView(btn("💾 حفظ") { save() })
        big = Button(this).apply {
            textSize = 22f; setTextColor(Color.WHITE)
            setOnClickListener { toggle() }
        }
        root.addView(big, LinearLayout.LayoutParams(dp(180), dp(180)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(12); bottomMargin = dp(8)
        })
        status = TextView(this).apply { gravity = Gravity.CENTER }
        root.addView(status)
        val row = LinearLayout(this)
        row.addView(btn("⚙ تفعيل الخدمة") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(btn("🔋 البطارية") {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row)
        setContentView(root)
    }

    private fun startVoice(target: EditText) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            say("التعرف الصوتي غير متاح على هذا الجهاز"); return
        }
        voice = SpeechRecognizer.createSpeechRecognizer(this)
        voice.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (text.isNullOrBlank()) { say("لم يسمعني الأمر"); return }
                target.setText(text)
                askCloudBrain(text) { applyAndRun(it) }
            }
            override fun onReadyForSpeech(p: Bundle?) = say("أنا بتكلم...")
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(p: Float) {}
            override fun onBufferReceived(p: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) { say("تعذر فهم الصوت، جرّب مرة ثانية") }
            override fun onPartialResults(p: Bundle?) {}
            override fun onEvent(p1: Int, p2: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        voice.startListening(intent)
    }

    private fun askCloudBrain(userText: String, onSuccess: (String) -> Unit) {
        val address = endpoint.text.toString().trim().trimEnd('/')
        if (address.isEmpty()) {
            say("أدخل عنوان السيرفر السحابي")
            return
        }
        if (!address.startsWith("https://", ignoreCase = true)) {
            say("عنوان السيرفر يجب أن يبدأ بـ https://")
            return
        }
        securePrefs(this).edit().putString("brain_endpoint", address).apply()
        say("جارٍ الاتصال بالسيرفر السحابي")
        Thread {
            var connection: HttpURLConnection? = null
            try {
                val system = """حوّل طلب المستخدم إلى أوامر Android فقط. الأوامر المتاحة:
open <package>, wait <seconds>, tap <x> <y>, swipe <x1> <y1> <x2> <y2>,
type <text>, click <visible text>, back, home, recents, notifications,
lock, wake, unlock, torch on/off, vibrate <milliseconds>, toast <text>, termux <command>.
اكتب أمرًا في كل سطر، بلا شرح ولا تنسيق."""
                val body = JSONObject()
                    .put("model", "executor")
                    .put("stream", false)
                    .put("messages", org.json.JSONArray()
                        .put(JSONObject().put("role", "system").put("content", system))
                        .put(JSONObject().put("role", "user").put("content", userText)))
                val requestConnection =
                    URL(address + "/api/chat").openConnection() as HttpURLConnection
                connection = requestConnection
                requestConnection.requestMethod = "POST"
                requestConnection.connectTimeout = 15000
                requestConnection.readTimeout = 180000
                requestConnection.doOutput = true
                requestConnection.setRequestProperty("Content-Type", "application/json")
                requestConnection.outputStream.use {
                    it.write(body.toString().toByteArray(StandardCharsets.UTF_8))
                }
                val responseCode = requestConnection.responseCode
                if (responseCode !in 200..299) {
                    throw IOException("Cloud server returned HTTP $responseCode")
                }
                val result = JSONObject(
                    requestConnection.inputStream.bufferedReader().use { it.readText() }
                )
                val commands = result.optJSONObject("message")
                    ?.optString("content")
                    ?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Cloud server returned no commands")
                h.post { onSuccess(commands) }
            } catch (e: IOException) {
                h.post {
                    say("تعذر الاتصال بالسيرفر السحابي؛ لم يتم تنفيذ أي أمر")
                }
            } catch (e: org.json.JSONException) {
                h.post {
                    say("استجابة السيرفر السحابي غير صالحة؛ لم يتم تنفيذ أي أمر")
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun applyAndRun(commandText: String) {
        val lines = commandText.lines()
            .map { it.trim().trim('`') }
            .filter { it.isNotEmpty() && !it.startsWith("```") }
        val notice = lines.firstOrNull { it.startsWith("#") }
        if (notice != null && lines.all { it.startsWith("#") }) {
            say(notice.removePrefix("#").trim())
            return
        }
        val clean = lines
            .filterNot { it.startsWith("#") }
            .joinToString("\n")
        if (clean.isBlank()) {
            say("لم أفهم الأمر؛ لم يتم تنفيذ أي شيء")
            return
        }
        script.setText(clean)
        save()
        if (AutoService.instance == null) {
            say("فعّل خدمة الوصول أولًا")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        startForegroundService(Intent(this, RunnerService::class.java))
        moveTaskToBack(true)
    }

    private fun save() {
        getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("script", script.text.toString()).apply()
        if (pin.text.isNotEmpty()) {
            securePrefs(this).edit().putString("pin", pin.text.toString()).apply()
            pin.setText("")
        }
        say("تم الحفظ")
    }

    private fun toggle() {
        if (RunnerService.running) {
            startService(Intent(this, RunnerService::class.java).setAction("STOP")); return
        }
        if (AutoService.instance == null) {
            say("فعّل الخدمة من إعدادات سهولة الاستخدام")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        save()
        startForegroundService(Intent(this, RunnerService::class.java))
        moveTaskToBack(true)
    }

    private fun refresh() {
        val run = RunnerService.running
        big.text = if (run) "⏹ إيقاف" else "▶ تشغيل"
        big.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (run) Color.parseColor("#D32F2F") else Color.parseColor("#2E7D32"))
        }
        status.text = (if (AutoService.instance == null) "الخدمة غير مفعّلة • " else "الخدمة مفعّلة • ") +
            (if (run) "الأوامر شغالة" else "متوقف")
    }

    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    override fun onDestroy() {
        if (::voice.isInitialized) voice.destroy()
        super.onDestroy()
    }
}
