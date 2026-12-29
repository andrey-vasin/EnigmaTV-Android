@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package ru.e2tv

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player as M3
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory

/** ExoPlayer streaming with automatic retry on interruption. */
class Player(private val ctx: android.app.Activity, bufferSec: Int, soft: Boolean, private val ui: Listener, prefs: ProfilePrefs) : M3.Listener {
    interface Listener {
        fun onInfo()
        fun onVideoSize(w: Int, h: Int, ratio: Float)
        /** null on success */
        fun onTrouble(s: String?)
        fun onEnded(): Boolean
        /** First picture on new channel. */
        fun onPicture()
        /** Ассистент закончил говорить и вернул звук программе. */
        fun onAudioFocusRestored()
        fun onSubtitle(text: String, image: android.graphics.Bitmap?)
    }

    private val h = Handler(Looper.getMainLooper())

    // --- actual bits per second of broadcast ---------------

    private val rates = java.util.ArrayDeque<Int>()                         // Recent HLS/DASH segments in kbps
    private val bytes = java.util.concurrent.atomic.AtomicLong()            // Total bytes received for continuous streams
    private val seen = java.util.ArrayDeque<Pair<Long, Long>>()

    private fun note(t: String) { android.util.Log.i("E2TV", "показ: $t") }

    private val meter = object : AnalyticsListener {
        override fun onAudioTrackInitialized(t: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            note("туннель: запрос=$tunnelRequested, дорожки Media3=${exo.isTunnelingEnabled}, AudioTrack=${audioTrackConfig.tunneling}")
        }

        // Playback log includes formats and errors without URLs
        override fun onDownstreamFormatChanged(t: AnalyticsListener.EventTime, m: MediaLoadData) { m.trackFormat?.let { note("дорожка ${Format.toLogString(it)}") } }
        override fun onVideoInputFormatChanged(t: AnalyticsListener.EventTime, f: Format, r: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
            note("видео ${Format.toLogString(f)}")
            // Re-read the active format. Queued events can refer to the channel just left.
            matchDisplay()
        }
        override fun onAudioInputFormatChanged(t: AnalyticsListener.EventTime, f: Format, r: androidx.media3.exoplayer.DecoderReuseEvaluation?) = note("звук ${Format.toLogString(f)}")
        override fun onVideoDecoderInitialized(t: AnalyticsListener.EventTime, n: String, a: Long, d: Long) = note("декодер видео $n")
        override fun onAudioDecoderInitialized(t: AnalyticsListener.EventTime, n: String, a: Long, d: Long) = note("декодер звука $n")
        override fun onVideoCodecError(t: AnalyticsListener.EventTime, e: Exception) = note("ошибка видеодекодера ${e.javaClass.simpleName}: ${e.message}")
        override fun onAudioCodecError(t: AnalyticsListener.EventTime, e: Exception) = note("ошибка звукового декодера ${e.javaClass.simpleName}: ${e.message}")
        override fun onAudioSinkError(t: AnalyticsListener.EventTime, e: Exception) = note("ошибка вывода звука ${e.javaClass.simpleName}: ${e.message}")
        override fun onLoadError(t: AnalyticsListener.EventTime, l: LoadEventInfo, m: MediaLoadData, e: java.io.IOException, c: Boolean) =
            note("ошибка загрузки (вид ${m.dataType}): ${e.javaClass.simpleName} ${(e as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: ""}")
        override fun onLoadCompleted(t: AnalyticsListener.EventTime, l: LoadEventInfo, m: MediaLoadData) {
            val ms = m.mediaEndTimeMs - m.mediaStartTimeMs
            if (m.dataType != C.DATA_TYPE_MEDIA || m.mediaStartTimeMs == C.TIME_UNSET || m.mediaEndTimeMs == C.TIME_UNSET || ms < 500) return
            // Exclude separate audio track from channel bitrate
            if (m.trackType == C.TRACK_TYPE_AUDIO || m.trackType == C.TRACK_TYPE_TEXT) return
            rates.addLast((l.bytesLoaded * 8 / ms).toInt())
            if (rates.size > 4) rates.removeFirst()
        }
    }

