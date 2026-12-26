package ru.e2tv

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import ru.sberdevices.common.coroutines.CoroutineDispatchers
import ru.sberdevices.messaging.MessageId
import ru.sberdevices.messaging.MessageName
import ru.sberdevices.messaging.Messaging
import ru.sberdevices.messaging.MessagingFactory
import ru.sberdevices.messaging.Payload
import ru.sberdevices.messaging.StateLevel
import ru.sberdevices.services.appstate.AppStateManagerFactory
import ru.sberdevices.services.appstate.AppStateProvider
import ru.sberdevices.services.appstate.AppStateRequestManager
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * Support Salyut assistant commands on Sber TVs and boxes plus standard system pause/resume controls.
 * Only system controls work without Sber. Errors here must never interrupt playback.
 */
class Voice(ctx: Context, private val prefs: SharedPreferences, private val host: Host) {
    interface Host {
        /** Report screen state on main thread for every assistant utterance. */
        fun voiceState(): JSONObject
        /** stop, continue, next, prev, start, rewind (sec is position in seconds), up, down, left, right. */
        fun voice(cmd: String, sec: Long?)
        /** Full speech transcript forwarded by Sber Studio scenario (voice directory) when Salyut cannot parse it. */
        fun said(text: String)
    }

    private val ui = Handler(Looper.getMainLooper())
    private fun note(s: String) { Log.i("E2TV", "голос: $s") }
    private fun send(cmd: String, sec: Long? = null) { ui.post { host.voice(cmd, sec) } }

    // --- Salyut -------------------------------------------------------------

    /** Is Salyut installed? */
    val sber: Boolean
    private var messaging: Messaging? = null
    private var state: AppStateRequestManager? = null

    private val listener = object : Messaging.Listener {
        override fun onMessage(messageId: MessageId, payload: Payload) { note("команда ${payload.data.take(400)}"); command(payload.data) }
        override fun onError(messageId: MessageId, throwable: Throwable) = note("ошибка ${throwable.javaClass.simpleName} ${throwable.message}")
        override fun onNavigationCommand(payload: Payload) { note("движение ${payload.data.take(400)}"); command(payload.data) }
    }

    init {
        val app = ctx.applicationContext
        sber = try { ctx.packageManager.getPackageInfo("ru.sberdevices.services", 0); true } catch (e: android.content.pm.PackageManager.NameNotFoundException) { false }
        if (sber) try {
            messaging = MessagingFactory.create(app).also { it.addListener(listener) }
            state = AppStateManagerFactory.createRequestManager(app, CoroutineDispatchers.Default).also { it.setProvider(AppStateProvider { ask() }) }
            note("Салют подключён")
        } catch (e: Throwable) { note("Салют не подключился: $e") }
    }

    /** Respond on main thread to requests from assistant thread within half a second. */
    private fun ask(): String {
        val t = FutureTask { host.voiceState().toString() }
        ui.post(t)
        return try { t.get(500, TimeUnit.MILLISECONDS) } catch (e: Exception) { note("не успел ответить: $e"); "{}" }
    }

    // --- keep Salyut context active --------------------------------------

    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var running = false
    @Volatile private var heard = -1_000_000L
    @Volatile private var told = -1_000_000L
    private fun again() { ui.postDelayed(hello, 30_000) }

    /** Сообщить сценарию, что программа на экране. Обычно не чаще одного раза в 2,5 минуты молчания. */
    private fun remind(afterAnswer: Boolean = false) {
        val t = clock()
        if (!running || !prefs.getBoolean(KNOWN, false) || t - told < 5000 || !afterAnswer && t - maxOf(heard, told) <= 150_000) return
        told = t
        io.execute {
            if (!running) return@execute
            try {
                val p = JSONObject().put("action_id", "run_app").put("app_info", JSONObject().put("projectId", PROJECT)).put("parameters", JSONObject())
                messaging?.let { it.sendAction(MessageName.RUN_APP, Payload(p.toString()), StateLevel.ALL); note(if (afterAnswer) "вернули сессию после ответа ассистента" else "напомнили о себе") }
            } catch (e: Throwable) { note("о запуске не сообщили: $e") }
        }
    }

    /**
     * Открыли с пультом, а не голосом: «Салют» об этом не знает и названия каналов отдаёт штатному ТВ. Говорим ему сами, что программа запущена.
     * Только там, где наш сценарий хоть раз ответил: на чужих устройствах проекта не видно, и «Салют» ругался бы вслух.
     */
    private val hello: Runnable = Runnable {
        if (!running) return@Runnable
        again()
        // «Салют» нас забывает: через 3 минуты молчания ещё помнил, через 16 — уже нет. Напоминаем; на экране этого не видно
        remind()
    }

