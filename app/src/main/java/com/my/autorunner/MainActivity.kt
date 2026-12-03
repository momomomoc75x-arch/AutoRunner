package com.my.autorunner

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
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

class MainActivity : Activity() {
    private lateinit var script: EditText
    private lateinit var taskInput: EditText
    private lateinit var chatResponse: EditText
    private lateinit var termuxOutput: EditText
    private lateinit var pin: EditText
    private lateinit var big: Button
    private lateinit var status: TextView
    private lateinit var voice: SpeechRecognizer
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { refresh(); h.postDelayed(this, 500) } }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun editor(hintText: String, height: Int) = EditText(this).apply {
        hint = hintText
        gravity = Gravity.TOP
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        minHeight = dp(height)
    }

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
        taskInput = editor("اكتب التطبيق أو المهمة التي تريد تنفيذها من Termux", 90)
        root.addView(taskInput, LinearLayout.LayoutParams(-1, dp(90)))
        root.addView(btn("🎙 إملاء الطلب") { startVoice(taskInput) })
        root.addView(btn("💬 اسأل ChatGPT عن خطوات Termux") {
            val task = taskInput.text.toString().trim()
            if (task.isEmpty()) say("اكتب طلبك أولًا")
            else shareWithChatGPT(buildTaskPrompt(task))
        })

        chatResponse = editor("الصق هنا رد ChatGPT والأمر المقترح", 130)
        root.addView(chatResponse, LinearLayout.LayoutParams(-1, dp(130)))
        root.addView(btn("📋 انسخ الأوامر وافتح Termux") { copyResponseAndOpenTermux() })

        termuxOutput = editor("بعد تنفيذ الأمر يدويًا، الصق نتيجة Termux هنا", 100)
        root.addView(termuxOutput, LinearLayout.LayoutParams(-1, dp(100)))
        root.addView(btn("↩ أرسل نتيجة Termux إلى ChatGPT") { shareTermuxResult() })

        root.addView(TextView(this).apply {
            text = "راجع الأمر قبل تشغيله. احذف أي كلمات مرور أو مفاتيح من نتيجة Termux قبل مشاركتها."
            setPadding(0, dp(8), 0, dp(8))
        })

        script = editor("أوامر تحكم الهاتف، كل أمر في سطر", 120).apply {
            setText(sp.getString("script", "toast مرحبا\nvibrate 300\nwait 2\ntorch on\nwait 2\ntorch off"))
        }
        root.addView(script, LinearLayout.LayoutParams(-1, dp(120)))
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
        setContentView(ScrollView(this).apply { addView(root) })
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
                say("راجع الطلب ثم اضغط «اسأل ChatGPT»")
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

    private fun buildTaskPrompt(task: String) = """
        أريد تنفيذ هذه المهمة باستخدام Termux على Android:
        $task

        اشرح لي خطوة بخطوة. أعطني أمرًا واحدًا فقط في كل مرة، واشرح باختصار ماذا يفعل
        قبل أن أشغله، وضع الأمر وحده داخل كتلة كود bash. انتظر مني نتيجة Termux قبل إعطاء
        الأمر التالي. لا تطلب مني إرسال كلمات مرور أو مفاتيح سرية، ولا تعطِ أوامر حذف
        أو تغييرات خطرة من غير تحذير واضح.
    """.trimIndent()

    private fun shareWithChatGPT(text: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(send, "اختر ChatGPT"))
        } catch (e: ActivityNotFoundException) {
            say("لم أجد تطبيقًا لمشاركة النص")
        }
    }

    private fun copyResponseAndOpenTermux() {
        val response = chatResponse.text.toString().trim()
        if (response.isEmpty()) {
            say("الصق رد ChatGPT أولًا")
            return
        }
        val command = Regex("```(?:bash|sh|shell)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
            .find(response)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: response
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("أمر Termux", command))
        val termux = packageManager.getLaunchIntentForPackage("com.termux")
        if (termux == null) {
            say("تم نسخ الرد؛ ثبّت Termux ثم الصقه وشغّل ما راجعته فقط")
        } else {
            say("تم النسخ؛ راجع الأوامر قبل تشغيلها في Termux")
            startActivity(termux)
        }
    }

    private fun shareTermuxResult() {
        val task = taskInput.text.toString().trim()
        val response = chatResponse.text.toString().trim()
        val output = termuxOutput.text.toString().trim()
        if (output.isEmpty()) {
            say("الصق نتيجة Termux أولًا")
            return
        }
        val message = buildString {
            if (task.isNotEmpty()) append("المهمة: $task\n\n")
            if (response.isNotEmpty()) append("الخطوة/رد ChatGPT السابق:\n$response\n\n")
            append("نتيجة Termux:\n$output")
        }
        shareWithChatGPT(message)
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
