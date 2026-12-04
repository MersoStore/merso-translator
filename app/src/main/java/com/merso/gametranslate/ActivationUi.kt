package com.merso.gametranslate

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.Toast
import com.merso.gametranslate.Ui.dp

object ActivationUi {

    const val BOT_URL = "https://t.me/MersoTranslatorBot"

    fun openBot(activity: Activity) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BOT_URL)))
        } catch (_: Exception) {}
    }

    /** Returns true when the caller may continue; false when activation is required. */
    fun requireActivation(activity: Activity, onActivated: () -> Unit): Boolean {
        if (!LicenseGate.isLocked(activity)) return true
        showActivationDialog(activity, onActivated)
        return false
    }

    fun showActivationDialog(activity: Activity, onActivated: () -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(4))
        }
        box.addView(Ui.bodyText(activity, Str.p(
            "لازم تفعّل التطبيق عشان البث يشتغل. اشتري كود التفعيل من بوت التفعيل على تليجرام، وبعد ما يوصلك الكود دخّله هنا.",
            "You need to activate the app before the stream can start. Buy your activation code from the activation bot on Telegram, then enter the code here."
        ), 15f, Ui.TEXT))
        box.addView(Ui.primaryButton(activity, Str.p("فتح بوت التفعيل", "Open Activation Bot")).apply {
            setOnClickListener { openBot(activity) }
        })
        val codeInput = Ui.inputField(activity, Str.p("كود التفعيل", "Activation code"), number = false).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        box.addView(codeInput)
        val status = Ui.bodyText(activity, "", 14f, "#FF6B6B").apply { gravity = Gravity.CENTER }
        box.addView(status)

        lateinit var dialog: AlertDialog
        box.addView(Ui.primaryButton(activity, Str.p("تفعيل", "Activate")).apply {
            setOnClickListener {
                val code = codeInput.text.toString()
                if (code.isBlank()) {
                    status.text = Str.p("دخّل كود التفعيل الأول", "Enter your activation code first")
                    return@setOnClickListener
                }
                isEnabled = false
                status.text = Str.p("جاري التفعيل...", "Activating...")
                LicenseGate.refreshAsync(activity) {
                    LicenseGate.activate(activity, code) { ok ->
                        if (ok) {
                            Toast.makeText(activity, Str.p("تم التفعيل ✅", "Activated ✅"), Toast.LENGTH_LONG).show()
                            dialog.dismiss()
                            onActivated()
                        } else {
                            isEnabled = true
                            status.text = Str.p("الكود غير صحيح أو مفيش اتصال، حاول تاني", "Invalid code or no connection, please try again")
                        }
                    }
                }
            }
        })

        dialog = AlertDialog.Builder(activity)
            .setTitle(Str.p("التفعيل مطلوب", "Activation Required"))
            .setView(box)
            .setNegativeButton(Str.p("إلغاء", "Cancel"), null)
            .create()
        dialog.show()
    }
}
