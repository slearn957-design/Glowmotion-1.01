package com.example

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

class GlowmotionApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeCrashReport(this, thread, throwable)
            } catch (_: Throwable) {
                // Never suppress or replace the original crash
            } finally {
                if (previousHandler != null) {
                    previousHandler.uncaughtException(thread, throwable)
                } else {
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            try {
                com.example.utils.MediaPipeCutoutEngine.invalidatePreviewSession()
            } catch (_: Throwable) {}
            try {
                com.example.utils.CutoutSegmentationHelper.clearAspectRatioCache(null)
            } catch (_: Throwable) {}
        } else if (level >= 10) {
            try {
                com.example.utils.MediaPipeCutoutEngine.releaseFeatureCachesKeepSession()
            } catch (_: Throwable) {}
        }
    }

    companion object {
        const val CRASH_FILE_NAME = "last_crash.txt"

        fun crashReportFile(context: Context): File =
            File(context.filesDir, CRASH_FILE_NAME)

        fun readCrashReport(context: Context): String? {
            return try {
                val file = crashReportFile(context)
                if (file.exists() && file.length() > 0L) file.readText() else null
            } catch (_: Throwable) {
                null
            }
        }

        fun clearCrashReport(context: Context): Boolean {
            return try {
                val file = crashReportFile(context)
                !file.exists() || file.delete()
            } catch (_: Throwable) {
                false
            }
        }

        fun buildCrashReportText(context: Context, thread: Thread, throwable: Throwable): String {
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
            val sw = StringWriter()
            PrintWriter(sw).use { pw ->
                throwable.printStackTrace(pw)
            }

            val abis = Build.SUPPORTED_ABIS?.joinToString(", ").orEmpty().ifBlank { "unknown" }
            val primaryAbi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "unknown"
            val memSummary = try {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                if (am != null) {
                    am.getMemoryInfo(memInfo)
                    val availMb = memInfo.availMem / (1024L * 1024L)
                    val totalMb = memInfo.totalMem / (1024L * 1024L)
                    "${availMb} MB free / ${totalMb} MB total (lowMemory=${memInfo.lowMemory})"
                } else {
                    "unavailable"
                }
            } catch (_: Throwable) {
                "unavailable"
            }

            val rt = Runtime.getRuntime()
            val heapFreeMb = (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024L * 1024L)
            val heapMaxMb = rt.maxMemory() / (1024L * 1024L)

            return buildString {
                appendLine("=== GLOWMOTION CRASH REPORT ===")
                appendLine("Timestamp: $timestamp")
                appendLine("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) [${BuildConfig.BUILD_TYPE}]")
                appendLine("Package: ${context.packageName}")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("Android Version: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("Primary ABI: $primaryAbi")
                appendLine("Supported ABIs: $abis")
                appendLine("Free System RAM: $memSummary")
                appendLine("App Heap: ${heapFreeMb} MB available / ${heapMaxMb} MB max")
                appendLine("Thread: ${thread.name} (id=${thread.id})")
                appendLine()
                appendLine("--- STACK TRACE ---")
                appendLine(sw.toString())
            }
        }

        fun writeCrashReport(context: Context, thread: Thread, throwable: Throwable) {
            val report = buildCrashReportText(context, thread, throwable)
            val file = crashReportFile(context)
            file.parentFile?.mkdirs()
            file.writeText(report)
        }
    }
}
