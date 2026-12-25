package com.wifish.app.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import java.lang.reflect.InvocationTargetException

/**
 * Bridge to the Shizuku app (moe.shizuku.privileged.api), which lets WiFish run
 * shell commands as the Android **shell user (uid 2000)** after a one-time ADB
 * activation — no root required.
 *
 * Shell-level execution is what unlocks full "burglar alarm" coverage on stock
 * Android: system `logcat` (SoftApManager/hostapd authentication failures with
 * client MAC + reason codes), `dumpsys wifi` connected-station lists, and full
 * neighbor/ARP tables are all readable by the shell user but sandboxed away
 * from normal apps.
 *
 * `Shizuku.newProcess` is private in Shizuku API 13.x (it was public in 12.2.0),
 * so process creation goes through reflection — the same workaround widely used
 * by shell apps (aShell/LADB-style). Everything here fails gracefully to
 * "unavailable" when Shizuku is absent, not running, or not authorized.
 */
object ShizukuBridge {

    private const val TAG = "ShizukuBridge"

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val REQUEST_CODE_PERMISSION = 1001

    @Volatile
    private var cachedAuthorized: Boolean? = null

    @Volatile
    private var cachedAuthorizedAtMs: Long = 0L

    fun isShizukuAppInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun isRunning(): Boolean {
        return try {
            rikka.shizuku.Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun isAuthorized(forceRefresh: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        val cached = cachedAuthorized
        if (!forceRefresh && cached != null && now - cachedAuthorizedAtMs < 10_000L) {
            return cached
        }
        val result = try {
            isRunning() &&
                rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        cachedAuthorized = result
        cachedAuthorizedAtMs = System.currentTimeMillis()
        return result
    }

    fun requestPermission() {
        try {
            rikka.shizuku.Shizuku.requestPermission(REQUEST_CODE_PERMISSION)
        } catch (e: Throwable) {
            Log.w(TAG, "Shizuku permission request failed: ${e.message}")
        }
    }

    fun openShizukuApp(context: Context): Boolean {
        val intent = try {
            context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        } catch (_: Exception) {
            null
        } ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Creates a process as the shell user via reflective `Shizuku.newProcess`.
     * Returns a [Process] (ShizukuRemoteProcess) suitable for the shared
     * drain/timeout machinery in [RootShellExecutor], or null when unavailable.
     */
    fun newProcess(cmd: Array<String>, env: Array<String>? = null, dir: String? = null): Process? {
        return try {
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val method = clazz.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val result = method.invoke(null, cmd, env, dir)
            result as? Process
        } catch (e: InvocationTargetException) {
            Log.w(TAG, "Shizuku newProcess failed: ${e.targetException?.message}")
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun statusDetail(context: Context): String {
        return when {
            !isShizukuAppInstalled(context) -> "Shizuku app not installed"
            !isRunning() -> "Shizuku installed but not running (start it once via ADB)"
            !isAuthorized() -> "Shizuku running — permission not granted yet"
            else -> "Shizuku authorized (shell-level capture active)"
        }
    }
}
