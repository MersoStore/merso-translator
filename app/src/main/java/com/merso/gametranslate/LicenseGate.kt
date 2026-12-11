package com.merso.gametranslate

import android.content.Context
import android.os.Build
import android.os.Handler
import android.provider.Settings
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Remote license gate (bridge-update mechanism).
 *
 * The app fetches a tiny remote config (gate.json). While the gate is
 * OFF the app behaves exactly as before. When the gate is flipped ON
 * remotely, devices that have not activated are blocked from the
 * translation flows until they enter a valid activation code.
 *
 * Fail-open by design: if the config cannot be fetched and nothing
 * is cached yet, the gate stays OFF.
 *
 * The activation endpoint is dynamic: gate.json may carry a
 * "licenseUrl"; activation posts to that URL when present.
 */
object LicenseGate {

    private const val TAG = "LicenseGate"

    const val GATE_URL = "https://mersostore.github.io/merso-translator-page/gate.json"

    /** First paid version: from here on the app works only after activation. */
    private const val PAID_MIN_VERSION_CODE = 81L

    /** Fallback activation endpoint if gate.json has not been cached yet. */
    private const val DEFAULT_LICENSE_URL = "https://script.google.com/macros/s/AKfycbyYJMi-tVbPre4eIyGVnXNP24mseuGC-iWVfvIIHPSI3-zqixq7A7d6QA4Yfbl-hxKbqw/exec"

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("merso", Context.MODE_PRIVATE)

    /** Hardware-derived stable id (ANDROID_ID hash); null when unavailable. */
    private fun androidAid(ctx: Context): String? {
        val androidId = try {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
        } catch (_: Exception) {
            ""
        }
        if (androidId.isBlank() || androidId == "9774d56d682e549c") return null
        return "aid-" + sha256(androidId + "|" + ctx.packageName)
    }

    /** Stable device id used for license binding; survives uninstall/reinstall. */
    fun stableDeviceId(ctx: Context): String {
        androidAid(ctx)?.let { return it }
        val sp = prefs(ctx)
        val stored = sp.getString("license_device_id", "") ?: ""
        if (stored.isNotBlank()) return stored
        val id = UUID.randomUUID().toString()
        sp.edit().putString("license_device_id", id).apply()
        return id
    }

    fun deviceId(ctx: Context): String = stableDeviceId(ctx)

    fun currentVersionCode(ctx: Context): Long {
        return try {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode
            else @Suppress("DEPRECATION") info.versionCode.toLong()
        } catch (_: Exception) {
            0L
        }
    }

