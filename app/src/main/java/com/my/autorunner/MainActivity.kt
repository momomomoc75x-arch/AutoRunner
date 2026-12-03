package com.my.autorunner

import android.Manifest
import android.app.AlertDialog
import android.app.Activity
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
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
    private lateinit var followupInput: EditText
    private lateinit var termuxOutput: EditText
    private lateinit var pin: EditText
    private lateinit var big: Button
    private lateinit var status: TextView
    private lateinit var flowStatus: TextView
    private lateinit var voice: SpeechRecognizer
    private var lastFlowState = ""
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
        val flowPrefs = getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        taskInput = editor("اكتب التطبيق أو المهمة التي تريد تنفيذها من Termux", 90).apply {
            setText(flowPrefs.getString(AutomationFlow.TASK, ""))
        }
        root.addView(taskInput, LinearLayout.LayoutParams(-1, dp(90)))
        root.addView(btn("🎙 إملاء الطلب") { startVoice(taskInput) })
        root.addView(btn("🤖 ابدأ مع ChatGPT") { startChatGPTFlow() })

        chatResponse = editor("سيظهر هنا رد ChatGPT لمراجعة أمره", 130)
        root.addView(chatResponse, LinearLayout.LayoutParams(-1, dp(130)))
        root.addView(btn("✅ أراجع وأوافق على تشغيل الأمر في Termux") { approveChatGPTCommand() })

        followupInput = editor("اكتب توضيحًا أو إجابة لسؤال ChatGPT", 80)
        root.addView(followupInput, LinearLayout.LayoutParams(-1, dp(80)))
        root.addView(btn("💬 أرسل التوضيح إلى ChatGPT") { sendUserFollowup() })

        termuxOutput = editor("ستظهر هنا نتيجة Termux؛ راجعها واحذف الأسرار قبل الإرسال", 100)
        root.addView(termuxOutput, LinearLayout.LayoutParams(-1, dp(100)))
        root.addView(btn("↩ أراجع النتيجة وأرسلها إلى ChatGPT") { sendReviewedOutput() })

        root.addView(TextView(this).apply {
            text = "يستخدم ChatGPT الرسمي وحدود حسابك سارية. يلزم Termux 0.109+ وإذن RUN_COMMAND؛ أضف allow-external-apps=true إلى ~/.termux/termux.properties ثم نفّذ termux-reload-settings. راجع كل أمر ونتيجة."
            setPadding(0, dp(8), 0, dp(8))
        })
        flowStatus = TextView(this).apply { setPadding(0, dp(8), 0, dp(8)) }
        root.addView(flowStatus)
        root.addView(btn("⏹ إلغاء متابعة ChatGPT-Termux") {
            getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE).edit()
                .putString(AutomationFlow.STATE, AutomationFlow.IDLE)
                .apply()
            lastFlowState = AutomationFlow.IDLE
            flowStatus.text = "تم إلغاء متابعة سير العمل"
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
                say("راجع الطلب ثم اضغط «ابدأ مع ChatGPT»")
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

        أعطني خطوة واحدة فقط في كل رد. إذا كانت الخطوة أمر Termux، ضعه وحده داخل كتلة
        كود bash، واشرح باختصار ماذا يفعل. انتظر نتيجة الأمر قبل الخطوة التالية.
        لا تطلب كلمات مرور أو مفاتيح سرية، وحذّر بوضوح قبل أي تغيير خطير.
    """.trimIndent()

    private fun startChatGPTFlow() {
        val currentState = getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
            .getString(AutomationFlow.STATE, AutomationFlow.IDLE)
        if (currentState != AutomationFlow.IDLE && currentState != AutomationFlow.ERROR) {
            say("أكمل الخطوة الحالية أو ألغِ متابعتها قبل بدء مهمة جديدة")
            return
        }
        val task = taskInput.text.toString().trim()
        if (task.isEmpty()) {
            say("اكتب المهمة أولًا")
            return
        }
        if (task.length > 3000) {
            say("قسّم المهمة إلى طلبات أقصر")
            return
        }
        chatResponse.setText("")
        followupInput.setText("")
        termuxOutput.setText("")
        getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE).edit()
            .remove(AutomationFlow.COMMAND)
            .remove(AutomationFlow.OUTPUT)
            .apply()
        startChatGPTPrompt(buildTaskPrompt(task), task)
    }

    private fun startChatGPTPrompt(prompt: String, task: String) {
        if (AutoService.instance == null) {
            say("فعّل خدمة إمكانية الوصول أولًا")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val launchIntent = packageManager.getLaunchIntentForPackage(AutoService.CHATGPT_PACKAGE)
        if (launchIntent == null) {
            say("ثبّت تطبيق ChatGPT الرسمي وسجّل الدخول أولًا")
            return
        }
        getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE).edit()
            .putString(AutomationFlow.STATE, AutomationFlow.SEND_PROMPT)
            .putString(AutomationFlow.TASK, task)
            .putString(AutomationFlow.PROMPT, prompt)
            .remove(AutomationFlow.SENT_PROMPT)
            .remove(AutomationFlow.RESPONSE)
            .remove(AutomationFlow.ERROR_MESSAGE)
            .apply()
        lastFlowState = AutomationFlow.SEND_PROMPT
        flowStatus.text = "يفتح ChatGPT ويرسل الطلب..."
        try {
            startActivity(launchIntent)
        } catch (e: ActivityNotFoundException) {
            setFlowError("تعذر فتح تطبيق ChatGPT")
        }
    }

    private fun approveChatGPTCommand() {
        val flowPrefs = getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
        if (flowPrefs.getString(AutomationFlow.STATE, AutomationFlow.IDLE) !=
            AutomationFlow.REVIEW_COMMAND) {
            say("لا يوجد رد جديد جاهز للمراجعة")
            return
        }
        val response = chatResponse.text.toString().trim()
        if (response.isEmpty()) {
            say("انتظر رد ChatGPT أولًا")
            return
        }
        val codeBlock = Regex(
            "```([A-Za-z0-9_+-]*)\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE
        )
            .find(response)
        if (codeBlock == null) {
            say("لم أجد أمرًا داخل كتلة bash؛ لن أشغّل نص الرد مباشرة")
            return
        }
        val language = codeBlock.groupValues[1].lowercase()
        if (language !in setOf("", "bash", "sh", "shell")) {
            say("الكتلة ليست bash؛ لن أرسلها إلى Termux")
            return
        }
        val command = codeBlock.groupValues[2].trim()
        if (command.isEmpty()) {
            say("كتلة الأمر فارغة")
            return
        }
        if (command.length > 12_000) {
            say("الأمر طويل جدًا؛ اطلب من ChatGPT تقسيمه إلى خطوات أقصر")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("راجع أمر Termux")
            .setMessage(command)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("أوافق، شغّل الأمر") { _, _ -> runTermuxCommand(command) }
            .show()
    }

    private fun runTermuxCommand(command: String) {
        if (getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
                .getString(AutomationFlow.STATE, AutomationFlow.IDLE) !=
            AutomationFlow.REVIEW_COMMAND) {
            say("انتهت صلاحية موافقة الأمر؛ ابدأ مراجعة جديدة")
            return
        }
        if (packageManager.getLaunchIntentForPackage("com.termux") == null) {
            say("ثبّت Termux أولًا")
            return
        }
        if (checkSelfPermission("com.termux.permission.RUN_COMMAND") !=
            PackageManager.PERMISSION_GRANTED) {
            AlertDialog.Builder(this)
                .setMessage("اسمح لتطبيق AutoRunner بإذن تشغيل أوامر Termux من إعدادات التطبيق.")
                .setPositiveButton("فتح الإعدادات") { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")))
                }
                .setNegativeButton("إلغاء", null)
                .show()
            return
        }
        val requestCode = (SystemClock.uptimeMillis() and 0x7fffffffL).toInt()
        val pendingFlags = PendingIntent.FLAG_ONE_SHOT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val resultIntent = Intent(this, TermuxResultReceiver::class.java)
            .putExtra(AutomationFlow.RUN_ID, requestCode)
        val resultPendingIntent = PendingIntent.getBroadcast(
            this, requestCode, resultIntent, pendingFlags
        )
        val termuxIntent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", resultPendingIntent)
        }
        getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE).edit()
            .putString(AutomationFlow.STATE, AutomationFlow.RUNNING_TERMUX)
            .putString(AutomationFlow.COMMAND, command)
            .putInt(AutomationFlow.RUN_ID, requestCode)
            .apply()
        try {
            if (startService(termuxIntent) == null) {
                throw IllegalStateException("Termux did not accept the command")
            }
            lastFlowState = AutomationFlow.RUNNING_TERMUX
            flowStatus.text = "ينفّذ Termux الأمر بعد موافقتك..."
        } catch (e: SecurityException) {
            setFlowError("Termux رفض التشغيل؛ تحقق من إذن RUN_COMMAND وإعداد allow-external-apps.")
        } catch (e: IllegalStateException) {
            setFlowError("تعذر بدء أمر Termux؛ تحقق من إعداد allow-external-apps.")
        }
    }

    private fun sendReviewedOutput() {
        if (getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
                .getString(AutomationFlow.STATE, AutomationFlow.IDLE) !=
            AutomationFlow.REVIEW_OUTPUT) {
            say("لا توجد نتيجة Termux جديدة للمراجعة")
            return
        }
        val task = taskInput.text.toString().trim()
        val output = termuxOutput.text.toString().trim()
        if (output.isEmpty()) {
            say("الصق نتيجة Termux أولًا")
            return
        }
        val prompt = """
            المهمة الأصلية: $task
            الأمر الذي وافق المستخدم على تشغيله:
            ${getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
                .getString(AutomationFlow.COMMAND, "").orEmpty()}

            نتيجة Termux التي راجعها المستخدم:
            $output

            حلّل النتيجة وأعطني الخطوة التالية فقط. إذا احتجت أمرًا، ضعه وحده داخل كتلة bash
            واشرحه باختصار. لا تطلب كلمات مرور أو مفاتيح سرية.
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("إرسال نتيجة Termux إلى ChatGPT؟")
            .setMessage("راجع النتيجة في الحقل واحذف أي كلمات مرور أو مفاتيح أو بيانات خاصة قبل الإرسال.")
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("إرسال بعد المراجعة") { _, _ ->
                startChatGPTPrompt(prompt, task)
            }
            .show()
    }

    private fun sendUserFollowup() {
        if (getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
                .getString(AutomationFlow.STATE, AutomationFlow.IDLE) !=
            AutomationFlow.REVIEW_COMMAND) {
            say("انتظر رد ChatGPT أولًا")
            return
        }
        val reply = followupInput.text.toString().trim()
        if (reply.isEmpty()) {
            say("اكتب التوضيح أو الإجابة أولًا")
            return
        }
        val task = taskInput.text.toString().trim()
        val previousResponse = chatResponse.text.toString().trim()
        val prompt = """
            المهمة الأصلية: $task
            رد ChatGPT السابق:
            $previousResponse

            توضيح المستخدم:
            $reply

            تابع خطوة واحدة فقط. إذا أعطيت أمر Termux، ضعه وحده داخل كتلة bash واشرحه
            باختصار، ثم انتظر النتيجة. لا تطلب كلمات مرور أو مفاتيح سرية.
        """.trimIndent()
        followupInput.setText("")
        startChatGPTPrompt(prompt, task)
    }

    private fun setFlowError(message: String) {
        getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE).edit()
            .putString(AutomationFlow.STATE, AutomationFlow.ERROR)
            .putString(AutomationFlow.ERROR_MESSAGE, message)
            .apply()
        lastFlowState = AutomationFlow.ERROR
        flowStatus.text = message
    }

    private fun syncAutomationFlow() {
        if (!::flowStatus.isInitialized) return
        val prefs = getSharedPreferences(AutomationFlow.PREFS, MODE_PRIVATE)
        val state = prefs.getString(AutomationFlow.STATE, AutomationFlow.IDLE)
            ?: AutomationFlow.IDLE
        if (state == lastFlowState) return
        when (state) {
            AutomationFlow.SEND_PROMPT -> flowStatus.text = "يرسل الطلب إلى ChatGPT..."
            AutomationFlow.WAITING_CHATGPT -> flowStatus.text = "ينتظر اكتمال رد ChatGPT..."
            AutomationFlow.REVIEW_COMMAND -> {
                chatResponse.setText(prefs.getString(AutomationFlow.RESPONSE, "").orEmpty())
                flowStatus.text = "رد ChatGPT جاهز. راجع الأمر ثم وافق على تشغيله."
            }
            AutomationFlow.RUNNING_TERMUX -> flowStatus.text = "ينفّذ Termux الأمر بعد موافقتك..."
            AutomationFlow.REVIEW_OUTPUT -> {
                termuxOutput.setText(prefs.getString(AutomationFlow.OUTPUT, "").orEmpty())
                flowStatus.text = "اكتمل Termux. راجع النتيجة واحذف أي أسرار قبل إرسالها."
            }
            AutomationFlow.ERROR -> {
                flowStatus.text = prefs.getString(AutomationFlow.ERROR_MESSAGE, "حدث خطأ").orEmpty()
            }
            else -> flowStatus.text = ""
        }
        lastFlowState = state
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

    override fun onResume() {
        super.onResume()
        syncAutomationFlow()
        h.post(tick)
    }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }
    override fun onDestroy() {
        if (::voice.isInitialized) voice.destroy()
        super.onDestroy()
    }
}
