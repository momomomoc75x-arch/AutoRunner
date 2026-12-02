package com.my.autorunner

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraManager
import android.os.*
import android.widget.Toast
import android.accessibilityservice.AccessibilityService as AS

class RunnerService : Service() {
    companion object { @Volatile var running = false }

    private var th: Thread? = null
    private var wl: PowerManager.WakeLock? = null
    private val h = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "STOP") { stopAll(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        startFg()
        running = true
        wl = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "autorunner:run").apply { acquire() }
        val lines = getSharedPreferences("cfg", MODE_PRIVATE).getString("script", "")!!.lines()
        th = Thread {
            try { runScript(lines) } catch (e: InterruptedException) {
            } finally { running = false; h.post { stopAll() } }
        }.also { it.start() }
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("run", "التشغيل", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, RunnerService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "run")
            .setContentTitle("الأوامر شغالة")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    private fun stopAll() {
        running = false
        th?.interrupt()
        try { torch(false) } catch (e: Exception) {}
        wl?.let { if (it.isHeld) it.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { running = false; th?.interrupt(); super.onDestroy() }

    private fun toast(t: String) = h.post { Toast.makeText(this, t, Toast.LENGTH_SHORT).show() }

    private fun torch(on: Boolean) {
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        cm.setTorchMode(cm.cameraIdList[0], on)
    }

    private fun runScript(lines: List<String>) {
        var times = 1
        val body = ArrayList<String>()
        for (l in lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }) {
            if (l.lowercase().startsWith("repeat")) {
                val a = l.substring(6).trim().lowercase()
                times = if (a == "forever" || a == "inf") -1 else a.toIntOrNull() ?: 1
            } else body.add(l)
        }
        var n = 0
        while (running && (times < 0 || n < times)) {
            for (c in body) {
                if (!running) return
                try { exec(c) } catch (e: InterruptedException) { throw e }
                catch (e: Exception) { toast("خطأ في: $c") }
            }
            n++
        }
    }

    private fun exec(c: String) {
        val parts = c.split(Regex("\\s+"), 2)
        val cmd = parts[0].lowercase()
        val arg = parts.getOrElse(1) { "" }.trim()
        val a = arg.split(Regex("\\s+"))
        val svc = AutoService.instance
        val dm = resources.displayMetrics
        when (cmd) {
            "wait" -> Thread.sleep((a[0].toDouble() * 1000).toLong())
            "toast" -> toast(arg)
            "vibrate" -> (getSystemService(VIBRATOR_SERVICE) as Vibrator)
                .vibrate(VibrationEffect.createOneShot(a[0].toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
            "torch" -> torch(a[0].lowercase() == "on")
            "open" -> {
                val it = packageManager.getLaunchIntentForPackage(arg)
                if (it == null) toast("التطبيق مش موجود: $arg")
                else { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); (svc ?: this).startActivity(it) }
            }
            "tap" -> svc?.tap(a[0].toFloat(), a[1].toFloat())
            "swipe" -> svc?.swipe(a[0].toFloat(), a[1].toFloat(), a[2].toFloat(), a[3].toFloat(),
                a.getOrNull(4)?.toLong() ?: 400L)
            "type" -> svc?.typeText(arg)
            "click" -> if (svc?.clickText(arg) != true) toast("ملقتش: $arg")
            "back" -> svc?.performGlobalAction(AS.GLOBAL_ACTION_BACK)
            "home" -> svc?.performGlobalAction(AS.GLOBAL_ACTION_HOME)
            "recents" -> svc?.performGlobalAction(AS.GLOBAL_ACTION_RECENTS)
            "notifications" -> svc?.performGlobalAction(AS.GLOBAL_ACTION_NOTIFICATIONS)
            "lock" -> svc?.performGlobalAction(AS.GLOBAL_ACTION_LOCK_SCREEN)
            "wake" -> wake()
            "unlock" -> {
                wake(); Thread.sleep(600)
                val w = dm.widthPixels / 2f; val hh = dm.heightPixels.toFloat()
                svc?.swipe(w, hh * 0.85f, w, hh * 0.3f, 300)
                Thread.sleep(900)
                val pin = securePrefs(this).getString("pin", "") ?: ""
                for (d in pin) { svc?.clickText(d.toString()); Thread.sleep(250) }
            }
            "termux" -> {
                val t = Intent("com.termux.RUN_COMMAND")
                t.setClassName("com.termux", "com.termux.app.RunCommandService")
                t.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                t.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", arg + " > ~/last.log 2>&1"))
                t.putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                t.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                startForegroundService(t)
            }
            else -> toast("أمر غير معروف: $cmd")
        }
    }

    @Suppress("DEPRECATION")
    private fun wake() {
        val l = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "autorunner:wake")
        l.acquire(5000)
    }
}