    private val counter = object : TransferListener {
        override fun onTransferInitializing(s: DataSource, d: DataSpec, n: Boolean) {}
        override fun onTransferStart(s: DataSource, d: DataSpec, n: Boolean) {}
        override fun onBytesTransferred(s: DataSource, d: DataSpec, n: Boolean, count: Int) { bytes.addAndGet(count.toLong()) }
        override fun onTransferEnd(s: DataSource, d: DataSpec, n: Boolean) {}
    }

    private var waiting = 0
    /** Decoder already restarted on this channel. */
    private var revived = false

    /** Buffered video available but decoder produced no frames. */
    private fun silent(): Boolean {
        if (exo.videoFormat == null || exo.totalBufferedDuration < 2000) return false
        val c = exo.videoDecoderCounters?.apply { ensureUpdated() } ?: return false
        return c.renderedOutputBufferCount == 0
    }

    /** Restart with fresh decoders. Use stop() to release old decoders and prevent reuse. */
    private fun revive() {
        h.removeCallbacks(retry)
        exo.stop()
        reconnect()
    }

    private var frames = -1
    private var still = 0
    private var frozen = 0

    /** Audio continues but video froze. Replace decoder. A second tunnel stall falls back to normal playback. */
    private fun watchFrames() {
        val tunneled = exo.isTunnelingEnabled
        val n = if (exo.isPlaying && exo.videoFormat != null) exo.videoDecoderCounters?.apply { ensureUpdated() }?.renderedOutputBufferCount ?: -1 else -1
        if (n != frames || n < 0) { if (tunneled && n > 50) counts = true; frames = n; still = 0; return }
        if (++still < (if (tunneled) 2 else 4) || frozen >= 3) return
        still = 0; frozen++
        note("картинка стоит, показано $n, раз $frozen${if (tunneled) ", туннель" else ""}")
        if (tunneled && frozen > 1) { if (!counts) blind = true; tunnel(false) }
        val pos = if (seekable) exo.currentPosition else 0
        revive()
        if (pos > 0) exo.seekTo(pos)
    }

    /** Once per second. */
    fun tick() {
        watchFrames()
        waiting = if (exo.playbackState == M3.STATE_BUFFERING && exo.playWhenReady) waiting + 1 else 0
        if (waiting == 6 || waiting == 12) {
            val c = exo.videoDecoderCounters?.apply { ensureUpdated() }
            note("жду $waiting с: позиция ${exo.currentPosition}, запас ${exo.totalBufferedDuration} мс, битрейт $bitrate, видео ${exo.videoFormat?.let { Format.toLogString(it) }}, в декодер ${c?.queuedInputBufferCount}, показано ${c?.renderedOutputBufferCount}, пропущено ${c?.droppedBufferCount}; дорожки " +
                exo.currentTracks.groups.joinToString { g -> (0 until g.length).joinToString { i -> "${g.getTrackFormat(i).sampleMimeType} ${g.getTrackFormat(i).codecs} поддержка ${g.getTrackSupport(i)}${if (g.isTrackSelected(i)) " выбрана" else ""}" } })
        }
        // Silent stall. Check connectivity if no data or restart channel if data available
        if (waiting == timeout && exo.totalBufferedDuration < 500) { waiting = 0; fails++; lost() }
        // Incoming data without frames means a hung TV decoder. Replace it to avoid stalls across all channels.
        if (waiting == 4 && !revived && silent()) { revived = true; if (tunnelRequested) tunnel(false); note("декодер молчит ${waiting} с — завожу новый"); waiting = 0; revive() }
        if (waiting == timeout) { if (exo.totalBufferedDuration >= 500) ui.onTrouble("Поток идёт, но видео не начинается"); fails++; waiting = 0; revive() }
        seen.addLast(android.os.SystemClock.elapsedRealtime() to bytes.get())
        while (seen.size > 12) seen.removeFirst()
    }

    /** Playback started with known video and audio formats. */
    val ready get() = exo.playbackState == M3.STATE_READY

    /** Channel bitrate in kbps, 0 unknown. */
    val bitrate: Int get() {
        if (rates.isNotEmpty()) return rates.average().toInt()
        // Continuous stream. Wait out the initial buffer fill before measuring
        val a = seen.peekFirst() ?: return 0; val b = seen.peekLast() ?: return 0
        if (seen.size < 12 || startedAt == 0L || b.first - startedAt < 25000) return 0
        return ((b.second - a.second) * 8 / (b.first - a.first).coerceAtLeast(1)).toInt()
    }

