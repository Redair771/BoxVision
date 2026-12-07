package com.tushick.boxvision.diagnostics

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

data class DiagnosticReport(
  val id: String,
  val timestampMs: Long,
  val severity: String,
  val tag: String,
  val message: String,
  val stackTrace: String,
  val studioSnapshot: String,
  val breadcrumbs: List<String>
)

object CrashLogger {
  private const val MAX_BREADCRUMBS = 40
  private const val MAX_REPORTS = 50
  private const val REPORT_FILE_NAME = "crash_reports_v1.json"

  private val breadcrumbs = CopyOnWriteArrayList<String>()
  private val _reports = MutableStateFlow<List<DiagnosticReport>>(emptyList())
  val reports: StateFlow<List<DiagnosticReport>> = _reports.asStateFlow()

  @Volatile
  private var studioSnapshot: String = "Theme=02 | Quality=BALANCED"

  @Volatile
  private var appContext: Context? = null

  private val secretRegexes = listOf(
    Regex("AIza[0-9A-Za-z_-]{20,}"),
    Regex("sk-[0-9A-Za-z]{16,}"),
    Regex("nvapi-[0-9A-Za-z_-]{16,}"),
    Regex("Bearer\\s+[0-9A-Za-z._-]+", RegexOption.IGNORE_CASE)
  )

  fun init(context: Context) {
    appContext = context.applicationContext
    loadReports()
    val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
      record(
        severity = "FATAL",
        tag = "Uncaught:${thread.name}",
        message = throwable.message ?: throwable.javaClass.simpleName,
        throwable = throwable
      )
      previousHandler?.uncaughtException(thread, throwable)
    }
  }

  fun updateStudioSnapshot(snapshot: String) {
    studioSnapshot = redactSecrets(snapshot)
  }

  fun addBreadcrumb(action: String) {
    val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
    breadcrumbs.add("[$time] ${redactSecrets(action)}")
    while (breadcrumbs.size > MAX_BREADCRUMBS) {
      breadcrumbs.removeAt(0)
    }
  }

  fun record(
    severity: String = "ERROR",
    tag: String,
    message: String,
    throwable: Throwable? = null
  ) {
    val cleanMsg = redactSecrets(message)
    val cleanStack = redactSecrets(throwable?.stackTraceToString().orEmpty())
    val report = DiagnosticReport(
      id = "diag_${System.currentTimeMillis()}",
      timestampMs = System.currentTimeMillis(),
      severity = severity,
      tag = tag,
      message = cleanMsg,
      stackTrace = cleanStack,
      studioSnapshot = studioSnapshot,
      breadcrumbs = breadcrumbs.toList()
    )
    val updated = (listOf(report) + _reports.value).take(MAX_REPORTS)
    _reports.value = updated
    persistReports(updated)
  }

  fun clearAll() {
    _reports.value = emptyList()
    appContext?.let { ctx ->
      val file = File(File(ctx.filesDir, "diagnostics"), REPORT_FILE_NAME)
      if (file.exists()) file.delete()
    }
  }

  fun exportReportUri(context: Context, format: String): Uri? {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val ext = when (format.lowercase()) {
      "json" -> "json"
      "md", "markdown" -> "md"
      else -> "txt"
    }
    val outFile = File(dir, "boxvision_diagnostics_${System.currentTimeMillis()}.$ext")
    val content = buildExportText(ext)
    outFile.writeText(content)
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
  }

  fun redactSecrets(input: String): String {
    var result = input
    for (regex in secretRegexes) {
      result = result.replace(regex, "[REDACTED]")
    }
    return result
  }

  private fun buildExportText(ext: String): String {
    val items = _reports.value
    if (ext == "json") {
      val root = JSONObject()
      root.put("app", "BoxVision")
      root.put("device", "${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
      root.put("snapshot", studioSnapshot)
      root.put("reports", serializeList(items))
      return root.toString(2)
    }
    val sb = StringBuilder()
    sb.appendLine("# BoxVision Diagnostic Log")
    sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})")
    sb.appendLine("Snapshot: $studioSnapshot")
    sb.appendLine()
    if (items.isEmpty()) {
      sb.appendLine("No recorded issues.")
      sb.appendLine("Recent breadcrumbs:")
      breadcrumbs.forEach { sb.appendLine("- $it") }
    } else {
      items.forEach { r ->
        sb.appendLine("## [${r.severity}] ${r.tag} (${Date(r.timestampMs)})")
        sb.appendLine("Message: ${r.message}")
        sb.appendLine("Snapshot: ${r.studioSnapshot}")
        if (r.stackTrace.isNotBlank()) sb.appendLine(r.stackTrace.take(1500))
        sb.appendLine("Breadcrumbs:")
        r.breadcrumbs.forEach { sb.appendLine("  - $it") }
        sb.appendLine()
      }
    }
    return sb.toString()
  }

  private fun loadReports() {
    val ctx = appContext ?: return
    val file = File(File(ctx.filesDir, "diagnostics"), REPORT_FILE_NAME)
    if (!file.exists()) return
    runCatching {
      val arr = JSONArray(file.readText())
      val loaded = mutableListOf<DiagnosticReport>()
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val bc = mutableListOf<String>()
        o.optJSONArray("breadcrumbs")?.let { bArr ->
          for (j in 0 until bArr.length()) bc.add(bArr.optString(j))
        }
        loaded.add(
          DiagnosticReport(
            id = o.optString("id"),
            timestampMs = o.optLong("timestampMs"),
            severity = o.optString("severity", "ERROR"),
            tag = o.optString("tag"),
            message = o.optString("message"),
            stackTrace = o.optString("stackTrace"),
            studioSnapshot = o.optString("studioSnapshot"),
            breadcrumbs = bc
          )
        )
      }
      _reports.value = loaded
    }
  }

  private fun persistReports(items: List<DiagnosticReport>) {
    val ctx = appContext ?: return
    runCatching {
      val dir = File(ctx.filesDir, "diagnostics").apply { mkdirs() }
      val tmp = File(dir, "$REPORT_FILE_NAME.tmp")
      val dst = File(dir, REPORT_FILE_NAME)
      tmp.writeText(serializeList(items).toString(2))
      tmp.renameTo(dst)
    }
  }

  private fun serializeList(items: List<DiagnosticReport>): JSONArray =
    JSONArray().apply {
      items.forEach { r ->
        put(JSONObject().apply {
          put("id", r.id)
          put("timestampMs", r.timestampMs)
          put("severity", r.severity)
          put("tag", r.tag)
          put("message", r.message)
          put("stackTrace", r.stackTrace)
          put("studioSnapshot", r.studioSnapshot)
          put("breadcrumbs", JSONArray(r.breadcrumbs))
        })
      }
    }
}
