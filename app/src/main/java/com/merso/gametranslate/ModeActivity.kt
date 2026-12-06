package com.merso.gametranslate

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import com.merso.gametranslate.Ui.dp

class ModeActivity : Activity() {

    private var activationShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Paid versions require activation before any app feature can
        // be used. Refresh the remote license config, re-check the
        // stored activation with the license server, and block entry
        // until this device is activated.
        LicenseGate.refreshAsync(this) { locked ->
            if (locked && !isFinishing && !isDestroyed) showActivationScreen()
        }
        LicenseGate.revalidateAsync(this) { locked ->
            if (isFinishing || isDestroyed) return@revalidateAsync
            if (!locked && activationShown) recreate()
            else if (locked && !activationShown) showActivationScreen()
        }
        if (LicenseGate.isLocked(this)) {
            showActivationScreen()
            return
        }

        val root = Ui.screenRoot(this)
        root.gravity = Gravity.CENTER_HORIZONTAL

        val logo = ImageView(this).apply {
            val id = resources.getIdentifier("logo", "drawable", packageName)
            if (id != 0) setImageResource(id)
            layoutParams = LinearLayout.LayoutParams(dp(150), dp(150)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(30)
            }
        }
        root.addView(logo)

        root.addView(TextView(this).apply {
            text = Str.p("مرسو للترجمة", "Merso Translator")
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = Str.p("هترجم إزاي النهاردة؟", "How will you translate today?")
            textSize = 16f
            setTextColor(Color.parseColor(Ui.SUB))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(18))
        })

        val rpCard = Ui.card(this)
        rpCard.addView(TextView(this).apply {
            text = "🎮"
            textSize = 40f
            gravity = Gravity.CENTER
        })
        rpCard.addView(Ui.primaryButton(this, Str.p("ريموت بلاي", "Remote Play")).apply {
            setOnClickListener {
                val fullyPaired = Prefs.code(this@ModeActivity).length >= 4 &&
                    Prefs.pinVerified(this@ModeActivity) && Prefs.registKey(this@ModeActivity).isNotEmpty()
                when {
                    Prefs.screenSetupDone(this@ModeActivity) && Prefs.consoleSetupDone(this@ModeActivity) && fullyPaired -> {
                        // Fully paired: straight to the stream step.
                        startActivity(Intent(this@ModeActivity, RemotePlayActivity::class.java).apply {
                            putExtra("to_stream_step", true)
                        })
                        finish()
                    }
                    !Prefs.screenSetupDone(this@ModeActivity) -> {
                        // First Remote Play run: pick the TV type and see its setup guide first.
                        startActivity(Intent(this@ModeActivity, ScreenTypeActivity::class.java))
                    }
                    !Prefs.consoleSetupDone(this@ModeActivity) -> {
                        // TV type done, console type still pending.
                        startActivity(Intent(this@ModeActivity, ConsoleTypeActivity::class.java))
                    }
                    else -> {
                        // Guides done but pairing incomplete: resume the pairing wizard.
                        startActivity(Intent(this@ModeActivity, SetupWizardActivity::class.java))
                    }
                }
            }
        })
        rpCard.addView(Ui.bodyText(this, Str.p("الترجمة توصل للتلفزيون وانت بتلعب من مكانك", "Translations reach the TV while you play from your couch"), 14f, Ui.MUTED).apply {
            gravity = Gravity.CENTER
        })
        root.addView(rpCard)

        val camCard = Ui.card(this)
        camCard.addView(TextView(this).apply {
            text = "📷"
            textSize = 40f
            gravity = Gravity.CENTER
        })
        camCard.addView(Ui.primaryButton(this, Str.p("ترجمة عن طريق كاميرا الفون", "Translate with Phone Camera")).apply {
            setOnClickListener { openCamera() }
        })
        camCard.addView(Ui.bodyText(this, Str.p("وجّه الكاميرا على الشاشة والترجمة هتظهر على تليفونك", "Point the camera at the screen and translations appear on your phone"), 14f, Ui.MUTED).apply {
            gravity = Gravity.CENTER
        })
        root.addView(camCard)

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        Ui.animateChildren(root)
    }

    /** Blocking activation screen shown while the license gate is ON. */
    private fun showActivationScreen() {
        activationShown = true
        val root = Ui.screenRoot(this)
        root.gravity = Gravity.CENTER_HORIZONTAL

        val logo = ImageView(this).apply {
            val id = resources.getIdentifier("logo", "drawable", packageName)
            if (id != 0) setImageResource(id)
            layoutParams = LinearLayout.LayoutParams(dp(150), dp(150)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(30)
            }
        }
        root.addView(logo)

        root.addView(TextView(this).apply {
            text = Str.p("التفعيل مطلوب", "Activation Required")
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(6))
        })
        root.addView(Ui.bodyText(
            this,
            Str.p(
                "النسخة دي محتاجة تفعيل عشان الترجمة تشتغل. دخّل كود التفعيل اللي وصلك بعد الشراء.",
                "This version needs activation before translation can work. Enter the activation code you received after purchase."
            ),
            15f, Ui.MUTED
        ).apply { gravity = Gravity.CENTER })

        val card = Ui.card(this)
        card.addView(Ui.primaryButton(this, Str.p("فتح بوت التفعيل", "Open Activation Bot")).apply {
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/MersoTranslatorBot")))
                } catch (_: Exception) {}
            }
        })
        val codeInput = Ui.inputField(this, Str.p("كود التفعيل", "Activation code"), number = false).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        card.addView(codeInput)
        val status = Ui.bodyText(this, "", 14f, "#FF6B6B").apply { gravity = Gravity.CENTER }
        card.addView(status)
        card.addView(Ui.primaryButton(this, Str.p("تفعيل", "Activate")).apply {
            setOnClickListener {
                val code = codeInput.text.toString()
                if (code.isBlank()) {
                    status.text = Str.p("دخّل كود التفعيل الأول", "Enter your activation code first")
                    return@setOnClickListener
                }
                isEnabled = false
                status.text = Str.p("بنفعّل…", "Activating…")
                LicenseGate.activate(this@ModeActivity, code) { ok ->
                    if (ok) {
                        Toast.makeText(
                            this@ModeActivity,
                            Str.p("اتفعّل بنجاح ✓", "Activated successfully ✓"),
                            Toast.LENGTH_LONG
                        ).show()
                        recreate()
                    } else {
                        isEnabled = true
                        status.text = Str.p(
                            "الكود مش صحيح أو مفيش اتصال، جرّب تاني",
                            "Invalid code or no connection, please try again"
                        )
                    }
                }
            }
        })
        root.addView(card)

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        Ui.animateChildren(root)
    }

    private fun openCamera() {
        if (!ActivationUi.requireActivation(this) { openCamera() }) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 21)
        } else {
            startActivity(Intent(this, CameraActivity::class.java))
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 21 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(this, CameraActivity::class.java))
        }
    }

    override fun onBackPressed() {
        android.app.AlertDialog.Builder(this)
            .setTitle(Str.p("خروج من البرنامج؟", "Exit the app?"))
            .setMessage(Str.p("متأكد إنك عايز تطلع من البرنامج؟", "Are you sure you want to exit?"))
            .setPositiveButton(Str.p("خروج", "Exit")) { _, _ -> finishAffinity() }
            .setNegativeButton(Str.p("إلغاء", "Cancel"), null)
            .show()
    }
}