    private var startedAt = 0L

    private val exo: ExoPlayer = ExoPlayer.Builder(ctx, object : DefaultRenderersFactory(ctx) {
        override fun buildAudioSink(c: Context, floats: Boolean, params: Boolean) = super.buildAudioSink(c, floats, params)?.let { Chunks(it) }
    }.setEnableDecoderFallback(true).setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON).apply {
        if (soft) setMediaCodecSelector { m, s, t -> MediaCodecSelector.DEFAULT.getDecoderInfos(m, s, t).sortedBy { if (it.softwareOnly) 0 else 1 } }
    })
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(maxOf(bufferSec, 5) * 1000, maxOf(bufferSec * 2, 50) * 1000, 500, 2000).build())
        .build().apply {
            // Фокусом управляем ниже сами: Media3 не сообщает слушателю о приглушении (ducking).
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), false)
            addListener(this@Player)
            addAnalyticsListener(meter)
        }

    private var url: String? = null
    private var headers = emptyMap<String, String>()
    private var forceHls = false
    private var startMs = 0L
    private var renew: (() -> Unit)? = null
    var backups: List<String> = emptyList()
    private val recovery = StreamRecovery()
    private var timeout = 15
    private var wantedAudio: String? = null
    private var wantedText: String? = null
    private var defaultText = false
    fun selectTracks(audio: String?, text: String?) { wantedAudio = audio; wantedText = text }
    fun volume(delta: Int) {
        audioManager.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, delta, android.media.AudioManager.FLAG_SHOW_UI)
    }
    fun limits(opt: Options) {
        recovery.repeats = opt["retry"]
        timeout = opt.num("timeout") ?: 15
        val height = opt.num("height") ?: Int.MAX_VALUE
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, height)
            .setMaxVideoBitrate(opt.num("bitrate")?.times(1_000_000) ?: Int.MAX_VALUE)
            .build()
    }
    private fun reconnect() {
        if (url == null) return
        recovery.failure(backups)?.let { next ->
            // Never forward the IPTV provider's headers or portal ticket to a backup host.
            url = next; headers = emptyMap(); renew = null; forceHls = false
            liveChannel = null
            fails = 0; startMs = 0
        }
        val refresh = renew
        if (refresh == null) start() else { stop(keepDisplay = true); refresh() }
    }
    private val retry = Runnable { reconnect() }

    private var view: SurfaceView? = null
    fun attach(v: SurfaceView) { view = v; exo.setVideoSurfaceView(v) }

    private val output = WindowRefreshRate(ctx.window)
    private val displayRate = PlaybackRate(AutoFrameRate(output), ChannelRates(prefs))
    internal fun afrHint() = output.screen()?.singleRateHint()
    private var liveChannel: String? = null
    private var frameListener: VideoFrameMetadataListener? = null
    private var rateTimeout: Runnable? = null
    private var afr = false
    private var fallbackHz = 0
    private var smooth = false

    /** Let Media3 reselect the renderers in place. Reopening the URL loses the archive
     * position, especially for streams without seeking, and overrides playWhenReady. */
    fun motion(opt: Options) {
        val sber = opt.on("smooth")
        val enabled = opt.on("afr") && !sber
        val fallback = opt.num("afrRate") ?: 0
        if (smooth == sber && afr == enabled && fallbackHz == fallback) return
        val changeTunnel = smooth != sber
        val enteringAfr = enabled && !afr
        smooth = sber
        afr = enabled
        fallbackHz = fallback
        if (!afr) resetRate(release = true)
        if (changeTunnel) {
            blind = false
            tunnel(sber)
        }
        // Outside AFR, leave the actual source frame rate to Media3, including tunnel fallback.
        exo.videoChangeFrameRateStrategy = surfaceStrategy(afr)
        if (enteringAfr) clearSurfaceRate()
        matchDisplay()
    }

    private fun matchDisplay() {
        if (!afr || url == null || !ready) return
        val format = exo.videoFormat
        if (format == null) {
            if (!exo.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) resetRate(release = true)
            return
        }
        if (displayRate.active?.format !== format) resetRate()
        val observation = displayRate.ready(format, format.frameRate, liveChannel, fallbackHz)
        if (!observation.needsSamples) return
        if (observation.fps == 0f && rateTimeout == null && exo.isPlaying) {
            val timeout = Runnable {
                if (displayRate.active === observation && exo.isPlaying && exo.videoFormat === format)
                    displayRate.timeout(observation)
            }
            rateTimeout = timeout
            h.postDelayed(timeout, 3000L)
        }
        if (frameListener != null) return
        // Only observe timestamps from the existing decoder. Never open another stream.
        val cadence = VideoCadence()
        val listener = VideoFrameMetadataListener { ptsUs, _, _, _ ->
            val fps = cadence.frame(ptsUs)
            if (fps > 0f) h.post {
                if (displayRate.active === observation && exo.videoFormat === format) {
                    note("AFR: $fps fps")
                    displayRate.measured(observation, fps)
                }
            }
        }
        frameListener = listener
        exo.setVideoFrameMetadataListener(listener)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!afr) return
        if (isPlaying) matchDisplay() else cancelRateTimeout()
    }

    private fun cancelRateTimeout() {
        rateTimeout?.let { h.removeCallbacks(it) }
        rateTimeout = null
    }

    private fun resetRate(release: Boolean = false) {
        cancelRateTimeout()
        frameListener?.let { exo.clearVideoFrameMetadataListener(it) }
        frameListener = null
        displayRate.reset(release)
    }

    override fun onPositionDiscontinuity(oldPosition: M3.PositionInfo, newPosition: M3.PositionInfo, reason: Int) {
        if (afr && (reason == M3.DISCONTINUITY_REASON_SEEK || reason == M3.DISCONTINUITY_REASON_SEEK_ADJUSTMENT)) {
            resetRate()
            matchDisplay()
        }
    }

    private var tunnelRequested = false
    /** Rendered frame callbacks allow stall detection in tunnel mode. */
    private var counts = false
    /** Missing callbacks and frozen video indicate broken tunneling. */
    private var blind = false

    // Unsupported formats may keep both renderers, so neither the tracks nor AudioTrack
    // have to change after the request. Record the selected configuration in that case too.
    private val tunnelStatus = Runnable {
        if (ready && exo.videoFormat != null)
            note("туннель после выбора: запрос=$tunnelRequested, дорожки Media3=${exo.isTunnelingEnabled}")
    }

    private fun tunnel(on: Boolean) {
        val s = exo.trackSelector as? DefaultTrackSelector ?: return
        if (tunnelRequested == on) return
        tunnelRequested = on
        counts = false
        still = 0
        frames = -1
        s.setParameters(s.buildUponParameters().setTunnelingEnabled(on))
        note("туннель: запрос=$on")
        h.removeCallbacks(tunnelStatus)
        if (url != null) h.postDelayed(tunnelStatus, 350L)
    }

    /** Clear the previous automatic hint before taking control of the window mode. */
    private fun clearSurfaceRate() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        val s = view?.holder?.surface?.takeIf { it.isValid } ?: return
        try { s.setFrameRate(0f, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
        catch (e: RuntimeException) { note("сброс частоты: $e") }
    }

    /** fresh requests a new decoder for reliability at the cost of a brief black screen. */
    fun play(u: String, hdr: Map<String, String>, fresh: Boolean = false, refresh: (() -> Unit)? = null,
             renewal: Boolean = false, channel: String? = null) {
        resetRate()
        liveChannel = channel.takeUnless { fresh }
        if (!renewal) recovery.tune(!fresh)
        renew = refresh
        url = u; headers = hdr; forceHls = false; startMs = 0
        ui.onSubtitle("", null)
        rates.clear(); seen.clear(); startedAt = android.os.SystemClock.elapsedRealtime()
        // Track selection belonged to previous channel
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !defaultText).build()
        if (!renewal) fails = 0
        waiting = 0; revived = false; frames = -1; still = 0; frozen = 0
        if (smooth && !blind) tunnel(true)
        // Reusing a tunneled decoder froze recordings on the first frame
        if (tunnelRequested && fresh) exo.stop()
        Net.forget()
        // Keep offline message since new channels also need connectivity
        if (!Net.down && !renewal) ui.onTrouble(null)
        start()
    }

    private fun start() {
        val u = url ?: return
        resetRate()
        h.removeCallbacks(retry)
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
            .setUserAgent(headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: Http.userAgent)
            .setDefaultRequestProperties(headers.filterKeys { !it.equals("User-Agent", true) })
            .setConnectTimeoutMs(timeout * 1000).setReadTimeoutMs(timeout * 1000)
            .setTransferListener(counter)
        // Broadcasts often lack IDR frames and AUD markers. Enable both allowances so playback can start
        val ts = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
        val data = DefaultDataSource.Factory(ctx, http)
        val item = MediaItem.Builder().setUri(Uri.parse(u))
        // Configure HLS separately as it parses segments independently
        exo.setMediaSource(
            if (forceHls || "m3u8" in u) HlsMediaSource.Factory(data).setExtractorFactory(DefaultHlsExtractorFactory(ts, true)).setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(2))
                .createMediaSource(item.setMimeType(MimeTypes.APPLICATION_M3U8).build())
            else DefaultMediaSourceFactory(data, DefaultExtractorsFactory().setTsExtractorFlags(ts)).createMediaSource(item.build())
        )
        exo.playWhenReady = requestFocus()
        exo.prepare()
    }

    fun stop(keepDisplay: Boolean = false) {
        h.removeCallbacks(tunnelStatus)
        resetRate(release = !keepDisplay)
        liveChannel = null
        url = null; renew = null
        h.removeCallbacks(retry); Net.forget(); exo.stop(); exo.clearMediaItems()
        audioInterrupted = false; exo.volume = 1f; dropFocus()
    }
    fun release() { stop(); exo.release() }

    var paused: Boolean
        get() = !exo.playWhenReady
        set(v) {
            if (v) {
                audioInterrupted = false; exo.volume = 1f; exo.playWhenReady = false; dropFocus()
            } else if (requestFocus()) exo.playWhenReady = true
        }

    val playing get() = exo.isPlaying

    /** Preferred audio language and subtitles (null disabled, "" any). */
    fun prefer(audio: String?, sub: String?) {
        defaultText = sub != null
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(audio)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, sub == null)
            .setPreferredTextLanguage(sub?.ifEmpty { null })
            .setSelectUndeterminedTextLanguage(sub != null)
            .build()
    }

    val positionSec get() = exo.currentPosition / 1000
    /** Long recording seekable in the player. */
    val seekable get() = exo.isCurrentMediaItemSeekable && !exo.isCurrentMediaItemLive && exo.duration != C.TIME_UNSET
    fun seekTo(sec: Long) = exo.seekTo(sec * 1000)

    val video: Format? get() = exo.videoFormat
    val audio: Format? get() = exo.audioFormat

    /** Audio or subtitle track name, selection and action. */
    fun tracks(text: Boolean): List<Triple<String, Boolean, () -> Unit>> {
        val type = if (text) C.TRACK_TYPE_TEXT else C.TRACK_TYPE_AUDIO
        val out = ArrayList<Triple<String, Boolean, () -> Unit>>()
        for (g in exo.currentTracks.groups) if (g.type == type) for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            val nm = listOfNotNull(f.label, f.language?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(UiLanguage.locale) }, if (text) null else codec(f), if (f.channelCount > 0) "${f.channelCount} ${tr("кан.")}" else null).joinToString(", ")
            out.add(Triple("${out.size + 1}. $nm", g.isTrackSelected(i)) {
                exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, false)
                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
            })
        }
        if (text && out.isNotEmpty()) out.add(0, Triple(tr("Выключить"), out.none { it.second }) {
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, true).build()
        })
        return out
    }

    // Салют просит AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK. Автоматика Media3 в этом случае молча приглушает звук,
    // поэтому слушатель плеера не узнает ни о начале, ни о конце ответа. Просим у системы события LOSS/GAIN,
    // но не останавливаем видео: звук канала глушим на время речи ассистента и восстанавливаем после неё.
    private val audioManager = ctx.getSystemService(android.media.AudioManager::class.java)
    private var focusHeld = false
    private var focusVolume = 1f
    private var audioInterrupted = false

    private val focusListener = android.media.AudioManager.OnAudioFocusChangeListener { change -> h.post { focusChanged(change) } }
    private val focusRequest = if (android.os.Build.VERSION.SDK_INT >= 26) android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build())
        // Так Салют присылает LOSS/GAIN; плеер не останавливаем, а лишь глушим на время ответа.
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener(focusListener, h)
        .build() else null

    private fun requestFocus(): Boolean {
        if (focusHeld) return true
        @Suppress("DEPRECATION")
        val result = if (android.os.Build.VERSION.SDK_INT >= 26) audioManager.requestAudioFocus(focusRequest!!)
        else audioManager.requestAudioFocus(focusListener, android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.AUDIOFOCUS_GAIN)
        focusHeld = result == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!focusHeld) note("аудиофокус не получен")
        return focusHeld
    }

    private fun dropFocus() {
        if (!focusHeld) return
        focusHeld = false
        @Suppress("DEPRECATION")
        if (android.os.Build.VERSION.SDK_INT >= 26) audioManager.abandonAudioFocusRequest(focusRequest!!) else audioManager.abandonAudioFocus(focusListener)
    }

    private fun focusChanged(change: Int) {
        when (change) {
            android.media.AudioManager.AUDIOFOCUS_LOSS -> {
                note("аудиофокус потерян: пауза")
                if (audioInterrupted) exo.volume = focusVolume
                focusHeld = false; audioInterrupted = false; exo.playWhenReady = false
            }
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (!audioInterrupted) {
                    note("аудиофокус потерян: ответ ассистента")
                    focusVolume = exo.volume
                    audioInterrupted = true
                }
                // При MAY_DUCK громкостью управляет система; при полной временной потере просто молчим, видео не останавливаем.
                exo.volume = if (change == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) focusVolume else 0f
            }
            android.media.AudioManager.AUDIOFOCUS_GAIN -> {
                focusHeld = true
                if (audioInterrupted) {
                    exo.volume = focusVolume
                    audioInterrupted = false
                    note("аудиофокус вернулся после ответа ассистента")
                    ui.onAudioFocusRestored()
                }
            }
        }
    }

    override fun onRenderedFirstFrame() {
        if (smooth) note("туннель при первом кадре: запрос=$tunnelRequested, дорожки Media3=${exo.isTunnelingEnabled}")
        matchDisplay()
        ui.onPicture()
    }
    override fun onCues(g: CueGroup) = ui.onSubtitle(g.cues.mapNotNull { it.text }.joinToString("\n"), g.cues.firstNotNullOfOrNull { it.bitmap })

    override fun onPlaybackStateChanged(s: Int) {
        if (s == M3.STATE_READY) { matchDisplay(); recovery.ready(); fails = 0; Net.down = false; ui.onTrouble(null); ui.onInfo() }
        if (s == M3.STATE_ENDED && !ui.onEnded()) again(1000)
    }

    override fun onTracksChanged(t: Tracks) {
        if (smooth && t.isTypeSelected(C.TRACK_TYPE_VIDEO))
            note("туннель при выборе дорожек: запрос=$tunnelRequested, дорожки Media3=${exo.isTunnelingEnabled}")
        for (text in listOf(false, true)) {
            val wanted = (if (text) wantedText else wantedAudio) ?: continue
            val track = tracks(text).firstOrNull { it.first == wanted } ?: continue
            if (text) wantedText = null else wantedAudio = null
            if (!track.second) track.third()
        }
        for (g in t.groups) for (i in 0 until g.length) g.getTrackFormat(i).let { f ->
            note("есть дорожка ${f.sampleMimeType} ${f.codecs ?: ""} каналов ${f.channelCount} язык ${f.language}: ${if (g.isTrackSupported(i)) "поддерживается" else "НЕ поддерживается (${g.getTrackSupport(i)})"}${if (g.isTrackSelected(i)) ", выбрана" else ""}")
        }
        ui.onInfo()
    }
    override fun onVideoSizeChanged(v: VideoSize) { ui.onVideoSize(v.width, v.height, v.pixelWidthHeightRatio); ui.onInfo() }

    // --- errors ---------------------------------------------------------------
    //
    // Playback failures include lost connectivity, silent channel, provider denial or unsupported format.
    // Identify the cause via Net and keep a single clear message visible until playback resumes without flicker.
    // Remote control stays active and channel changes take effect immediately.

    private var fails = 0

    override fun onPlayerError(e: PlaybackException) {
        resetRate()
        val http = generateSequence(e as Throwable?) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        note("ошибка ${e.errorCodeName} ${http ?: ""}")
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { exo.seekToDefaultPosition(); exo.prepare(); return }
        // Extensionless URLs often point to HLS
        if (!forceHls && (e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED || e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)) {
            forceHls = true; start(); return
        }
        forceHls = false
        fails++
        if (renew != null && http != null) {
            if (fails >= 2) ui.onTrouble(when (http) {
                401, 403 -> "Провайдер не пускает: проверьте ключ и подписку"
                404, 410 -> "Этого канала сейчас нет у провайдера"
                else -> "Канал не отвечает, пробую снова…"
            })
            again(portalRetryMs(fails))
            return
        }
        when {
            http == 404 || http == 410 -> { ui.onTrouble("Этого канала сейчас нет у провайдера"); again(20000) }
            http == 401 || http == 403 -> { ui.onTrouble("Провайдер не пускает: проверьте ключ и подписку"); again(20000) }
            e.errorCode in 4000..5999 -> {
                // Retry first decoder failure silently in case it is transient
                if (fails > 1) ui.onTrouble("Телевизор не справляется с этим каналом")
                again(if (fails == 1) 300 else 5000)
            }
            // Unexpected content may be a captive portal or provider rejection
            e.errorCode in 3000..3999 -> {
                if (fails == 1) whatCame()
                if (fails > 1) ui.onTrouble("Вместо канала пришла заглушка. Возможно, не оплачен интернет или подписка")
                again(if (fails == 1) 700 else minOf(2000L * fails, 10000L))
            }
            else -> lost()
        }
    }

    /** Log a preview of unexpected content without URLs. */
    private fun whatCame() {
        val u = url?.takeIf { it.startsWith("http") } ?: return
        Thread {
            try {
                val b = ByteArray(300); val n = Http.open(u).use { it.read(b) }
                note("вместо потока: " + String(b, 0, maxOf(n, 0)).replace(Regex("https?://[^ \"'<>]+"), "<адрес>").replace(Regex("[^ -~а-яА-Я]+"), " ").take(160))
            } catch (x: Exception) { note("вместо потока: ${x.javaClass.simpleName} ${if (x.message?.startsWith("HTTP") == true) x.message else ""}") }
        }.start()
    }

    /** Check whether connectivity failed globally or just for this channel. */
    private fun lost() {
        h.removeCallbacks(retry)
        val u = url ?: return
        Net.check { online ->
            if (url != u) return@check                       // Already switched
            if (online) {
                // Retry first failure silently in case it is transient
                if (fails > 1) ui.onTrouble("Канал не отвечает, пробую снова…")
                again(if (fails == 1) 300 else minOf(2000L * fails, 10000L))
            } else {
                ui.onTrouble("Нет интернета. Канал включится сам, когда связь появится")
                Net.whenBack { if (url == u) { h.removeCallbacks(retry); fails = 0; reconnect() } }
                again(10000)        // Try anyway for local channels or incorrect connectivity results
            }
        }
    }

    private fun again(ms: Long) { h.removeCallbacks(retry); h.postDelayed(retry, ms) }

    companion object {
        internal fun surfaceStrategy(afr: Boolean) = if (afr) C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
            else C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS

        fun codec(f: Format?): String? = when (f?.sampleMimeType) {
            null -> null
            MimeTypes.VIDEO_H264 -> "H.264"; MimeTypes.VIDEO_H265 -> "HEVC"; MimeTypes.VIDEO_MPEG2 -> "MPEG-2"; MimeTypes.VIDEO_AV1 -> "AV1"; MimeTypes.VIDEO_VP9 -> "VP9"
            MimeTypes.AUDIO_AAC -> "AAC"; MimeTypes.AUDIO_AC3 -> "AC3"; MimeTypes.AUDIO_E_AC3 -> "E-AC3"; MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L2 -> "MPEG"
            else -> f.sampleMimeType!!.substringAfter('/')
        }
    }
}
