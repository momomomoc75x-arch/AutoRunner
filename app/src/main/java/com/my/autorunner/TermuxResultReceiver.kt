package com.my.autorunner

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences(AutomationFlow.PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(AutomationFlow.STATE, AutomationFlow.IDLE) !=
            AutomationFlow.RUNNING_TERMUX ||
            intent.getIntExtra(AutomationFlow.RUN_ID, -1) !=
            prefs.getInt(AutomationFlow.RUN_ID, -2)) return
        val result = intent.getBundleExtra("result")
        if (result == null) {
            val message = "لم تصل نتيجة Termux"
            prefs.edit()
                .putString(AutomationFlow.STATE, AutomationFlow.ERROR)
                .putString(AutomationFlow.ERROR_MESSAGE, message)
                .apply()
            FlowNotification.show(context, "تعذر استلام نتيجة Termux", message, returnToApp = true)
            return
        }

        val stdout = result.getString("stdout").orEmpty()
        val stderr = result.getString("stderr").orEmpty()
        val exitCode = result.getInt("exitCode", -1)
        val termuxError = result.getInt("err", Activity.RESULT_OK)
        val errorMessage = result.getString("errmsg").orEmpty()
        val output = buildString {
            append("Exit code: $exitCode\n")
            if (termuxError != Activity.RESULT_OK) {
                append("Termux error: $errorMessage\n")
            }
            if (stdout.isNotBlank()) append("\nSTDOUT:\n$stdout")
            if (stderr.isNotBlank()) append("\n\nSTDERR:\n$stderr")
            if (stdout.isBlank() && stderr.isBlank() && errorMessage.isBlank()) {
                append("\nلم يُرجع الأمر نصًا.")
            }
        }.let {
            if (it.length > 10_000) "[تم اختصار بداية المخرجات]\n${it.takeLast(10_000)}" else it
        }
        prefs.edit()
            .putString(AutomationFlow.STATE, AutomationFlow.REVIEW_OUTPUT)
            .putString(AutomationFlow.OUTPUT, output)
            .apply()
        FlowNotification.show(
            context,
            "انتهى أمر Termux",
            "راجع النتيجة واحذف أي أسرار قبل إرسالها إلى ChatGPT",
            returnToApp = true
        )
    }
}
