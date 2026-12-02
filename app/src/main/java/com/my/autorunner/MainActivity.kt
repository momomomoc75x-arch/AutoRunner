package com.my.autorunner

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {
    private lateinit var script: EditText
    private lateinit var pin: EditText
    private lateinit var big: Button
    private lateinit var status: TextView
    private val h = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { refresh(); h.postDelayed(this, 500) } }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS, "com.termux.permission.RUN_COMMAND"), 1)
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
        root.addView(btn("🧠 فهّم وحوّل لأوامر") {
            val r = Brain.translate(talk.text.toString())
            script.setText(script.text.toString().trimEnd() + "\n" + r)
            talk.setText("")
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
}
