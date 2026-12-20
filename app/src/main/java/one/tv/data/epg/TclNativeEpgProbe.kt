package one.tv

import android.content.Context
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.text.Normalizer
import java.time.Instant
import java.util.Locale
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Read-only diagnostic for the currently tuned Sant Cugat DVB channel.
 * No channel changes, provider writes, privilege changes or guide imports.
 */
class TclNativeEpgProbe {
    private val worker = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "OneEpgNative").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private val generation = AtomicLong()
    private var activeId: Long? = null
    private var pending: ScheduledFuture<*>? = null

    @Synchronized
    fun schedule(context: Context, input: String, id: Long, name: String, serviceId: Int) {
        if (worker.isShutdown || !input.startsWith("com.tcl.tvinput/") || !isTarget(name)) return
        if (activeId == id) return
        cancel()
        activeId = id
        val token = generation.get()
        val app = context.applicationContext
        Log.i(TAG, "Scheduled channel=" + name + " androidId=" + id + " serviceId=" + serviceId)
        queue(app, token, 1, 5)
    }

    @Synchronized
    private fun queue(context: Context, token: Long, attempt: Int, delay: Long) {
        if (worker.isShutdown || !active(token)) return
        pending = worker.schedule({
            if (active(token) && !read(context, token, attempt) && attempt == 1) {
                queue(context, token, 2, 13)
            }
        }, delay, TimeUnit.SECONDS)
    }

    @Synchronized
    fun cancel() {
        generation.incrementAndGet()
        pending?.cancel(false)
        pending = null
        activeId = null
    }

    @Synchronized
    fun close() {
        cancel()
        worker.shutdown()
    }

    private fun active(token: Long) = generation.get() == token

    private fun read(context: Context, token: Long, attempt: Int): Boolean {
        var stage = "channel manager"
        try {
            if (!active(token)) return true
            val channels = manager(context, "TTvChannelManager")
            val channel = channels.javaClass.getMethod("getCurrentProgramInfo").invoke(channels)
                ?: return empty(token, "No current native channel")
            val name = field(channel, "programName") as? String ?: ""
            val index = number(channel, "index").toInt()
            if (!active(token)) return true
            Log.i(TAG, "Attempt " + attempt + ": nativeName=" + clean(name, 100) + " nativeIndex=" + index)
            if (!isTarget(name) || index < 0) return empty(token, "Native channel does not match Sant Cugat; no events queried")
            if (field(channel, "isLock") != false) return empty(token, "Locked channel; no events queried", true)

            stage = "EPG manager"
            if (!active(token)) return true
            val epg = manager(context, "TTvEpgManager")
            val type = epg.javaClass
            val now = System.currentTimeMillis()
            var valid = 0

            stage = "present/following"
            val pf = sequenceOf("getPresentFollowingEventInfoEx", "getPresentFollowingEventInfo")
                .mapNotNull { methodName ->
                    type.methods.firstOrNull {
                        it.name == methodName && it.parameterTypes.size == 3 &&
                            it.parameterTypes[0] == java.lang.Integer.TYPE &&
                            it.parameterTypes[1] == java.lang.Boolean.TYPE &&
                            it.parameterTypes[2].isEnum
                    }
                }.firstOrNull()
            if (pf != null) {
                val detail = pf.parameterTypes[2].enumConstants.firstOrNull {
                    (it as Enum<*>).name == "EN_TCL_DETAIL"
                }
                if (detail != null) {
                    for (present in listOf(true, false)) {
                        if (!active(token)) return true
                        val wrapper = pf.invoke(epg, index, present, detail)
                        val event = wrapper?.let { field(it, "epgEventInfo") }
                        if (logEvent(token, if (present) "CURRENT" else "NEXT", event, index, now)) valid++
                    }
                } else Log.w(TAG, "Detailed description enum unavailable")
            } else Log.w(TAG, "Present/following API unavailable")

            stage = "event count"
            if (!active(token)) return true
            val from = now - 2 * HOUR
            val to = now + 24 * HOUR
            val count = (type.getMethod("getEventCount", java.lang.Integer.TYPE,
                java.lang.Long.TYPE, java.lang.Long.TYPE)
                .invoke(epg, index, from, to) as Number).toInt()
            if (!active(token)) return true
            Log.i(TAG, "Event count=" + count + " nativeIndex=" + index)
            if (count > 0) {
                stage = "event list"
                val args = arrayOf(java.lang.Integer.TYPE, java.lang.Long.TYPE,
                    java.lang.Long.TYPE, java.lang.Integer.TYPE)
                val method = try {
                    type.getMethod("getEventInfoEx", *args)
                } catch (_: NoSuchMethodException) {
                    type.getMethod("getEventInfo", *args)
                }
                if (!active(token)) return true
                val result = method.invoke(epg, index, from, to, count.coerceAtMost(128))
                val events: Iterable<*> = when (result) {
                    is Array<*> -> result.asIterable()
                    is Iterable<*> -> result
                    else -> {
                        Log.w(TAG, "Unexpected event list type=" + result?.javaClass?.name)
                        emptyList<Any>()
                    }
                }
                for (event in events.take(128)) {
                    if (!active(token)) return true
                    if (logEvent(token, "SCHEDULE", event, index, now)) valid++
                }
            }
            if (active(token)) Log.i(TAG, "Result: verified event records=" + valid + " attempt=" + attempt)
            return valid > 0
        } catch (failure: Exception) {
            val cause = (failure as? InvocationTargetException)?.targetException ?: failure
            if (active(token)) Log.w(TAG, "Stopped at " + stage + ": " + cause.javaClass.simpleName +
                " " + clean(cause.message.orEmpty(), 250))
            // Do not retry denied or incompatible vendor calls.
            return true
        } catch (failure: LinkageError) {
            if (active(token)) Log.w(TAG, "Vendor library unavailable at " + stage + ": " + failure.javaClass.simpleName)
            return true
        }
    }

    private fun manager(context: Context, simpleName: String): Any {
        val type = Class.forName("com.tcl.tvmanager." + simpleName, false, context.classLoader)
        return requireNotNull(type.getMethod("getInstance", Context::class.java).invoke(null, context))
    }

    private fun logEvent(token: Long, label: String, event: Any?, index: Int, now: Long): Boolean {
        if (!active(token)) return false
        if (event == null) {
            Log.i(TAG, label + ": no event")
            return false
        }
        val channel = number(event, "channelIndex").toInt()
        val start = number(event, "startTime").toLong()
        val end = number(event, "endTime").toLong()
        val id = number(event, "eventId").toInt()
        val title = clean(field(event, "name") as? String ?: "", 200)
        val description = clean(field(event, "description") as? String ?: "", 300)
        val valid = channel == index && title.isNotBlank() && validInterval(start, end, now)
        if (!active(token)) return false
        Log.i(TAG, label + " valid=" + valid + " index=" + channel + " id=" + id +
            " startMs=" + start + " endMs=" + end +
            (if (valid) " utc=" + Instant.ofEpochMilli(start) + "–" + Instant.ofEpochMilli(end) else "") +
            " title=" + title + " description=" + description)
        return valid
    }

    private fun empty(token: Long, message: String, terminal: Boolean = false): Boolean {
        if (active(token)) Log.i(TAG, message)
        return terminal
    }

    private fun field(value: Any, name: String): Any? = value.javaClass.getField(name).get(value)
    private fun number(value: Any, name: String): Number = field(value, name) as Number

    companion object {
        private const val TAG = "OneEpgNative"
        private const val HOUR = 3_600_000L

        internal fun isTarget(name: String): Boolean {
            val key = Normalizer.normalize(name, Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]"), "")
                .replace(Regex("(uhd|hd|sd)$"), "")
            return key in setOf("tvsantcugat", "santcugat", "televisiosantcugat")
        }

        internal fun validInterval(start: Long, end: Long, now: Long): Boolean =
            start >= now - 48 * HOUR && start <= now + 48 * HOUR &&
                end > start && end <= now + 72 * HOUR

        private fun clean(value: String, limit: Int) =
            value.replace(Regex("[\\p{Cntrl}]+"), " ").trim().take(limit)
    }
}