    /** Плеер получил аудиофокус обратно: речь ассистента закончилась, теперь возврат сессии её не оборвёт. */
    private val answer = Runnable { remind(afterAnswer = true) }

    /** Канал не найден: повторяем фразу с одноразовой отметкой AppState, чтобы сценарий отдал её общему ассистенту. */
    fun fallback(text: String): Boolean {
        if (messaging == null) return false
        io.execute {
            try {
                messaging?.sendText(text)
                note("не нашли канал, повторили общему ассистенту с отметкой delegate: «$text»")
            } catch (e: Throwable) { note("не передали общему ассистенту: $e") }
        }
        return true
    }

    fun answerEnded() {
        if (!running || messaging == null || !prefs.getBoolean(KNOWN, false) || clock() - heard < 5000) return
        ui.removeCallbacks(answer)
        ui.postDelayed(answer, 1500)
        note("ассистент закончил ответ, верну сессию после паузы")
    }

    private fun command(json: String) {
        val j = try { JSONObject(json) } catch (e: JSONException) { return }
        if (j.optString("type").let { it == "hello" || it == "say" }) {
            heard = clock(); ui.removeCallbacks(answer)
            if (!prefs.getBoolean(KNOWN, false)) prefs.edit().putBoolean(KNOWN, true).apply()
        }
        val p = j.optJSONObject("player_command") ?: j.optJSONObject("navigation") ?: j.optJSONObject("smart_app_data") ?: j
        p.optString("say").trim().takeIf { it.isNotEmpty() }?.let { t -> ui.post { host.said(t) }; return }
        val c = (p.optString("command").ifEmpty { p.optString("type") }).uppercase()
        val sec = if (p.has("position")) p.optDouble("position", 0.0).toLong() else null
        when (c.removePrefix("PLAYER_")) {
            "STOP", "PAUSE" -> send("stop")
            "CONTINUE", "PLAY" -> send("continue")
            "NEXT" -> send("next")
            "PREV" -> send("prev")
            "TO_START" -> send("start")
            "REWIND" -> send("rewind", sec)
            "UP" -> send("up"); "DOWN" -> send("down"); "LEFT" -> send("left"); "RIGHT", "FORWARD" -> send("right")
        }
    }

    // --- standard Android ---------------------------------------------------

    private val session: MediaSession? = try {
        MediaSession(ctx, "Enigma TV").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { note("система: пуск"); send("continue") }
                override fun onPause() { note("система: пауза"); send("stop") }
                override fun onStop() { note("система: стоп"); send("stop") }
                override fun onSkipToNext() { note("система: следующий"); send("next") }
                override fun onSkipToPrevious() { note("система: предыдущий"); send("prev") }
                override fun onSeekTo(pos: Long) { note("система: место $pos"); send("rewind", pos / 1000) }
                override fun onPlayFromSearch(query: String?, extras: android.os.Bundle?) { note("система: «$query»"); query?.trim()?.takeIf { it.isNotEmpty() }?.let { host.said(it) } }
            }, ui)
        }
    } catch (e: RuntimeException) { null }

    private var shown = ""

    /** Report playback to system. Position in seconds, -1 for live. */
    fun tell(title: String, playing: Boolean, pos: Long) {
        val k = "$title $playing ${pos >= 0}"
        if (k == shown) return
        shown = k
        session?.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_PLAY_FROM_SEARCH)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, if (pos >= 0) pos * 1000 else PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (playing) 1f else 0f).build())
        session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build())
    }

    fun active(on: Boolean) {
        running = on
        session?.isActive = on; shown = ""
        ui.removeCallbacks(hello); ui.removeCallbacks(answer)
        if (on && messaging != null) ui.postDelayed(hello, 2500)
    }

    fun release() {
        running = false
        session?.release()
        ui.removeCallbacks(hello); ui.removeCallbacks(answer); io.shutdown()
        try { messaging?.let { it.removeListener(listener); it.dispose() }; state?.dispose() } catch (e: Throwable) { note("$e") }
    }

    private companion object {
        /** Enigma TV project in Sber Studio. */
        const val PROJECT = "eb213d06-1609-4aed-95fa-54bf84d1c6fd"
        /** Project scenario previously responded on this device. */
        const val KNOWN = "voiceProject"
    }
}
