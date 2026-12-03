package com.my.autorunner

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build

object FlowNotification {
    fun show(context: Context, title: String, message: String, returnToApp: Boolean = false) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel("automation", "AutoRunner", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val openApp = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        var returnFailed = false
        if (returnToApp) {
            try {
                context.startActivity(openApp)
            } catch (e: ActivityNotFoundException) {
                returnFailed = true
            } catch (e: SecurityException) {
                returnFailed = true
            }
        }
        val pending = PendingIntent.getActivity(
            context, 1, openApp, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, "automation")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(
                if (returnFailed) "$message — اضغط الإشعار للعودة" else message
            )
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        manager.notify(2, notification)
    }
}