    private fun deviceInfo(ctx: Context): JSONObject {
        val info = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        } catch (_: Exception) {
            null
        }
        return JSONObject()
            .put("manufacturer", Build.MANUFACTURER ?: "")
            .put("brand", Build.BRAND ?: "")
            .put("model", Build.MODEL ?: "")
            .put("device", Build.DEVICE ?: "")
            .put("product", Build.PRODUCT ?: "")
            .put("hardware", Build.HARDWARE ?: "")
            .put("android", Build.VERSION.RELEASE ?: "")
            .put("sdk", Build.VERSION.SDK_INT)
            .put("appVersionName", info?.versionName ?: "")
            .put("appVersionCode", currentVersionCode(ctx))
            .put("locale", Locale.getDefault().toLanguageTag())
            .put("timezone", TimeZone.getDefault().id ?: "")
    }

    /**
     * Activation counts only when it is bound to THIS device. A copied
     * preferences file from another phone carries a different bound id
     * and is rejected here.
     */
    fun isActivated(ctx: Context): Boolean {
        val sp = prefs(ctx)
        if (!sp.getBoolean("gate_activated", false)) return false
        if ((sp.getString("gate_code_hash", "") ?: "").isBlank()) return false
        val bound = sp.getString("gate_activation_device_id", "") ?: ""
        return bound.isNotBlank() && bound == stableDeviceId(ctx)
    }

    private fun cachedGateOn(ctx: Context): Boolean = prefs(ctx).getBoolean("gate_cached_on", false)

    private fun cachedMinVersion(ctx: Context): Long = prefs(ctx).getLong("gate_min_version", 0L)

    private fun cachedLicenseUrl(ctx: Context): String = prefs(ctx).getString("gate_license_url", "") ?: ""

    /** Effective gate state from cache. Fail-open when unknown. */
    fun gateOn(ctx: Context): Boolean {
        return cachedGateOn(ctx) && currentVersionCode(ctx) >= cachedMinVersion(ctx)
    }

    /** 1-day free trial: 24h of full use from first launch (server-side). */
    const val TRIAL_MS = 24L * 60 * 60 * 1000

    /** Remaining trial time in ms, computed from the last server check. */
    fun trialRemainingMs(ctx: Context): Long {
        val sp = prefs(ctx)
        val remaining = sp.getLong("trial_remaining_ms", 0L)
        val checkedAt = sp.getLong("trial_checked_at", 0L)
        if (remaining <= 0L || checkedAt <= 0L) return 0L
        return (remaining - (System.currentTimeMillis() - checkedAt)).coerceAtLeast(0L)
    }

    /** True when a trial was checked before and has since run out. */
    fun trialExpired(ctx: Context): Boolean {
        val sp = prefs(ctx)
        return sp.getLong("trial_checked_at", 0L) > 0L && trialRemainingMs(ctx) <= 0L
    }

    fun isTrialActive(ctx: Context): Boolean = trialRemainingMs(ctx) > 0L

    /** Human-readable remaining trial time, e.g. "5 ساعة و 12 دقيقة". */
    fun trialRemainingText(ctx: Context): String {
        val ms = trialRemainingMs(ctx)
        val hours = ms / 3600000L
        val mins = (ms % 3600000L) / 60000L
        return if (hours > 0) Str.p(
            "متبقّي $hours ساعة و $mins دقيقة",
            "$hours h $mins m left"
        ) else Str.p("متبقّي $mins دقيقة", "$mins m left")
    }

    /** True when translation flows must be blocked. */
    fun isLocked(ctx: Context): Boolean {
        if (isActivated(ctx)) return false
        if (isTrialActive(ctx)) return false
        return gateOn(ctx) || currentVersionCode(ctx) >= PAID_MIN_VERSION_CODE
    }

    /**
     * Fetch gate.json in the background and cache it. [onChanged] runs
     * on the main thread with the (possibly unchanged) locked state.
     * Network failure keeps the cached state (fail-open with no cache).
     */
    fun refreshAsync(ctx: Context, onChanged: (locked: Boolean) -> Unit) {
        val appCtx = ctx.applicationContext
        exec.execute {
            try {
                val conn = URL(GATE_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MersoTranslator")
                conn.setRequestProperty("Accept", "application/json")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val json = JSONObject(body.trim())
                val on = json.optString("gate", "off").equals("on", ignoreCase = true)
                val minV = json.optLong("minVersionCode", 0L)
                val licenseUrl = json.optString("licenseUrl", "").trim()
                prefs(appCtx).edit()
                    .putBoolean("gate_cached_on", on)
                    .putLong("gate_min_version", minV)
                    .putString("gate_license_url", licenseUrl)
                    .apply()
                Log.d(TAG, "gate fetched: on=$on minVersionCode=$minV")
            } catch (e: Exception) {
                Log.w(TAG, "gate fetch failed, keeping cached state: $e")
            }
            val locked = isLocked(appCtx)
            main.post { onChanged(locked) }
        }
    }

    private fun sha256(s: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun persistActivation(ctx: Context, code: String, deviceUsed: String) {
        prefs(ctx).edit()
            .putBoolean("gate_activated", true)
            .putString("gate_code_hash", sha256(code.trim().uppercase()))
            .putString("gate_activation_device_id", deviceUsed)
            .putString("license_device_id", deviceUsed)
            .putLong("gate_last_check", System.currentTimeMillis())
            .apply()
    }

    private fun persistActivationHash(ctx: Context, hash: String, deviceUsed: String) {
        prefs(ctx).edit()
            .putBoolean("gate_activated", true)
            .putString("gate_code_hash", hash)
            .putString("gate_activation_device_id", deviceUsed)
            .putString("license_device_id", deviceUsed)
            .putLong("gate_last_check", System.currentTimeMillis())
            .apply()
    }

    private fun clearActivation(ctx: Context) {
        prefs(ctx).edit()
            .putBoolean("gate_activated", false)
            .remove("gate_code_hash")
            .remove("gate_activation_device_id")
            .remove("gate_last_check")
            .apply()
    }

    /**
     * Re-check the stored activation against the license server using
     * the code hash (the code itself is never stored). A code bound to
     * a legacy per-install id is rebound to the stable device id.
     * Network failure keeps the local state; an explicit server
     * rejection (revoked / invalid / bound elsewhere) clears it.
     * Callback receives the locked state on the main thread.
     */
    fun revalidateAsync(ctx: Context, onDone: (locked: Boolean) -> Unit) {
        val appCtx = ctx.applicationContext
        val sp = prefs(appCtx)
        val hash = sp.getString("gate_code_hash", "") ?: ""
        if (!sp.getBoolean("gate_activated", false) || hash.isBlank()) {
            restoreAsync(appCtx, onDone)
            return
        }
        val lastCheck = sp.getLong("gate_last_check", 0L)
        if (isActivated(appCtx) && System.currentTimeMillis() - lastCheck < 24L * 60 * 60 * 1000) {
            onDone(false)
            return
        }
        val base = cachedLicenseUrl(appCtx).ifBlank { DEFAULT_LICENSE_URL }
        val stable = stableDeviceId(appCtx)
        val legacy = sp.getString("license_device_id", "") ?: ""
        exec.execute {
            var explicitReject = false
            var serverOk = false
            try {
                val q = "action=checkhash&hash=" + URLEncoder.encode(hash, "UTF-8") +
                    "&device=" + URLEncoder.encode(stable, "UTF-8") +
                    "&legacyDevice=" + URLEncoder.encode(legacy, "UTF-8") +
                    "&info=" + URLEncoder.encode(deviceInfo(appCtx).toString(), "UTF-8")
                val sep = if (base.contains("?")) "&" else "?"
                val conn = URL("$base$sep$q").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "MersoTranslator-License")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val json = JSONObject(body.trim())
                serverOk = json.optBoolean("ok", false)
                val reason = json.optString("reason", "")
                explicitReject = !serverOk && (reason == "revoked" || reason == "invalid" || reason == "used")
            } catch (e: Exception) {
                Log.w(TAG, "revalidation failed, keeping local state: $e")
            }
            if (serverOk) {
                prefs(appCtx).edit()
                    .putBoolean("gate_activated", true)
                    .putString("gate_activation_device_id", stable)
                    .putString("license_device_id", stable)
                    .putLong("gate_last_check", System.currentTimeMillis())
                    .apply()
            } else if (explicitReject) {
                clearActivation(appCtx)
            }
            val locked = isLocked(appCtx)
            main.post { onDone(locked) }
        }
    }

    /**
     * Restore an activation that is still bound to this stable device id
     * after clear-data/reinstall. The server returns only the code hash;
     * network failure or no bound code keeps the current locked/trial state.
     */
    private fun restoreAsync(ctx: Context, onDone: (locked: Boolean) -> Unit) {
        val base = cachedLicenseUrl(ctx).ifBlank { DEFAULT_LICENSE_URL }
        val stable = stableDeviceId(ctx)
        exec.execute {
            try {
                val q = "action=restore&device=" + URLEncoder.encode(stable, "UTF-8") +
                    "&info=" + URLEncoder.encode(deviceInfo(ctx).toString(), "UTF-8")
                val sep = if (base.contains("?")) "&" else "?"
                val conn = URL("$base$sep$q").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "MersoTranslator-License")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val json = JSONObject(body.trim())
                val restoredHash = json.optString("hash", "").trim().lowercase()
                if (json.optBoolean("ok", false) && restoredHash.matches(Regex("[0-9a-f]{64}"))) {
                    persistActivationHash(ctx, restoredHash, stable)
                }
            } catch (e: Exception) {
                Log.w(TAG, "activation restore failed, keeping local state: $e")
            }
            val locked = isLocked(ctx)
            main.post { onDone(locked) }
        }
    }

    /**
     * Check the 1-day trial with the license server. The server records
     * the first-seen time per stable device id, so uninstall/reinstall
     * cannot restart the trial. On network failure the cached result is
     * kept; with no cache the trial stays inactive (fail-closed, same as
     * the paid gate). Callback receives the trial state on the main thread.
     */
    fun checkTrialAsync(ctx: Context, onDone: (trialActive: Boolean) -> Unit) {
        val appCtx = ctx.applicationContext
        if (isActivated(appCtx)) {
            onDone(false)
            return
        }
        val base = cachedLicenseUrl(appCtx).ifBlank { DEFAULT_LICENSE_URL }
        val device = stableDeviceId(appCtx)
        exec.execute {
            if (isActivated(appCtx)) {
                main.post { onDone(false) }
                return@execute
            }
            var active = isTrialActive(appCtx)
            try {
                val q = "action=trial&device=" + URLEncoder.encode(device, "UTF-8")
                val sep = if (base.contains("?")) "&" else "?"
                val conn = URL("$base$sep$q").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "MersoTranslator-License")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val json = JSONObject(body.trim())
                if (json.optBoolean("ok", false)) {
                    val remaining = json.optLong("remainingMs", 0L)
                    prefs(appCtx).edit()
                        .putLong("trial_remaining_ms", remaining)
                        .putLong("trial_checked_at", System.currentTimeMillis())
                        .apply()
                    active = remaining > 0L
                    Log.d(TAG, "trial check: active=$active remainingMs=$remaining")
                }
            } catch (e: Exception) {
                Log.w(TAG, "trial check failed, keeping cached state: $e")
            }
            main.post { onDone(active) }
        }
    }

    /**
     * Try to activate [code]. Callback on the main thread:
     * true = activated, false = rejected/unreachable.
     * An already-activated device is never locked out by this call.
     */
    fun activate(ctx: Context, code: String, onResult: (Boolean) -> Unit) {
        val appCtx = ctx.applicationContext
        val clean = code.trim().uppercase()
        if (clean.isEmpty()) {
            onResult(false)
            return
        }
        val base = cachedLicenseUrl(appCtx).ifBlank { DEFAULT_LICENSE_URL }
        val deviceUsed = stableDeviceId(appCtx)
        exec.execute {
            var ok = false
            try {
                val q = "action=activate&code=" + URLEncoder.encode(clean, "UTF-8") +
                    "&device=" + URLEncoder.encode(deviceUsed, "UTF-8") +
                    "&info=" + URLEncoder.encode(deviceInfo(appCtx).toString(), "UTF-8")
                val sep = if (base.contains("?")) "&" else "?"
                val conn = URL("$base$sep$q").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "MersoTranslator-License")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val json = JSONObject(body.trim())
                ok = json.optBoolean("ok", false) || json.optBoolean("activated", false)
            } catch (e: Exception) {
                Log.w(TAG, "activation failed: $e")
            }
            if (ok) persistActivation(appCtx, clean, deviceUsed)
            main.post { onResult(ok) }
        }
    }
}
