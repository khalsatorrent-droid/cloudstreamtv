@file:Suppress("DEPRECATION")

package com.lagradost.cloudstream3.ui.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.DialogInterface
import android.graphics.Bitmap
import android.net.Uri
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Rational
import android.widget.FrameLayout
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.C.TIME_UNSET
import androidx.media3.common.C.TRACK_TYPE_AUDIO
import androidx.media3.common.C.TRACK_TYPE_TEXT
import androidx.media3.common.C.TRACK_TYPE_VIDEO
import androidx.media3.common.Format
import androidx.media3.common.Format.NO_VALUE
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.cronet.CronetDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer.STATE_ENABLED
import androidx.media3.exoplayer.Renderer.STATE_STARTED
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.ConcatenatingMediaSource
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.TrackSelector
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.ui.SubtitleView
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.APIHolder.getApiFromNameNull
import com.lagradost.cloudstream3.AudioFile
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.CommonActivity.activity
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.MainActivity.Companion.deleteFileOnExit
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mvvm.debugAssert
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.mvvm.safe
import com.lagradost.cloudstream3.ui.player.CustomDecoder.Companion.fixSubtitleAlignment
import com.lagradost.cloudstream3.ui.player.live.LiveHelper
import com.lagradost.cloudstream3.ui.player.live.PREFERRED_LIVE_OFFSET
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.PHONE
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.ui.subtitles.SaveCaptionStyle
import com.lagradost.cloudstream3.ui.subtitles.SubtitlesFragment.Companion.applyStyle
import com.lagradost.cloudstream3.utils.AppContextUtils.isUsingMobileData
import com.lagradost.cloudstream3.utils.AppContextUtils.setDefaultFocus
import com.lagradost.cloudstream3.utils.CLEARKEY_DRM_UUID
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.Coroutines.runOnMainThread
import com.lagradost.cloudstream3.utils.DataStoreHelper.currentAccount
import com.lagradost.cloudstream3.utils.DrmExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkPlayList
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.PLAYREADY_DRM_UUID
import com.lagradost.cloudstream3.utils.SubtitleHelper.fromTagToLanguageName
import com.lagradost.cloudstream3.utils.WIDEVINE_DRM_UUID
import com.lagradost.cloudstream3.utils.videoskip.VideoSkipStamp
import com.lagradost.cloudstream4.AppSettings
import com.lagradost.cloudstream4.SoftwareDecoding
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.chromium.net.CronetEngine
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.uuid.toJavaUuid

const val TAG = "CS3ExoPlayer"
const val PREFERRED_AUDIO_LANGUAGE_KEY = "preferred_audio_language"

/** toleranceBeforeUs – The maximum time that the actual position seeked to may precede the
 * requested seek position, in microseconds. Must be non-negative. */
const val toleranceBeforeUs = 300_000L

/**
 * toleranceAfterUs – The maximum time that the actual position seeked to may exceed the requested
 * seek position, in microseconds. Must be non-negative.
 */
const val toleranceAfterUs = 300_000L

@OptIn(UnstableApi::class)
class CS3IPlayer : IPlayer {
    private var playerListener: Player.Listener? = null

    /** libass for ASS/SSA subtitles, null if disabled */
    private var assSupport: LibassSubtitleSupport? = null
    private var currentSubtitleDecoder: CustomSubtitleDecoderFactory? = null
    private var currentTextRenderer: TextRenderer? = null
    private var isPlaying = false
    private var exoPlayer: ExoPlayer? = null

    /** Continues playback after the display has switched, see [holdForDisplaySwitch] */
    private var displayHold: Runnable? = null

    /** The held player was meant to play, false once the user paused or left during the wait */
    private var resumeAfterDisplayHold = false

    /**
     * If the video plays or will play as soon as it can. [isPlaying] is false while the player
     * loads, so keeping only that across a reload (another source, a subtitle) left a video that
     * was still buffering paused afterwards.
     */
    private fun ExoPlayer.wantsToPlay(): Boolean =
        (playWhenReady || (displayHold != null && resumeAfterDisplayHold)) &&
                playbackState != Player.STATE_ENDED

    override fun isMeantToPlay(): Boolean = exoPlayer?.wantsToPlay() ?: isPlaying

    /** Which file is playing, for [measuredFrameRates] */
    @Volatile
    private var frameRateKey: String? = null

    /** Size of the playing video, for "Match resolution" */
    @Volatile
    private var videoWidth = 0

    @Volatile
    private var videoHeight = 0

    /** Files whose display mode was set before playback, so a reload does not probe again */
    private val preflighted = HashSet<String>()

    /** The probe before playback, see [loadExo] */
    private var preflightJob: kotlinx.coroutines.Job? = null

    /** Video decoder in use, for the playback stats */
    @Volatile
    private var videoDecoderName: String? = null
        set(value) {
            // If the old value is not null then the player has not been properly released.
            debugAssert(
                { field != null && value != null },
                { "Previous player instance should be released!" })
            field = value
        }

    /** Files whose picture froze or failed while tunneled, they play without it from then on */
    private val tunnelingBlocked = HashSet<String>()

    private fun tunnelingAllowed(context: Context): Boolean =
        frameRateKey !in tunnelingBlocked && wantsTunneling(context)

    /** Turns tunneling off for this file, false if it was not on */
    private fun leaveTunnel(): Boolean {
        val key = frameRateKey ?: return false
        val selector = exoPlayer?.trackSelector as? DefaultTrackSelector ?: return false
        if (!selector.parameters.tunnelingEnabled || !tunnelingBlocked.add(key)) return false
        selector.parameters = selector.buildUponParameters().setTunnelingEnabled(false).build()
        return true
    }

    /**
     * A decoder or audio output that fails while tunneled mostly works without the tunnel, so
     * continue there at the same position instead of giving up on the link.
     */
    private fun recoverWithoutTunnel(error: PlaybackException): Boolean {
        when (error.errorCode) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_TIMEOUT -> Unit

            else -> return false
        }
        if (!leaveTunnel()) return false
        Log.w(TAG, "${error.errorCodeName} while tunneled, continuing without tunneling")
        exoPlayer?.prepare()
        return true
    }

    private val freezeHandler = Handler(Looper.getMainLooper())

    /**
     * While tunneled the decoder shows the frames by itself. When it stops doing that, the sound
     * and the position run on, so neither media3 nor the app notices and the picture hangs until
     * the video is opened again. This compares the frames shown with the time played.
     */
    private val freezeCheck = object : Runnable {
        private val detector = FrozenPictureDetector()

        override fun run() {
            val player = exoPlayer ?: return
            val counters = player.videoDecoderCounters
            counters?.ensureUpdated()
            val frozen = detector.update(
                nowMs = android.os.SystemClock.elapsedRealtime(),
                watching = player.isTunnelingEnabled && player.isPlaying && counters != null,
                frames = counters?.renderedOutputBufferCount ?: 0,
            )
            if (frozen) {
                val position = player.currentPosition
                if (leaveTunnel()) {
                    Log.w(TAG, "Picture frozen while tunneled, continuing without tunneling")
                    if (isMediaSeekable) player.seekTo(position)
                }
            }
            freezeHandler.postDelayed(this, FREEZE_CHECK_MS)
        }
    }

    var cacheSize = 0L
    var simpleCacheSize = 0L
    var videoBufferMs = 0L

    val imageGenerator = IPreviewGenerator.new()

    private val seekActionTime = 30000L
    private val isMediaSeekable
        get() = exoPlayer?.let {
            it.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM) && it.isCurrentMediaItemSeekable
        } ?: false

    private var playBackSpeed: Float = 1.0f

    /**
     * Shared compressor instance — only created when the setting is enabled.
     * When disabled, this stays null and the audio pipeline is completely
     * unmodified (no custom AudioProcessor, no custom AudioSink at all).
     */
    var compressor: DynamicRangeCompressor? = null
        private set

    private var lastMuteVolume: Float = 1.0f

    private var currentLink: ExtractorLink? = null
    private var currentDownloadedFile: ExtractorUri? = null
    private var hasUsedFirstRender = false

    /** Loads the previews of the current link, once it plays */
    private var pendingPreview: (() -> Unit)? = null

    private var currentWindow: Int = 0
    private var playbackPosition: Long = 0

    private val subtitleHelper = PlayerSubtitleHelper()

    /** If we want to play the audio only in the background when the app is not open */
    private var isAudioOnlyBackground = false

    /**
     * This is a way to combine the MediaItem and its duration for the concatenating MediaSource.
     * @param durationUs does not matter if only one slice is present, since it will not concatenate
     * */
    data class MediaItemSlice(
        val mediaItem: MediaItem,
        val durationUs: Long,
        val drm: DrmMetadata? = null
    )

    data class DrmMetadata(
        val kid: String? = null,
        val key: String? = null,
        val uuid: UUID,
        val kty: String? = null,
        val licenseUrl: String? = null,
        val keyRequestParameters: HashMap<String, String>,
    )

    override fun getDuration(): Long? = exoPlayer?.duration
    override fun getPosition(): Long? = exoPlayer?.currentPosition
    override fun getIsPlaying(): Boolean = isPlaying
    override fun getPlaybackSpeed(): Float = playBackSpeed

    /**
     * Tracks reported to be used by exoplayer, since sometimes it has a mind of it's own when selecting subs.
     * String = id (without exoplayer track number)
     * Boolean = if it's active
     * */
    private var playerSelectedSubtitleTracks = listOf<Pair<String, Boolean>>()
    private var requestedListeningPercentages: List<Int>? = null

    private var eventHandler: ((PlayerEvent) -> Unit)? = null

    @AnyThread
    fun event(event: PlayerEvent) {
        // Ensure that all work is done on the main thread.
        if (Looper.getMainLooper().isCurrentThread) {
            eventHandler?.invoke(event)
        } else runOnMainThread {
            eventHandler?.invoke(event)
        }
    }

    /**
     * As initCallbacks and releaseCallbacks must always be done,
     * we use this to say that the player is in use.
     * */
    @Volatile
    var isPlayerActive: Boolean = false

    override fun releaseCallbacks() {
        eventHandler = null
        if (isPlayerActive) {
            isPlayerActive = false
            activePlayers -= 1
            releaseCronetEngine()
        }
    }

    @AnyThread
    override fun initCallbacks(
        @MainThread eventHandler: ((PlayerEvent) -> Unit),
        requestedListeningPercentages: List<Int>?,
    ) {
        this.requestedListeningPercentages = requestedListeningPercentages
        this.eventHandler = eventHandler
        if (!isPlayerActive) {
            isPlayerActive = true
            activePlayers += 1
        }
    }

    fun String.stripTrackId(): String {
        return this.replace(Regex("""^\d+:"""), "")
    }

    fun initSubtitles(
        subView: SubtitleView?,
        subHolder: FrameLayout?,
        style: SaveCaptionStyle?,
        playerView: androidx.media3.ui.PlayerView? = null
    ) {
        subtitleHelper.initSubtitles(subView, subHolder, style)
        if (playerView != null) {
            subtitleHelper.exoPlayerView = playerView
            // The player might already exist, move the ASS overlay to the new view
            assSupport?.attachOverlay(playerView)
        }
    }

    override fun getPreview(fraction: Float): Bitmap? {
        return imageGenerator.getPreviewImage(fraction)
    }

    override fun hasPreview(): Boolean {
        // No previews on livestreams because the previews get outdated
        if (exoPlayer?.isCurrentMediaItemDynamic == true) {
            return false
        }
        return imageGenerator.hasPreview()
    }

    override fun loadPlayer(
        context: Context,
        sameEpisode: Boolean,
        link: ExtractorLink?,
        data: ExtractorUri?,
        startPosition: Long?,
        subtitles: Set<SubtitleData>,
        subtitle: SubtitleData?,
        autoPlay: Boolean?,
        preview: Boolean,
    ) {
        Log.i(TAG, "loadPlayer")
        frameRateKey = link?.url ?: data?.uri?.toString()
        if (sameEpisode) {
            saveData()
        } else {
            currentSubtitles = subtitle
            playbackPosition = 0
        }

        startPosition?.let {
            playbackPosition = it
        }

        // we want autoplay because of TV and UX
        isPlaying = autoPlay ?: isPlaying

        // release the current exoplayer and cache
        preflightJob?.cancel()
        preflightJob = null
        releasePlayer()

        pendingPreview = null
        if (link != null) {
            // only video support atm
            (imageGenerator as? PreviewGenerator)?.let { gen ->
                if (preview) {
                    // Load the previews once the link plays. On a host that doesn't answer, the
                    // preview's MediaMetadataRetriever waits in setDataSource, holding a binder
                    // thread of the media server and one of the app until they run out.
                    // Another episode's previews go now, this episode's stay until then.
                    if (!sameEpisode) gen.clear(false)
                    pendingPreview = { gen.load(link, sameEpisode) }
                } else {
                    gen.clear(sameEpisode)
                }
            }

            loadOnlinePlayer(context, link)
        } else if (data != null) {
            (imageGenerator as? PreviewGenerator)?.let { gen ->
                if (preview) {
                    gen.load(context, data, sameEpisode)
                } else {
                    gen.clear(sameEpisode)
                }
            }
            loadOfflinePlayer(context, data)
        } else {
            throw IllegalArgumentException("Requires link or uri")
        }

    }

    override fun setActiveSubtitles(subtitles: Set<SubtitleData>) {
        Log.i(TAG, "setActiveSubtitles ${subtitles.size}")
        subtitleHelper.setAllSubtitles(subtitles)
    }

    private var currentSubtitles: SubtitleData? = null

    private fun getTrack(groups: List<Tracks.Group>, id: String?): Pair<TrackGroup, Int>? {
        if (id == null) return null
        // Match the same synthetic/real id used when building the track lists below.
        return groups.withIndex().firstNotNullOfOrNull { (groupIndex, group) ->
            getFormats(group, groupIndex)
                .firstOrNull { it.trackId == id }
                ?.let { group.mediaTrackGroup to it.formatIndex }
        }
    }

    override fun setMaxVideoSize(width: Int, height: Int, id: String?) {
        if (id != null) {
            val videoTrack =
                exoPlayer?.currentTracks?.groups?.filter { it.type == TRACK_TYPE_VIDEO }
                    ?.let { getTrack(it, id) }

            if (videoTrack != null) {
                exoPlayer?.trackSelectionParameters = exoPlayer?.trackSelectionParameters
                    ?.buildUpon()
                    ?.setOverrideForType(
                        TrackSelectionOverride(
                            videoTrack.first,
                            videoTrack.second
                        )
                    )
                    ?.build()
                    ?: return
                return
            }
        }

        exoPlayer?.trackSelectionParameters = exoPlayer?.trackSelectionParameters
            ?.buildUpon()
            ?.setMaxVideoSize(width, height)
            ?.build()
            ?: return
    }

    override fun setPreferredAudioTrack(trackLanguage: String?, id: String?, formatIndex: Int?) {
        preferredAudioTrackLanguage = trackLanguage
        id?.let { trackId ->
            val trackFormatIndex = formatIndex ?: 0
            exoPlayer?.currentTracks?.groups
                ?.filter { it.type == TRACK_TYPE_AUDIO }
                ?.withIndex()
                ?.firstOrNull { (groupIndex, group) ->
                    getFormats(group, groupIndex).any {
                        it.trackId == trackId && it.formatIndex == trackFormatIndex
                    }
                }
                ?.let { (_, group) ->
                    exoPlayer?.trackSelectionParameters
                        ?.buildUpon()
                        ?.setOverrideForType(
                            TrackSelectionOverride(
                                group.mediaTrackGroup,
                                trackFormatIndex
                            )
                        )
                        ?.build()
                }
                ?.let { newParams ->
                    exoPlayer?.trackSelectionParameters = newParams
                    return
                }
        }
        // Fallback to language-based selection
        exoPlayer?.trackSelectionParameters = exoPlayer?.trackSelectionParameters
            ?.buildUpon()
            ?.setPreferredAudioLanguage(trackLanguage)
            ?.build() ?: return
    }

    /**
     * A track format paired with the stable id and position used by the player UI.
     * Media3 1.11 can expose HLS formats without a Format.id (see androidx/media#3402),
     * so fall back to a group/format-based id to keep every track individually selectable.
     */
    private data class IndexedTrackFormat(
        val format: Format,
        val formatIndex: Int,
        val trackId: String,
        val isSelected: Boolean,
    ) {
        /**
         * Matches a Tracks format against exoPlayer.videoFormat.
         * Tracks formats carry the MergingMediaSource prefix and manifest properties, while
         * exoPlayer.videoFormat is the selected child format reported by the decoder.
         */
        fun matchesVideoFormat(format: Format?): Boolean {
            if (format == null) return false
            if (this.format == format) return true
            return matchesTrackId(this.format.id, format.id) &&
                sameVideoRendition(this.format, format)
        }

        fun toAudioTrack(): AudioTrack {
            return AudioTrack(
                trackId,
                format.label,
                format.language,
                format.sampleMimeType,
                format.channelCount,
                formatIndex,
            )
        }

        fun toSubtitleTrack(): TextTrack {
            return TextTrack(
                trackId,
                format.label,
                format.language,
                format.sampleMimeType,
            )
        }

        fun toVideoTrack(): VideoTrack {
            return VideoTrack(
                trackId,
                format.label,
                format.language,
                format.width,
                format.height,
                format.sampleMimeType
            )
        }

        /**
         * MergingMediaSource prefixes Format.id in currentTracks with "<sourceIndex>:",
         * while exoPlayer.videoFormat is reported by the child source without that prefix.
         * A null child id becomes "<sourceIndex>:" after merging, so a blank result matches null.
         */
        private fun matchesTrackId(candidateId: String?, currentId: String?): Boolean {
            var candidate = candidateId
            if (candidate == currentId) return true
            val prefix = Regex("""^\d+:""")
            while (!candidate.isNullOrEmpty()) {
                if (!prefix.containsMatchIn(candidate)) return false
                candidate = candidate.replaceFirst(prefix, "").takeIf { it.isNotEmpty() }
                if (candidate == currentId) return true
            }
            return false
        }

        /**
         * Compares the properties that stay stable between the manifest format in currentTracks
         * and the decoder input format in exoPlayer.videoFormat. The decoder format may use a
         * different container mime type, codec casing and populated ColorInfo/bitrate values, so
         * comparing whole Format objects after clearing the id produces false negatives.
         */
        private fun sameVideoRendition(first: Format, second: Format): Boolean {
            fun differsWhenKnown(a: Int, b: Int) = a != NO_VALUE && b != NO_VALUE && a != b
            if (differsWhenKnown(first.width, second.width) ||
                differsWhenKnown(first.height, second.height)
            ) {
                return false
            }
            if (first.sampleMimeType != null && second.sampleMimeType != null &&
                !first.sampleMimeType.equals(second.sampleMimeType, ignoreCase = true)
            ) return false
            if (first.codecs != null && second.codecs != null &&
                !first.codecs.equals(second.codecs, ignoreCase = true)
            ) return false

            val bitrates = listOf(first.averageBitrate, first.peakBitrate, first.bitrate)
                .filter { it != NO_VALUE }.toSet()
            val otherBitrates = listOf(second.averageBitrate, second.peakBitrate, second.bitrate)
                .filter { it != NO_VALUE }.toSet()
            if (bitrates.isNotEmpty() && otherBitrates.isNotEmpty() &&
                bitrates.none { it in otherBitrates }
            ) return false
            return true
        }
    }

    private fun trackIdFor(
        format: Format,
        groupType: Int,
        groupIndex: Int,
        formatIndex: Int,
    ): String {
        val realId = format.id?.stripTrackId()?.takeIf { it.isNotBlank() }
        return realId ?: "cs3:$groupIndex:$formatIndex"
    }

    /**
     * Gets all supported formats in a list
     * */
    private fun getFormats(groups: List<Tracks.Group>): List<IndexedTrackFormat> {
        return groups.flatMapIndexed { groupIndex, group ->
            getFormats(group, groupIndex)
        }
    }

    private fun getFormats(group: Tracks.Group, groupIndex: Int): List<IndexedTrackFormat> {
        if (!group.isSupported) return emptyList()
        return (0 until group.mediaTrackGroup.length).map { formatIndex ->
            val format = group.mediaTrackGroup.getFormat(formatIndex)
            IndexedTrackFormat(
                format = format,
                formatIndex = formatIndex,
                trackId = trackIdFor(format, group.type, groupIndex, formatIndex),
                isSelected = group.isTrackSelected(formatIndex),
            )
        }
    }

    override fun getVideoTracks(): CurrentTracks {
        val allTrackGroups = exoPlayer?.currentTracks?.groups ?: emptyList()
        val videoFormats = getFormats(allTrackGroups.filter { it.type == TRACK_TYPE_VIDEO })
        // Adaptive track groups report every variant as selected, so only use isSelected
        // when it is unambiguous and fall back to exoPlayer.videoFormat otherwise.
        val currentVideoTrack = (videoFormats.singleOrNull { it.isSelected }
            ?: videoFormats.firstOrNull { it.matchesVideoFormat(exoPlayer?.videoFormat) })
            ?.toVideoTrack()
        val videoTracks = videoFormats.map { it.toVideoTrack() }
        var currentAudioTrack: AudioTrack? = null
        val audioTracks = getFormats(allTrackGroups.filter { it.type == TRACK_TYPE_AUDIO })
            .map { indexed ->
                val audioTrack = indexed.toAudioTrack()
                if (indexed.isSelected) {
                    currentAudioTrack = audioTrack
                }
                audioTrack
            }
        val textTracks = getFormats(allTrackGroups.filter { it.type == TRACK_TYPE_TEXT })
            .map { it.toSubtitleTrack() }
        val currentTextTracks = textTracks.filter { track ->
            playerSelectedSubtitleTracks.any { it.second && it.first == track.id }
        }
        return CurrentTracks(
            currentVideoTrack,
            currentAudioTrack,
            currentTextTracks,
            videoTracks,
            audioTracks,
            textTracks
        )
    }

    /**
     * @return True if the player should be reloaded
     * */
    override fun setPreferredSubtitles(subtitle: SubtitleData?): Boolean {
        Log.i(TAG, "setPreferredSubtitles init $subtitle")
        currentSubtitles = subtitle
        val trackSelector = exoPlayer?.trackSelector as? DefaultTrackSelector ?: return false
        // Disable subtitles if null
        if (subtitle == null) {
            trackSelector.setParameters(
                trackSelector.buildUponParameters()
                    .setTrackTypeDisabled(TRACK_TYPE_TEXT, true)
                    .clearOverridesOfType(TRACK_TYPE_TEXT)
            )
            return false
        }
        // Handle subtitle based on status
        when (subtitleHelper.subtitleStatus(subtitle)) {
            SubtitleStatus.REQUIRES_RELOAD -> {
                Log.i(TAG, "setPreferredSubtitles REQUIRES_RELOAD")
                return true
            }

            SubtitleStatus.NOT_FOUND -> {
                Log.i(TAG, "setPreferredSubtitles NOT_FOUND")
                return true
            }

            SubtitleStatus.IS_ACTIVE -> {
                Log.i(TAG, "setPreferredSubtitles IS_ACTIVE")
                exoPlayer?.currentTracks?.groups
                    ?.filter { it.type == TRACK_TYPE_TEXT }
                    ?.let { getTrack(it, subtitle.getId()) }
                    ?.let { (trackGroup, trackIndex) ->
                        trackSelector.setParameters(
                            trackSelector.buildUponParameters()
                                .setTrackTypeDisabled(TRACK_TYPE_TEXT, false)
                                .setOverrideForType(TrackSelectionOverride(trackGroup, trackIndex))
                        )
                    }
                return false
            }
        }
    }

    private var currentSubtitleOffset: Long = 0

    override fun setSubtitleOffset(offset: Long) {
        currentSubtitleOffset = offset
        CustomDecoder.subtitleOffset = offset
        if (currentTextRenderer?.state == STATE_ENABLED || currentTextRenderer?.state == STATE_STARTED) {
            exoPlayer?.currentPosition?.also { pos ->
                // This seems to properly refresh all subtitles
                // It needs to be done as all subtitle cues with timings are pre-processed
                currentTextRenderer?.resetPosition(pos, false)
            }
        }
    }

    override fun getSubtitleOffset(): Long {
        return currentSubtitleOffset
    }

    override fun getSubtitleCues(): List<SubtitleCue> {
        return currentSubtitleDecoder?.getSubtitleCues() ?: emptyList()
    }

    override fun getCurrentPreferredSubtitle(): SubtitleData? {
        return subtitleHelper.getAllSubtitles().firstOrNull { sub ->
            playerSelectedSubtitleTracks.any { (id, isSelected) ->
                isSelected && sub.getId() == id
            }
        }
    }

    override fun getAspectRatio(): Rational? {
        return exoPlayer?.videoFormat?.let { format ->
            Rational(format.width, format.height)
        }
    }

    override fun updateSubtitleStyle(style: SaveCaptionStyle) {
        subtitleHelper.setSubStyle(style)
    }

    override fun saveData() {
        Log.i(TAG, "saveData")
        updatedTime()

        exoPlayer?.let { exo ->
            playbackPosition = exo.currentPosition
            currentWindow = exo.currentMediaItemIndex
            isPlaying = exo.wantsToPlay()
        }
    }

    /** Logs stutter details (tag CS3Diag) while "Show playback stats" is on */
    private var diagnostics: PlaybackDiagnostics? = null

    private fun startDiagnostics(context: Context) {
        diagnostics?.stop()
        diagnostics = null
        val enabled = try {
            PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.show_playback_stats_key), false)
        } catch (_: Throwable) {
            false
        }
        val player = exoPlayer ?: return
        if (!enabled) return
        diagnostics = try {
            PlaybackDiagnostics(player).also { it.start() }
        } catch (t: Throwable) {
            logError(t)
            null
        }
    }

    private fun releasePlayer(saveTime: Boolean = true) {
        preflightJob?.cancel()
        preflightJob = null
        Log.i(TAG, "releasePlayer")
        eventLooperIndex += 1
        if (saveTime)
            updatedTime()

        currentTextRenderer = null
        currentSubtitleDecoder = null

        diagnostics?.stop()
        diagnostics = null
        freezeHandler.removeCallbacks(freezeCheck)
        exoPlayer?.apply {
            playWhenReady = false

            // This may look weird, however on some TV devices the audio does not stop playing
            // so this may fix it?
            try {
                pause()
            } catch (t: Throwable) {
                // No documented exception, but just to be extra safe
                logError(t)
            }
            playerListener?.let {
                removeListener(it)
                playerListener = null
            }
            // LiveHelper's map holds the player through its listener, so it is never freed otherwise
            LiveHelper.unregisterPlayer(this)
            stop()
            val releaseStarted = android.os.SystemClock.elapsedRealtime()
            release()
            if (!isLayout(PHONE)) checkTvPlaybackThread(releaseStarted)
        }
        assSupport?.release()
        assSupport = null
        //simpleCache?.release()

        exoPlayer = null
        videoDecoderName = null
        // Nothing to wait for any more, and the black cover over the video has to go
        displayHold?.run()
        displayHold = null
        // The probe is static, it must not keep this player (and so its buffer) alive
        VideoFrameRateProbe.listener = null
        event(PlayerAttachedEvent(null))
        //simpleCache = null
    }

    override fun onStop() {
        Log.i(TAG, "onStop")

        saveData()
        if (!isAudioOnlyBackground) {
            handleEvent(CSPlayerEvent.Pause, PlayerEventSource.Player)
            // A paused 4K video holds the decoder and its whole buffer. Behind the home screen of
            // a TV stick that gets the app killed, onResume opens it again at the same position
            if (!isLayout(PHONE) && (currentLink != null || currentDownloadedFile != null)) {
                releasePlayer(false)
                freezeHandler.postDelayed({ trimTvAllocator() }, 1000L)
            }
        }
    }

    override fun onPause() {
        Log.i(TAG, "onPause")
        saveData()
        if (!isAudioOnlyBackground) {
            handleEvent(CSPlayerEvent.Pause, PlayerEventSource.Player)
        }
        //releasePlayer()
    }

    override fun onResume(context: Context) {
        isAudioOnlyBackground = false
        if (exoPlayer == null) {
            reloadPlayer(context)
            // The messages for the skip buttons went with the old player
            if (exoPlayer != null && lastTimeStamps.isNotEmpty()) addTimeStamps(lastTimeStamps)
        }
    }

    override fun release() {
        pendingPreview = null
        imageGenerator.release()
        releasePlayer()
    }

    /** Text of the playback stats overlay, see "Show playback stats" in the player settings */
    @Suppress("DEPRECATION")
    fun playbackStats(display: android.view.Display?): String? {
        val p = exoPlayer ?: return null
        val runtime = Runtime.getRuntime()
        return buildString {
            p.videoFormat?.let { f ->
                append("Video ${f.width}x${f.height} ${f.sampleMimeType?.substringAfter('/') ?: "?"}")
                f.codecs?.let { append(" $it") }
                append(if (f.frameRate > 0f) " %.3f fps".format(f.frameRate) else " fps unknown")
                VideoFrameRateProbe.lastMeasured.takeIf { it > 0f }?.let {
                    append(" (measured %.3f)".format(it))
                }
                f.colorInfo?.let { append(" transfer ${it.colorTransfer}") }
                append('\n')
            }
            display?.mode?.let { m ->
                append("TV %dx%d %.3f Hz\n".format(m.physicalWidth, m.physicalHeight, m.refreshRate))
            }
            p.videoDecoderCounters?.let { c ->
                c.ensureUpdated()
                append("Dropped ${c.droppedBufferCount}  most in a row ${c.maxConsecutiveDroppedBufferCount}  skipped ${c.skippedOutputBufferCount}\n")
            }
            append("Buffer %.1f s\n".format((p.bufferedPosition - p.currentPosition) / 1000f))
            p.audioFormat?.let { f ->
                append("Audio ${f.sampleMimeType?.substringAfter('/') ?: "?"} ${f.channelCount} ch\n")
            }
            append("Tunneled ${p.isTunnelingEnabled}")
            videoDecoderName?.let { append("  decoder $it") }
            append('\n')
            // Blocking collections stop every thread, the video decoder can run dry meanwhile
            val gcCount = android.os.Debug.getRuntimeStat("art.gc.gc-count")
            val blocking = android.os.Debug.getRuntimeStat("art.gc.blocking-gc-count")
            val blockingMs = android.os.Debug.getRuntimeStat("art.gc.blocking-gc-time")
            if (gcCount != null) append("GC $gcCount  blocking $blocking ($blockingMs ms)\n")
            append("Memory ${(runtime.totalMemory() - runtime.freeMemory()) / 1_048_576} of ${runtime.maxMemory() / 1_048_576} MB")
            tvPoolBytes().takeIf { it > 0 }?.let {
                append("\nBuffer pool ${it / 1_048_576} MB, ")
                append(
                    if (OffHeapAllocations.failed) "in the heap"
                    else "${OffHeapAllocations.mappedBytes / 1_048_576} MB outside the heap"
                )
            }
            if (diagnostics != null) {
                append("\nRecorder on, problems ${PlaybackDiagnostics.problemCount}")
                PlaybackDiagnostics.lastProblem?.let { append("\nLast: ${it.take(90)}") }
            }
        }
    }

    /**
     * The TV blanks the picture and resyncs HDMI audio while it changes refresh rate. Playing on
     * through that loses the first seconds of picture and sound, and the audio reset shows up
     * as buffering. So playback waits until the display reports the new mode (or a few seconds
     * have passed) and then continues.
     */
    fun holdForDisplaySwitch(context: Context, onDone: () -> Unit = {}) {
        val player = exoPlayer ?: return onDone()
        if (!player.playWhenReady) return onDone()
        // Weak: a player closed during the wait must not stay in memory with its buffer
        val heldRef = java.lang.ref.WeakReference(player)
        val displayManager = context.getSystemService(DisplayManager::class.java) ?: return onDone()
        val handler = Handler(Looper.getMainLooper())
        // Another switch during the wait: the new wait takes over
        displayHold?.run()
        var finished = false
        lateinit var listener: DisplayManager.DisplayListener
        lateinit var resume: Runnable
        resume = Runnable {
            if (finished) return@Runnable
            finished = true
            handler.removeCallbacks(resume)
            displayManager.unregisterDisplayListener(listener)
            if (displayHold === resume) displayHold = null
            // The player may have been released or replaced while waiting, and the user may have
            // paused or left the app: it must not start again behind the home screen
            val held = heldRef.get()
            if (resumeAfterDisplayHold && held != null && exoPlayer === held && !held.playWhenReady) {
                held.playWhenReady = true
            }
            onDone()
        }
        listener = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(displayId: Int) {
                // Let the TV lock onto the new signal before the first frame
                handler.removeCallbacks(resume)
                handler.postDelayed(resume, DISPLAY_SETTLE_MS)
            }

            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
        }
        displayHold = resume
        resumeAfterDisplayHold = true
        player.playWhenReady = false
        displayManager.registerDisplayListener(listener, handler)
        handler.postDelayed(resume, DISPLAY_SWITCH_TIMEOUT_MS)
    }

    override fun setPlaybackSpeed(speed: Float) {
        // A tunneled decoder only plays at normal speed, so leave the tunnel while sped up
        (exoPlayer?.trackSelector as? DefaultTrackSelector)?.let { selector ->
            val ctx = CloudStreamApp.context
            val tunnel = ctx != null && speed == 1f && tunnelingAllowed(ctx)
            if (selector.parameters.tunnelingEnabled != tunnel) {
                selector.parameters = selector.buildUponParameters().setTunnelingEnabled(tunnel).build()
            }
        }
        exoPlayer?.setPlaybackSpeed(speed)
        playBackSpeed = speed
    }

    companion object {
        /** Keeps a seek inside the video, [duration] is negative while it is not known */
        internal fun clampSeek(position: Long, duration: Long): Long {
            val atLeastStart = position.coerceAtLeast(0L)
            return if (duration > 0L) atLeastStart.coerceAtMost(duration) else atLeastStart
        }

        private const val CRONET_TIMEOUT_MS = 15_000
        private const val TV_READ_BUFFER_BYTES = 512 * 1024
        private const val DISPLAY_SETTLE_MS = 700L
        private const val PREFLIGHT_TIMEOUT_MS = 6000L
        private const val SKIP_CHAPTER_END_MARGIN_MS = 500L

        /** TV: kept after playing, 0 by default, from the Back buffer setting */
        private fun tvBackBufferMs(context: Context): Int =
            PreferenceManager.getDefaultSharedPreferences(context)
                .getInt(context.getString(R.string.back_buffer_seconds_key), 0)
                .coerceIn(0, 60) * 1000

        /** TV: loading starts again below this, the whole length unless set lower */
        private fun tvMinBufferMs(context: Context): Int =
            PreferenceManager.getDefaultSharedPreferences(context)
                .getInt(context.getString(R.string.min_buffer_seconds_key), 0)
                .takeIf { it > 0 }?.times(1000) ?: TV_MIN_BUFFER_MS

        /**
         * Dolby Vision options from NuvioTV: profile 7 to 8.1 (and 5 to 8.1) with libdovi, and
         * removing HDR10+. Without any of them the extractors are unchanged.
         */
        private fun dolbyVisionExtractors(
            context: Context,
            delegate: androidx.media3.extractor.ExtractorsFactory
        ): androidx.media3.extractor.ExtractorsFactory {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            val convert = !isLayout(PHONE) &&
                    prefs.getInt(context.getString(R.string.dolby_vision_7_mode_key), 0) == 1 &&
                    com.lagradost.cloudstream3.ui.player.dolbyvision.DoviBridge.isAvailable()
            val dv5 = convert && prefs.getBoolean(context.getString(R.string.dolby_vision_5_to_81_key), false)
            val stripHdr10Plus = prefs.getBoolean(context.getString(R.string.strip_hdr10plus_key), false)
            if (!convert && !stripHdr10Plus) return delegate
            Log.i(TAG, "Dolby Vision: convert=$convert dv5=$dv5 stripHdr10Plus=$stripHdr10Plus")
            return com.lagradost.cloudstream3.ui.player.dolbyvision.DolbyVisionExtractorsFactory(
                delegate = delegate,
                config = com.lagradost.cloudstream3.ui.player.dolbyvision.DolbyVisionConversionConfig(
                    active = convert,
                    dv5Enabled = dv5,
                    manualDv81 = convert,
                ),
                stripHdr10PlusSei = stripHdr10Plus,
            )
        }
        private const val DISPLAY_SWITCH_TIMEOUT_MS = 4000L
        private const val MAX_AUTOMATIC_TARGET_BUFFER_BYTES = 400L * 1024L * 1024L
        // Fire TV 4K sticks have 2 GB of RAM and the buffer is off-heap (see OffHeapAllocations):
        // keep less of the heap for the rest of the app and give the read-ahead a bigger share
        private val TV_HEAP_RESERVE_BYTES = if (DeviceProfile.isFireTv) 128L * 1024L * 1024L else 176L * 1024L * 1024L
        private val TV_BUFFER_NUM = if (DeviceProfile.isFireTv) 1L else 2L
        private val TV_BUFFER_DEN = if (DeviceProfile.isFireTv) 2L else 5L

        private const val FREEZE_CHECK_MS = 1000L

        private fun newTvPlaybackThread() = android.os.HandlerThread(
            "ExoPlayer:PlaybackTv",
            android.os.Process.THREAD_PRIORITY_URGENT_AUDIO
        ).apply { start() }

        /** Playback thread for TV, shared by every player and kept while it answers */
        private var tvPlaybackThread: android.os.HandlerThread? = null

        /** When the release began that the playback thread has not come back from, 0 if none */
        @Volatile
        private var tvThreadBusySince = 0L

        private const val TV_THREAD_STUCK_MS = 450L

        /** Call after releasing a player whose release began at [releaseStarted] */
        private fun checkTvPlaybackThread(releaseStarted: Long) {
            val thread = tvPlaybackThread ?: return
            tvThreadBusySince = releaseStarted
            Handler(thread.looper).post { tvThreadBusySince = 0L }
        }

        /**
         * A decoder that hangs while it is released keeps this thread, media3 only stops waiting
         * for it. Every later video would then load forever, so those get a new thread.
         */
        @MainThread
        private fun tvPlaybackLooper(): Looper {
            val busySince = tvThreadBusySince
            val stuck = busySince != 0L &&
                    android.os.SystemClock.elapsedRealtime() - busySince > TV_THREAD_STUCK_MS
            if (stuck) {
                Log.w(TAG, "Playback thread hangs, using a new one")
                tvPlaybackThread?.quitSafely()
                tvPlaybackThread = null
                tvThreadBusySince = 0L
            }
            return (tvPlaybackThread ?: newTvPlaybackThread().also { tvPlaybackThread = it }).looper
        }

        /**
         * TV: one buffer pool for every player, filled before playback.
         *
         * Media3 keeps the read ahead in 64 KB arrays on the Java heap. Allocated while the
         * film plays, they push the heap to its limit every few seconds (the log showed
         * "0% free" and a collection of about a second each time). Threads that need memory
         * then wait for the collection, the playback thread included: the picture holds, the
         * sound runs on and the picture rushes to catch up, the subtitles lag. NuvioTV keeps
         * its buffer outside the Java heap for this reason.
         *
         * Here the arrays are made once, before playback, and reused by every later film, so
         * the heap does not grow while playing.
         */
        private val tvAllocator by lazy {
            androidx.media3.exoplayer.upstream.DefaultAllocator(false, C.DEFAULT_BUFFER_SEGMENT_SIZE)
                .apply { setAllocationFactory(OffHeapAllocations) }
        }

        /**
         * Buffer space outside the Java heap, like NuvioTV. With the buffer in the heap the
         * collector still has to work around a heap of 200 MB on a slow stick, out of it the
         * heap stays small and collections stay short.
         *
         * Shared memory mapped in 16 MB regions and cut into allocations. A region is unmapped
         * once none of its allocations are referenced any more.
         */
        private object OffHeapAllocations :
            androidx.media3.exoplayer.upstream.DefaultAllocator.AllocationFactory {
            private const val REGION_BYTES = 16 * 1024 * 1024
            private var region: java.nio.ByteBuffer? = null
            private var used = 0

            /** After the pool was emptied: its regions are unmapped once they are collected */
            @Synchronized
            fun onPoolEmptied() {
                region = null
                used = 0
                mappedBytes = 0
            }

            @Volatile
            var failed = false
                private set

            @Volatile
            var mappedBytes = 0L
                private set

            @Synchronized
            override fun create(size: Int): androidx.media3.exoplayer.upstream.Allocation? {
                if (failed || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O_MR1) return null
                try {
                    var current = region
                    if (current == null || used + size > current.capacity()) {
                        val memory = android.os.SharedMemory.create("cs3-buffer", REGION_BYTES)
                        // The mapping stays valid after the descriptor is closed
                        current = try {
                            memory.mapReadWrite()
                        } finally {
                            memory.close()
                        }
                        region = current
                        used = 0
                        mappedBytes += REGION_BYTES
                    }
                    val view = current!!.duplicate()
                    view.position(used)
                    view.limit(used + size)
                    used += size
                    return androidx.media3.exoplayer.upstream.Allocation(view.slice(), 0)
                } catch (t: Throwable) {
                    // Java arrays from now on
                    Log.e(TAG, "Off-heap buffer unavailable", t)
                    failed = true
                    return null
                }
            }
        }
        private var tvAllocatorCallbacks = false

        @Volatile
        private var tvAllocatorFill: Thread? = null

        /** Bytes in the TV pool (in use and ready), for the stats */
        fun tvPoolBytes(): Long = if (isLayout(PHONE)) 0 else tvPoolSize

        @Volatile
        private var tvPoolSize = 0L

        /** Gives the buffer pool back to the system, unless a video uses it */
        private fun trimTvAllocator() {
            if (tvPoolSize == 0L) return
            if (tvAllocatorFill?.isAlive == true) return
            if (tvAllocator.totalBytesAllocated != 0) return
            tvAllocator.setTargetBufferSize(0)
            tvPoolSize = 0
            OffHeapAllocations.onPoolEmptied()
            // The memory is only unmapped once its buffers are collected
            Thread({ Runtime.getRuntime().gc() }, "PoolGc").apply {
                priority = Thread.MIN_PRIORITY
                start()
            }
        }

        /** Make sure the pool holds [bytes], on a background thread */
        private fun fillTvAllocator(context: Context, bytes: Int) {
            if (!tvAllocatorCallbacks) {
                tvAllocatorCallbacks = true
                // Give the memory back once the app is in the background and nothing plays
                context.applicationContext.registerComponentCallbacks(object :
                    android.content.ComponentCallbacks2 {
                    override fun onTrimMemory(level: Int) {
                        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) trimTvAllocator()
                    }

                    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}

                    @Deprecated("Deprecated in Java")
                    override fun onLowMemory() = trimTvAllocator()
                })
            }
            if (tvAllocatorFill?.isAlive == true) return
            val segment = tvAllocator.individualAllocationLength
            val wanted = bytes / segment
            if (tvPoolSize >= wanted.toLong() * segment) return
            tvAllocatorFill = Thread({
                val held = ArrayList<androidx.media3.exoplayer.upstream.Allocation>(wanted)
                val started = android.os.SystemClock.elapsedRealtime()
                try {
                    // So the pool keeps what is made here
                    tvAllocator.setTargetBufferSize(bytes)
                    while (held.size < wanted) held.add(tvAllocator.allocate())
                } catch (_: OutOfMemoryError) {
                    // Keep what fit, minus a margin for the rest of the app
                    val keep = held.size * 3 / 4
                    while (held.size > keep) held.removeAt(held.size - 1)
                } finally {
                    held.forEach { tvAllocator.release(it) }
                    if (held.size < wanted) tvAllocator.setTargetBufferSize(held.size * segment)
                    tvPoolSize = held.size.toLong() * segment
                    Log.i(TAG, "Buffer pool ${tvPoolSize / 1_048_576} MB in ${android.os.SystemClock.elapsedRealtime() - started} ms")
                }
            }, "BufferPoolFill").apply { start() }
        }

        /** Measured frame rate by file, see VideoFrameRateProbe. Kept small */
        private val measuredFrameRates = object : LinkedHashMap<String, Float>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?) =
                size > 32
        }

        /**
         * TV: keep this much video loaded ahead (as far as memory allows). Minimum and maximum
         * are the same on purpose, like the media3 default: loading then tops the buffer up
         * steadily. With 30 s / 60 s it stopped at 60 s and only started again at 30 s, then
         * pulled 30 s of 4K at full speed in one burst every half minute. That burst of
         * network, decryption and parsing work starved the video decoder: the picture held
         * for a moment, then sped up to catch up with the sound
         */
        private const val TV_MIN_BUFFER_MS = 45_000
        private const val TV_MAX_BUFFER_MS = 45_000

        /**
         * TV: after running dry, wait for this much before playing again. With the default 5 s
         * a slow link stalls again a few seconds later, again and again
         */
        private const val TV_BUFFER_AFTER_REBUFFER_MS = 10_000

        /**
         * Buffer size when the user has not picked one: what media3 uses for a video with
         * audio and subtitles, or more if the heap has room for it.
         */
        private fun automaticTargetBufferBytes(): Int {
            val maxHeap = Runtime.getRuntime().maxMemory()
            if (!isLayout(PHONE)) {
                // TV: the read ahead is what rides out a slow moment of the server or Wi-Fi. On a
                // Fire TV 4K stick it gets half of the heap (the buffer is off-heap, the rest of
                // the app keeps 128 MB); elsewhere 40% and 176 MB are kept free. More ran the app
                // short of memory before the off-heap buffers.
                return (maxHeap * TV_BUFFER_NUM / TV_BUFFER_DEN)
                    .coerceAtMost(MAX_AUTOMATIC_TARGET_BUFFER_BYTES)
                    .coerceAtMost(maxHeap - TV_HEAP_RESERVE_BYTES)
                    // A small heap still gets a quarter of it
                    .coerceAtLeast(maxHeap / 4)
                    .toInt()
            }
            return (maxHeap * 2 / 5).coerceIn(
                DefaultLoadControl.DEFAULT_MUXED_BUFFER_SIZE.toLong(),
                MAX_AUTOMATIC_TARGET_BUFFER_BYTES
            )
                // The media3 default is about 144 MB, which is more than half of the heap on a
                // 1.5 GB stick, and the buffer is the one thing that must not run out of memory
                .coerceAtMost(maxHeap / 2)
                .toInt()
        }

        /**
         * Single shared engine, to minimize the overhead of maintaining many as:
         * 1. Cpu time/Startup time
         * 2. Mem consumption/GC
         * 3. Disk usage, as we simply use the same folder
         * */
        @Volatile
        private var cronetEngine: CronetEngine? = null

        /** Shared by every video, each link used to leave a thread of its own behind */
        private val cronetExecutor by lazy {
            Executors.newSingleThreadExecutor { task -> Thread(task, "CronetCallbacks").apply { isDaemon = true } }
        }

        /**
         * How many active sessions we have.
         *
         * However in reality it should never go negative or be more than 1,
         * but this makes more sense architecturally.
         * */
        @Volatile
        private var activePlayers = 0

        /** Unique monotonically increasing id to keep track of the last release call */
        @Volatile
        private var cronetReleasedId = 0

        fun releaseCronetEngine() {
            if (cronetEngine == null) return

            // Delayed release, as we do not want to restart it when opening trailers ect
            val id = ++cronetReleasedId
            val posted = Handler(Looper.getMainLooper()).postDelayed({
                // This might get dropped, but that should be very rare
                // and should not affect it.
                releaseCronetEngineInstantly(id)
            }, 60_000) // 1min timeout before release

            // If not posted, then run instantly
            if (!posted) {
                releaseCronetEngineInstantly(id)
            }
        }

        private fun releaseCronetEngineInstantly(id: Int) {
            // We should release if and only if this was the last call, and
            // there is no active players
            if (activePlayers == 0 && id == cronetReleasedId) {
                try {
                    cronetEngine?.shutdown()
                } catch (t: Throwable) {
                    logError(t)
                } finally {
                    Log.d(TAG, "CronetEngine shutdown")
                    // Even if it fails to shutdown, the GC should take care of it
                    cronetEngine = null
                }
            }
        }

        /**
         * Setting this variable is permanent across app sessions.
         **/
        var preferredAudioTrackLanguage: String? = null
            get() {
                return field ?: getKey<String>(
                    "$currentAccount/$PREFERRED_AUDIO_LANGUAGE_KEY",
                    field
                )?.also {
                    field = it
                }
            }
            set(value) {
                setKey("$currentAccount/$PREFERRED_AUDIO_LANGUAGE_KEY", value)
                field = value
            }

        private var simpleCache: SimpleCache? = null

        /// Create a small factory for small things, no cache, no cronet
        private fun createOnlineSource(
            headers: Map<String, String>?,
            interceptor: Interceptor?
        ): HttpDataSource.Factory {
            val client = if (interceptor == null) {
                app.baseClient
            } else {
                app.baseClient.newBuilder()
                    .addInterceptor(interceptor)
                    .build()
            }
            val source = OkHttpDataSource.Factory(client).setUserAgent(USER_AGENT)

            if (!headers.isNullOrEmpty()) {
                source.setDefaultRequestProperties(headers)
            }
            return source
        }

        /**
         * Makes the network engine while the links are still loading. It is slow to make, and the
         * main thread was stuck for that long at the moment the video opened.
         */
        fun prepareEngine(context: Context, diskCacheSize: Long) {
            if (cronetEngine != null || useStandardEngine(context)) return
            ioSafe { tryCreateEngine(context, diskCacheSize) }
        }

        @Synchronized
        fun tryCreateEngine(context: Context, diskCacheSize: Long): CronetEngine? {
            // Fast case, no need to recreate it
            cronetEngine?.let {
                return it
            }

            // https://gist.github.com/ShivamKumarJha/3c8398b47053ae05112d2a8f8b5de531
            return try {
                val cacheDirectory = File(context.cacheDir, "CronetEngine")
                cacheDirectory.deleteRecursively()
                if (!cacheDirectory.exists()) {
                    cacheDirectory.mkdirs()
                }
                CronetEngine.Builder(context)
                    .enableBrotli(true)
                    .enableHttp2(true)
                    // QUIC runs over UDP in the app, its packet and congestion work is all done on
                    // the CPU. A TV stick moves a 4K stream faster over TCP, which the kernel does
                    .enableQuic(isLayout(PHONE))
                    .setStoragePath(cacheDirectory.absolutePath)
                    .setLibraryLoader(null)
                    .apply {
                        // A size of 0 lets cronet pick its own disk cache size, which makes it
                        // store video segments even when the user turned the disk cache off
                        if (diskCacheSize > 0) {
                            enableHttpCache(CronetEngine.Builder.HTTP_CACHE_DISK, diskCacheSize)
                        } else {
                            enableHttpCache(
                                CronetEngine.Builder.HTTP_CACHE_DISK_NO_HTTP,
                                1024L * 1024L
                            )
                        }
                    }
                    .build().also { buildEngine ->
                        Log.d(
                            TAG,
                            "Created CronetEngine with cache at ${cacheDirectory.absolutePath}"
                        )
                        cronetEngine = buildEngine
                    }
            } catch (t: Throwable) {
                logError(t)
                // Something went wrong, so we use the backup okhttp
                null
            }
        }

        /**
         * The app client has a disk cache for api responses. The first request for a video has
         * no Range header, so a server that answers it with a plain 200 had the whole video copied
         * into that cache as it played, a second stream of writes to the stick's slow storage
         * next to an 80 GB 4K file. Video never goes through that cache, the player has its own
         */
        private fun videoHttpClient(): OkHttpClient = app.baseClient.newBuilder().cache(null).build()

        private fun createVideoSource(
            link: ExtractorLink,
            engine: CronetEngine?,
            interceptor: Interceptor?,
        ): HttpDataSource.Factory {
            val userAgent = link.headers.entries.find {
                it.key.equals("User-Agent", ignoreCase = true)
            }?.value ?: USER_AGENT

            val source = if (interceptor == null) {
                if (engine == null) {
                    Log.d(TAG, "Using DefaultHttpDataSource for $link")
                    OkHttpDataSource.Factory(videoHttpClient()).setUserAgent(userAgent)
                } else {
                    Log.d(TAG, "Using CronetDataSource for $link")
                    CronetDataSource.Factory(engine, cronetExecutor)
                        .apply {
                            // The default 32 KB read is a round trip through the executor
                            // every 32 KB, about 400 a second for a 4K remux, which the stick's
                            // CPU could not keep up with. Larger reads keep the buffer full
                            if (!isLayout(PHONE)) setReadBufferSize(TV_READ_BUFFER_BYTES)
                        }
                        .setUserAgent(userAgent)
                        .setConnectionTimeoutMs(CRONET_TIMEOUT_MS)
                        .setReadTimeoutMs(CRONET_TIMEOUT_MS)
                        .setResetTimeoutOnRedirects(true)
                        .setHandleSetCookieRequests(true)
                }
            } else {
                Log.d(TAG, "Using OkHttpDataSource for $link")
                val client = videoHttpClient().newBuilder()
                    .addInterceptor(interceptor)
                    .build()
                OkHttpDataSource.Factory(client).setUserAgent(userAgent)
            }

            // Do no include empty referer, if the provider wants those they can use the header map.
            val refererMap =
                if (link.referer.isBlank()) emptyMap() else mapOf("referer" to link.referer)

            // These are extra headers the browser like to insert, not sure if we want to include them
            // for WIDEVINE/drm as well? Do that if someone gets 404 and creates an issue.
            val headers =
                refererMap + link.headers // Adds the headers from the provider, e.g Authorization

            source.setDefaultRequestProperties(headers)
            // Parallel connections (NuvioTV), for plain video files only: playlists already
            // fetch many small pieces
            val connections = CloudStreamApp.context?.let { ctx ->
                PreferenceManager.getDefaultSharedPreferences(ctx)
                    .getInt(ctx.getString(R.string.parallel_connections_key), 1)
            } ?: 1
            if (connections > 1 && !isLayout(PHONE) && link.type == ExtractorLinkType.VIDEO) {
                Log.d(TAG, "Using $connections parallel connections for $link")
                return ParallelHttpDataSource.Factory(source, connections)
            }
            return source
        }

        private fun Context.createOfflineSource(): DataSource.Factory {
            return DefaultDataSource.Factory(
                this,
                DefaultHttpDataSource.Factory().setUserAgent(USER_AGENT)
            )
        }

        private fun getCache(context: Context, cacheSize: Long): SimpleCache? {
            return try {
                val databaseProvider = StandaloneDatabaseProvider(context)
                SimpleCache(
                    File(
                        context.cacheDir, "exoplayer"
                    ).also { deleteFileOnExit(it) }, // Ensures always fresh file
                    LeastRecentlyUsedCacheEvictor(cacheSize),
                    databaseProvider
                )
            } catch (e: Exception) {
                logError(e)
                null
            }
        }

        private fun getMediaItemBuilder(mimeType: String):
                MediaItem.Builder {
            return MediaItem.Builder()
                //Replace needed for android 6.0.0  https://github.com/google/ExoPlayer/issues/5983
                .setMimeType(mimeType)
        }

        private fun getMediaItem(mimeType: String, uri: Uri): MediaItem {
            return getMediaItemBuilder(mimeType).setUri(uri).build()
        }

        private fun getMediaItem(mimeType: String, url: String): MediaItem {
            return getMediaItemBuilder(mimeType).setUri(url).build()
        }

        /**
         * Tunneled playback hands the timing of every video frame to the decoder, synced to the
         * audio clock of the HDMI output. Without it the app releases the frames, and on a Fire
         * TV stick the audio clock (passthrough most of all) drifts against that, so the player
         * drops a frame to catch up every few seconds. Amazon recommends it for 4K
         */
        /**
         * "Standard playback engine" (TV, off by default: on the user's stick it was worse than
         * the tuned engine with tunneling, so it stays as an option to compare). NuvioTV plays the same 4K files
         * smoothly on a Fire TV with media3 as it comes: its own buffering and mkv extractor,
         * OkHttp, no tunneling. This app used Cronet, CloudStream's copy of the mkv extractor
         * and tuned buffering, and the picture held for a moment now and then. On, the player
         * is set up like NuvioTV's default. Off, the CloudStream TV tuning is used.
         */
        fun useStandardEngine(context: Context): Boolean {
            if (isLayout(PHONE)) return false
            return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.standard_engine_key), false)
        }

        private fun wantsTunneling(context: Context): Boolean {
            if (!isLayout(TV or EMULATOR)) return false
            // The standard engine plays like NuvioTV's default, which does not tunnel
            if (useStandardEngine(context)) return false
            // Skipping silence changes the timing of the sound, a tunneled decoder cannot follow
            if (AudioExtras.skipSilence(context)) return false
            return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.tunneled_playback_key), true)
        }

        private fun getTrackSelector(context: Context, maxVideoHeight: Int?, tunnelingEnabled: Boolean): TrackSelector {
            val trackSelector = DefaultTrackSelector(context)
            trackSelector.parameters = trackSelector.buildUponParameters()
                // This will not force higher quality videos to fail
                // but will make the m3u8 pick the correct preferred
                .setMaxVideoSize(Int.MAX_VALUE, maxVideoHeight ?: Int.MAX_VALUE)
                .setPreferredAudioLanguage(null)
                // Only used when the video decoder and the audio output both support it, the
                // player falls back to normal playback on its own otherwise
                .setTunnelingEnabled(tunnelingEnabled)
                .apply {
                    if (!isLayout(PHONE)) {
                        // 4K remuxes carry TrueHD/DTS-HD next to a Dolby Digital (Plus) track.
                        // A Fire TV can not pass TrueHD to the TV, so it was decoded in software
                        // on the stick's CPU next to a 60-100 Mbps video stream, which is where
                        // the stutter came from. Dolby tracks go to the TV or soundbar as they
                        // are (with Atmos for E-AC3 JOC). The language choice still wins over
                        // this, it only picks between tracks of the same language
                        setPreferredAudioMimeTypes(
                            MimeTypes.AUDIO_E_AC3_JOC,
                            MimeTypes.AUDIO_E_AC3,
                            MimeTypes.AUDIO_AC3,
                            MimeTypes.AUDIO_AAC,
                        )
                    }
                }
                .build()
            return trackSelector
        }
    }

    private fun getCurrentTimestamp(writePosition: Long? = null): VideoSkipStamp? {
        val position = writePosition ?: this@CS3IPlayer.getPosition() ?: return null
        for (lastTimeStamp in lastTimeStamps) {
            if (lastTimeStamp.timestamp.startMs <= position && (position + (toleranceBeforeUs / 1000L) + 1) < lastTimeStamp.timestamp.endMs) {
                return lastTimeStamp
            }
        }
        return null
    }

    fun updatedTime(
        writePosition: Long? = null,
        source: PlayerEventSource = PlayerEventSource.Player
    ) {
        val position = writePosition ?: exoPlayer?.currentPosition

        getCurrentTimestamp(position)?.let { timestamp ->
            event(TimestampInvokedEvent(timestamp, source))
        }

        val duration = exoPlayer?.contentDuration
        if (duration != null && position != null) {
            event(
                PositionEvent(
                    source,
                    fromMs = exoPlayer?.currentPosition ?: 0,
                    position,
                    duration
                )
            )
        }
    }

    override fun seekTime(time: Long, source: PlayerEventSource) {
        exoPlayer?.seekTime(time, source)
    }

    override fun seekTo(time: Long, source: PlayerEventSource) {
        if (isMediaSeekable) {
            updatedTime(time, source)
            exoPlayer?.seekTo(time)
        } else {
            Log.i(TAG, "Media is not seekable, we can not seek to $time")
        }
    }

    private fun ExoPlayer.seekTime(time: Long, source: PlayerEventSource) {
        if (isMediaSeekable) {
            // The position is also saved as "watched up to here", so it has to stay in the video
            val target = clampSeek(currentPosition + time, duration)
            updatedTime(target, source)
            seekTo(target)
        } else {
            Log.i(TAG, "Media is not seekable, we can not seek to $time")
        }
    }

    override fun handleEvent(event: CSPlayerEvent, source: PlayerEventSource) {
        Log.i(TAG, "handleEvent ${event.name}")
        try {
            if (exoPlayer == null) {
                // The player is not made yet while the file is read for the display switch (see
                // loadExo). Pausing or leaving the app then has to count for the player to come,
                // else the video started playing behind the home screen
                when (event) {
                    CSPlayerEvent.Play -> isPlaying = true
                    CSPlayerEvent.Pause -> isPlaying = false
                    CSPlayerEvent.PlayPauseToggle -> isPlaying = !isPlaying
                    else -> Unit
                }
                return
            }
            exoPlayer?.apply {
                when (event) {
                    CSPlayerEvent.Play -> {
                        event(PlayEvent(source))
                        if (displayHold != null) {
                            // Plays by itself once the TV has switched
                            resumeAfterDisplayHold = true
                            return@apply
                        }
                        // If the player was stopped (e.g. notification dismissed) it lands in
                        // STATE_IDLE. A bare play() call is a no-op in that state, re-prepare and
                        // then resume to the current position once we are in STATE_READY again.
                        if (playbackState == Player.STATE_IDLE) {
                            val seekPosition = currentPosition
                            exoPlayer?.addListener(object : Player.Listener {
                                private var seekApplied = false
                                override fun onPlaybackStateChanged(playbackState: Int) {
                                    if (seekApplied || playbackState != Player.STATE_READY) return
                                    seekApplied = true
                                    exoPlayer?.seekTo(currentWindow, seekPosition)
                                    exoPlayer?.removeListener(this)
                                }
                            })
                            prepare()
                        } else if (playbackState == Player.STATE_ENDED) {
                            // play() does nothing at the end of a video
                            seekTo(0L)
                        }
                        play()
                    }

                    CSPlayerEvent.Pause -> {
                        event(PauseEvent(source))
                        resumeAfterDisplayHold = false
                        pause()
                    }

                    CSPlayerEvent.ToggleMute -> {
                        if (volume <= 0) {
                            //is muted
                            volume = lastMuteVolume
                        } else {
                            // is not muted
                            lastMuteVolume = volume
                            volume = 0f
                        }
                    }

                    CSPlayerEvent.PlayPauseToggle -> {
                        // Not isPlaying: that is false while loading, so the button could not
                        // pause a video that was still buffering
                        if (isMeantToPlay()) {
                            handleEvent(CSPlayerEvent.Pause, source)
                        } else {
                            handleEvent(CSPlayerEvent.Play, source)
                        }
                    }

                    CSPlayerEvent.SeekForward -> seekTime(seekActionTime, source)

                    CSPlayerEvent.SeekBack -> seekTime(-seekActionTime, source)

                    CSPlayerEvent.Restart -> seekTo(0, source)

                    CSPlayerEvent.NextEpisode -> event(
                        EpisodeSeekEvent(
                            offset = 1,
                            source = source
                        )
                    )

                    CSPlayerEvent.PrevEpisode -> event(
                        EpisodeSeekEvent(
                            offset = -1,
                            source = source
                        )
                    )

                    CSPlayerEvent.SkipCurrentChapter -> {
                        //val dur = this@CS3IPlayer.getDuration() ?: return@apply
                        getCurrentTimestamp()?.let { lastTimeStamp ->
                            if (lastTimeStamp.skipToNextEpisode) {
                                handleEvent(CSPlayerEvent.NextEpisode, source)
                            } else {
                                // A small margin past the end so the last frames
                                // of the skipped section are not shown
                                seekTo(lastTimeStamp.timestamp.endMs + SKIP_CHAPTER_END_MARGIN_MS)
                            }
                            event(TimestampSkippedEvent(timestamp = lastTimeStamp, source = source))
                        }
                    }

                    CSPlayerEvent.PlayAsAudio -> {
                        isAudioOnlyBackground = true
                        activity?.moveTaskToBack(false)
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "handleEvent error", t)
            event(ErrorEvent(t))
        }
    }

    // we want to push metadata when loading torrents, so we just set up a looper that loops until
    // the index changes, this way only 1 looper is active at a time, and modifying eventLooperIndex
    // will kill any active loopers
    private var eventLooperIndex = 0
    private fun torrentEventLooper(hash: String) = ioSafe {
        eventLooperIndex += 2
        // very shitty, but should work fine
        // release player is called once for the new link
        val currentIndex = eventLooperIndex + 1
        while (eventLooperIndex <= currentIndex && eventHandler != null) {
            try {
                val status = Torrent.get(hash)
                event(
                    DownloadEvent(
                        connections = status.activePeers,
                        downloadSpeed = status.downloadSpeed?.toLong()!!,
                        totalBytes = status.torrentSize!!,
                        downloadedBytes = status.bytesRead!!,
                    )
                )
            } catch (_: NullPointerException) {
            } catch (t: Throwable) {
                logError(t)
            }
            delay(1000)
        }
    }

    private fun buildExoPlayer(
        context: Context,
        mediaItemSlices: List<MediaItemSlice>,
        subSources: List<SingleSampleMediaSource>,
        currentWindow: Int,
        playbackPosition: Long,
        playBackSpeed: Float,
        subtitleOffset: Long,
        cacheSize: Long,
        videoBufferMs: Long,
        onlineSource: HttpDataSource.Factory? = null,
        playWhenReady: Boolean = true,
        trackSelector: TrackSelector? = null,
        /**
         * Sets the m3u8 preferred video quality, will not force stop anything with higher quality.
         * Does not work if trackSelector is defined.
         **/
        maxVideoHeight: Int? = null,
        /** External audio tracks to merge with the video */
        audioSources: List<MediaSource> = emptyList()
    ): ExoPlayer {
        val wantedBufferBytes = if (cacheSize <= 0) {
            automaticTargetBufferBytes()
        } else {
            if (cacheSize > Int.MAX_VALUE) Int.MAX_VALUE else cacheSize.toInt()
        }
        // Also for a size picked in the settings: more than this and Fire OS kills the app
        val targetBufferBytes = if (isLayout(PHONE)) wantedBufferBytes else wantedBufferBytes
            .coerceAtMost(DeviceProfile.safeBufferBytes(context, tvPoolBytes()).toInt())
        // One libass instance per player
        assSupport?.release()
        val libass = LibassSubtitleSupport.createIfEnabled(context)
        assSupport = libass

        val exoPlayerBuilder =
            ExoPlayer.Builder(context)
                .apply {
                    // TV: the playback thread feeds the video decoder. With tunneling the
                    // decoder holds only a few frames, so when this thread misses its turn on a
                    // busy stick (download, mkv parsing, a collection) the picture holds and
                    // then rushes to catch up with the sound. Give it the highest priority
                    // Android allows for media, above the loader threads
                    if (!isLayout(PHONE) && !useStandardEngine(context)) {
                        setPlaybackLooper(tvPlaybackLooper())
                    }
                }
                .setMediaSourceFactory(
                    DefaultMediaSourceFactory(context).setLiveTargetOffsetMs(
                        PREFERRED_LIVE_OFFSET
                    )
                )
                .setLivePlaybackSpeedControl(
                    DefaultLivePlaybackSpeedControl.Builder()
                        .setFallbackMaxPlaybackSpeed(1.03f)
                        .setFallbackMinPlaybackSpeed(0.97f)
                        .build()
                )
                .setRenderersFactory { eventHandler, videoRendererEventListener, audioRendererEventListener, _, metadataRendererOutput ->
                    val settings = AppSettings(context)

                    // Only create the compressor when the setting is actually enabled.
                    // When it's off, `compressor` stays null and nothing about the audio
                    // pipeline is touched — same behavior as before this feature existed.
                    val isCompressorEnabled = settings.player.compressorEnabled.get()
                    compressor = if (isCompressorEnabled) {
                        DynamicRangeCompressor().apply { restoreSavedSettings() }
                    } else {
                        null
                    }

                    val audioDecoding = when (settings.player.audioSoftwareDecoding.get()) {
                        SoftwareDecoding.Automatic -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                        SoftwareDecoding.Hardware -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                        SoftwareDecoding.HardwareThenSoftware -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                        SoftwareDecoding.SoftwareThenHardware -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                    }

                    val videoDecoding = when (settings.player.videoSoftwareDecoding.get()) {
                        SoftwareDecoding.Automatic ->
                            // We do not want TV to have software decoding, because of crashes
                            if (isLayout(PHONE or EMULATOR)) {
                                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                            } else {
                                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                            }

                        SoftwareDecoding.Hardware -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                        SoftwareDecoding.HardwareThenSoftware -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                        SoftwareDecoding.SoftwareThenHardware -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                    }

                    val audioProcessors = AudioExtras.processors(context)
                    val forcePcm = AudioExtras.forcePcm(context)
                    val factory =
                        if (videoDecoding != DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF || audioDecoding != DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF) {
                            if (videoDecoding == DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF) {
                                // audio only: no video renderer, but keep the audio extras
                                FixedNextRenderersFactoryWithoutVideo(context, compressor, audioProcessors, forcePcm).apply {
                                    setEnableDecoderFallback(true)
                                    setMediaCodecSelector(HardwareFirstCodecSelector)
                                    setExtensionRendererMode(
                                        if (audioDecoding == DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                                            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                                        else
                                            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                                    )
                                }
                            } else {
                                FixedNextRenderersFactory(context, compressor, audioProcessors, forcePcm).apply {
                                    setEnableDecoderFallback(true)
                                    setMediaCodecSelector(HardwareFirstCodecSelector)
                                    setExtensionRendererMode(
                                        if (videoDecoding == DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                                            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                                        else
                                            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                                    )
                                }
                            }
                        } else {
                            val activeCompressor = compressor
                            if (activeCompressor == null && audioProcessors.isEmpty() && !forcePcm) {
                                // no nextlib = EXTENSION_RENDERER_MODE_OFF, no compressor = fully default sink
                                DefaultRenderersFactory(context)
                            } else {
                                object : DefaultRenderersFactory(context) {
                                    @OptIn(UnstableApi::class)
                                    override fun buildAudioSink(
                                        ctx: Context,
                                        enableFloatOutput: Boolean,
                                        enableAudioTrackPlaybackParams: Boolean
                                    ) = buildCustomAudioSink(
                                        ctx, enableFloatOutput, enableAudioTrackPlaybackParams,
                                        activeCompressor, audioProcessors, forcePcm
                                    ) ?: super.buildAudioSink(ctx, enableFloatOutput, enableAudioTrackPlaybackParams)
                                }
                            }
                        }

                    val style = CustomDecoder.style
                    // Custom TextOutput to apply cue styling and rules to all subtitles
                    val customTextOutput = TextOutput { cue ->
                        // Do not remove filterNotNull as Java typesystem is fucked
                        val (bitmapCues, textCues) = cue.cues.toList()
                            .partition { it.bitmap != null }

                        val styledBitmapCues = bitmapCues.map { bitmapCue ->
                            bitmapCue
                                .buildUpon()
                                .fixSubtitleAlignment()
                                .applyStyle(style)
                                .build()
                        }

                        // Reuse memory, to avoid many allocations
                        val set = HashSet<CharSequence>()
                        val buffer = StringBuilder()

                        // Move cues into one single one
                        // This is to prevent text overlap in vtt (and potentially other) subtitle files
                        val styledTextCues = textCues.groupBy {
                            // Groups cues which share the same positon
                            it.lineAnchor to it.position.times(1000.0f).toInt()
                        }.mapNotNull { (_, entries) ->
                            set.clear()
                            buffer.clear()
                            var count = 0
                            for (x in entries) {
                                // Only allow non null text, otherwise we might have "a\n\nb"
                                val text = x.text ?: continue

                                // Prevent duplicate entries, this often happens when the subtitle file
                                // uses multiple text lines as outlines. Most commonly found in fansubs
                                // with fancy subtitle styling.
                                if (!set.add(text)) {
                                    continue
                                }
                                if (++count > 1) buffer.append('\n')

                                // Trim to avoid weird formatting if the last line ends with a newline
                                buffer.append(text.trim())
                            }

                            val combinedCueText = buffer.toString()

                            // Use the style of the first entry as the base
                            entries
                                .firstOrNull()
                                ?.buildUpon()
                                ?.setText(combinedCueText)
                                ?.fixSubtitleAlignment()
                                ?.applyStyle(style)
                                ?.build()
                        }

                        val combinedCues = styledBitmapCues + styledTextCues

                        subtitleHelper.subtitleView?.setCues(combinedCues)
                    }

                    factory.createRenderers(
                        eventHandler,
                        videoRendererEventListener,
                        audioRendererEventListener,
                        customTextOutput,
                        metadataRendererOutput
                    ).map {
                        if (it is TextRenderer) {
                            CustomDecoder.subtitleOffset = subtitleOffset
                            val decoder = CustomSubtitleDecoderFactory(libass)

                            @OptIn(ExperimentalApi::class)
                            val currentTextRenderer = TextRenderer(
                                customTextOutput,
                                eventHandler.looper,
                                decoder
                            ).apply {
                                // Required to make the decoder work with old subtitles
                                // Upgrade CustomSubtitleDecoderFactory when media3 supports it
                                experimentalSetLegacyDecodingEnabled(true)
                            }.also { renderer ->
                                currentTextRenderer = renderer
                                currentSubtitleDecoder = decoder
                            }
                            currentTextRenderer
                        } else
                            it
                    }.let { renderers ->
                        // libass needs the playback position for animations
                        val timeRenderer = libass?.timeRenderer
                        if (timeRenderer != null) renderers + timeRenderer else renderers
                    }.toTypedArray()
                }
                .setTrackSelector(
                    trackSelector ?: getTrackSelector(
                        context = context,
                        maxVideoHeight = maxVideoHeight,
                        // A tunneled decoder only plays at normal speed, see setPlaybackSpeed
                        tunnelingEnabled = playBackSpeed == 1f && tunnelingAllowed(context)
                    )
                )
                // Allows any seeking to be +- 0.3s to allow for faster seeking
                .setSeekParameters(SeekParameters(toleranceBeforeUs, toleranceAfterUs))
                .setLoadControl(
                    if (useStandardEngine(context)) {
                        // Media3's own buffering, what NuvioTV uses by default and plays 4K
                        // smoothly with on the same stick, with its short back buffer
                        DefaultLoadControl.Builder()
                            .setBackBuffer(1_500, true)
                            .build()
                    } else DefaultLoadControl.Builder()
                        .setTargetBufferBytes(targetBufferBytes)
                        .apply {
                            if (!isLayout(PHONE)) {
                                // Filled before playback so the heap does not grow while playing,
                                // never more than the automatic size, which is known to fit
                                fillTvAllocator(
                                    context,
                                    targetBufferBytes.coerceAtMost(automaticTargetBufferBytes())
                                )
                                setAllocator(tvAllocator)
                            }
                        }
                        .setBackBuffer(
                            // The back buffer counts towards the target bytes and exoplayer
                            // reads its length only once. On tv a 30s back buffer of a 4K remux
                            // is larger than the whole target, which leaves nothing ahead
                            if (isLayout(PHONE or EMULATOR)) 30000 else tvBackBufferMs(context),
                            true
                        )
                        .apply {
                            val isTv = !isLayout(PHONE)
                            val maxBufferMs = when {
                                videoBufferMs > 0 -> videoBufferMs.toInt()
                                isTv -> TV_MAX_BUFFER_MS
                                else -> DefaultLoadControl.DEFAULT_MAX_BUFFER_MS
                            }
                            // The minimum may not be above the maximum, a buffer length below
                            // 50 s in the settings used to crash the player
                            val minBufferMs = (if (isTv) tvMinBufferMs(context)
                            else DefaultLoadControl.DEFAULT_MIN_BUFFER_MS).coerceAtMost(maxBufferMs)
                            setBufferDurationsMs(
                                minBufferMs,
                                maxBufferMs,
                                DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS.coerceAtMost(minBufferMs),
                                (if (isTv) TV_BUFFER_AFTER_REBUFFER_MS
                                else DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
                                    .coerceAtMost(minBufferMs)
                            )
                        }
                        .build()
                )

        // Because "Java rules" the media3 team hates to do open classes so we have to copy paste the entire thing to add a custom extractor
        // This includes the updated MKV extractor that enabled seeking in formats where the seek information is at the back of the file
        val extractorFactor: androidx.media3.extractor.ExtractorsFactory =
            if (useStandardEngine(context)) {
                // Standard engine: media3's own extractors, mkv included
                androidx.media3.extractor.DefaultExtractorsFactory()
                    .setFragmentedMp4ExtractorFlags(FragmentedMp4Extractor.FLAG_MERGE_FRAGMENTED_SIDX)
            } else dolbyVisionExtractors(
                context,
                UpdatedDefaultExtractorsFactory()
                    .setFragmentedMp4ExtractorFlags(FragmentedMp4Extractor.FLAG_MERGE_FRAGMENTED_SIDX)
                    .also { it.assSupport = libass }
            )

        // Create an online connection with cache for all online sources
        val dataSourceFactory = if (onlineSource == null) {
            null
        } else {
            // A zero sized cache stores nothing, but still writes every byte of the stream to
            // disk before evicting it, so only go through the cache when it has a size
            if (simpleCache == null && simpleCacheSize > 0)
                simpleCache = getCache(context, simpleCacheSize)

            simpleCache?.let { cache ->
                CacheDataSource.Factory().apply {
                    setCache(cache)
                    setUpstreamDataSourceFactory(onlineSource)
                }
            } ?: onlineSource
        }

        val defaultMediaSourceFactory = if (dataSourceFactory != null) {
            DefaultMediaSourceFactory(dataSourceFactory, extractorFactor)
        } else {
            DefaultMediaSourceFactory(context, extractorFactor)
        }
        if (libass != null) {
            // Embedded MKV ASS tracks are drawn by libass instead of being converted to cues
            defaultMediaSourceFactory.setSubtitleParserFactory(
                libass.wrapParserFactory(DefaultSubtitleParserFactory())
            )
        }

        // If there is only one item then treat it as normal, if multiple: concatenate the items.
        val videoMediaSource = if (mediaItemSlices.size == 1) {
            val item = mediaItemSlices.first()

            item.drm?.let { drm ->
                when (drm.uuid) {
                    CLEARKEY_DRM_UUID.toJavaUuid() -> {
                        // Use headers from DrmMetadata for media requests
                        val drmCallback =
                            LocalMediaDrmCallback("{\"keys\":[{\"kty\":\"${drm.kty}\",\"k\":\"${drm.key}\",\"kid\":\"${drm.kid}\"}],\"type\":\"temporary\"}".toByteArray())
                        val manager = DefaultDrmSessionManager.Builder()
                            .setPlayClearSamplesWithoutKeys(true)
                            .setMultiSession(false)
                            .setKeyRequestParameters(drm.keyRequestParameters)
                            .setUuidAndExoMediaDrmProvider(
                                drm.uuid,
                                FrameworkMediaDrm.DEFAULT_PROVIDER
                            )
                            .build(drmCallback)

                        defaultMediaSourceFactory
                            .setDrmSessionManagerProvider { manager }
                            .createMediaSource(item.mediaItem)
                    }

                    WIDEVINE_DRM_UUID.toJavaUuid(),
                    PLAYREADY_DRM_UUID.toJavaUuid() -> {
                        // Use headers from DrmMetadata for media requests
                        val client = dataSourceFactory
                            ?: throw IllegalArgumentException("Must supply onlineSource")
                        val drmCallback = HttpMediaDrmCallback(drm.licenseUrl, client)
                        val manager = DefaultDrmSessionManager.Builder()
                            .setPlayClearSamplesWithoutKeys(true)
                            .setMultiSession(true)
                            .setKeyRequestParameters(drm.keyRequestParameters)
                            .setUuidAndExoMediaDrmProvider(
                                drm.uuid,
                                FrameworkMediaDrm.DEFAULT_PROVIDER
                            )
                            .build(drmCallback)

                        defaultMediaSourceFactory
                            .setDrmSessionManagerProvider { manager }
                            .createMediaSource(item.mediaItem)
                    }

                    else -> {
                        Log.e(
                            TAG,
                            "DRM Metadata class is not supported: ${drm::class.simpleName}"
                        )
                        null
                    }
                }
            } ?: run {
                defaultMediaSourceFactory.createMediaSource(item.mediaItem)
            }
        } else {
            try {
                val source = ConcatenatingMediaSource2.Builder()
                mediaItemSlices.forEach { item ->
                    source.add(
                        // The duration MUST be known for it to work properly, see https://github.com/google/ExoPlayer/issues/4727
                        ClippingMediaSource(
                            defaultMediaSourceFactory.createMediaSource(item.mediaItem),
                            item.durationUs
                        )
                    )
                }
                source.build()
            } catch (_: IllegalArgumentException) {
                @Suppress("DEPRECATION")
                val source =
                    ConcatenatingMediaSource() // FIXME figure out why ConcatenatingMediaSource2 seems to fail with Torrents only
                mediaItemSlices.forEach { item ->
                    source.addMediaSource(
                        // The duration MUST be known for it to work properly, see https://github.com/google/ExoPlayer/issues/4727
                        ClippingMediaSource(
                            defaultMediaSourceFactory.createMediaSource(item.mediaItem),
                            item.durationUs
                        )
                    )
                }
                source
            }
        }
        // A file that states the wrong frame rate (23.976 fps labelled 24) is corrected from its
        // timestamps, the display then switches to the real rate
        androidx.media3.extractor.mkv.UpdatedMatroskaExtractor.playDolbyVision8AsHdr10 =
            !isLayout(PHONE) && PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(context.getString(R.string.dolby_vision_as_hdr10_key), false)
        if (!isLayout(PHONE)) {
            // Posters of the home page are kept in memory for smooth scrolling (up to 15% of the
            // heap on TV). Nothing shows them while a video plays, so their memory goes to the
            // video buffer; they load again from the disk cache when the home page comes back
            try {
                coil3.SingletonImageLoader.get(context).memoryCache?.clear()
            } catch (t: Throwable) {
                logError(t)
            }
        }
        val rateKey = frameRateKey
        VideoFrameRateProbe.lastMeasured =
            rateKey?.let { synchronized(measuredFrameRates) { measuredFrameRates[it] } } ?: 0f
        VideoFrameRateProbe.listener = if (FrameRateMatcher.isEnabled(context)) {
            { fps ->
                // Remembered per file: re-reading the stated rate later (another audio track,
                // a reload) must not send the TV back to the wrong rate
                rateKey?.let { synchronized(measuredFrameRates) { measuredFrameRates[it] = fps } }
                event(FrameRateEvent(fps, videoWidth, videoHeight))
            }
        } else null

        return exoPlayerBuilder.build().apply {
            if (FrameRateMatcher.isEnabled(context)) {
                // FrameRateMatcher switches the TV once per video. Media3 would also ask the
                // display for the frame rate it measures, and on Fire OS 8 (Android 11) that is
                // not always seamless: a second HDMI resync (black flash) and a reset of the
                // passthrough audio, which the player shows as buffering
                setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            }
            if (AudioExtras.skipSilence(context)) skipSilenceEnabled = true
            // Must be attached before setMediaSource
            libass?.attach(this)
            libass?.attachOverlay(subtitleHelper.exoPlayerView)
            setPlayWhenReady(playWhenReady)
            seekTo(currentWindow, playbackPosition)
            // Merge video, subtitles and external audio tracks
            val allSources = listOf(videoMediaSource) + subSources + audioSources
            setMediaSource(
                MergingMediaSource(*allSources.toTypedArray()),
                playbackPosition
            )
            setHandleAudioBecomingNoisy(true)
            setPlaybackSpeed(playBackSpeed)
            this.addAnalyticsListener(tracksAnalyticsListener)
        }
    }

    /**
     * Like NuvioTV, with Match frame rate on the TV switches before playback: the file's frame
     * rate and size are read first (a second or two), the display changes mode while the
     * loading screen shows, and only then does the player start. Switching after the player
     * started blanked the picture and reset the HDMI sound at the start of the video.
     *
     * When the file does not state its rate (some mkv), playback starts at once and the rate
     * measured while buffering switches the TV as before.
     */
    private fun loadExo(
        context: Context,
        mediaSlices: List<MediaItemSlice>,
        subSources: List<SingleSampleMediaSource>,
        audioSources: List<MediaSource> = emptyList(),
        onlineSource: HttpDataSource.Factory? = null,
    ) {
        preflightJob?.cancel()
        preflightJob = null
        val activity = FrameRateMatcher.boundActivity()
        val slice = mediaSlices.singleOrNull()
        val key = frameRateKey
        if (activity == null || slice == null || slice.drm != null || key == null ||
            isLayout(PHONE) || useStandardEngine(context) || !FrameRateMatcher.isEnabled(context) ||
            !preflighted.add(key)
        ) {
            return loadExoNow(context, mediaSlices, subSources, audioSources, onlineSource)
        }
        preflightJob = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            val started = android.os.SystemClock.elapsedRealtime()
            val known = synchronized(measuredFrameRates) { measuredFrameRates[key] }
            val format = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                probeVideoFormat(context, slice.mediaItem, onlineSource)
            }
            if (!isActive) return@launch
            val fps = known ?: format?.frameRate?.takeIf { it > 0f }
            val width = format?.width?.takeIf { it > 0 } ?: 0
            val height = format?.height?.takeIf { it > 0 } ?: 0
            if (width > 0 && height > 0) {
                videoWidth = width
                videoHeight = height
            }
            Log.i(
                TAG,
                "Preflight ${android.os.SystemClock.elapsedRealtime() - started} ms: " +
                        "${fps ?: "?"} fps ${width}x$height"
            )
            if (fps != null || (width > 0 && FrameRateMatcher.matchesResolution(context))) {
                if (FrameRateMatcher.onVideoFrameRate(activity, fps ?: 0f, width, height)) {
                    FrameRateMatcher.awaitSwitch(activity)
                }
            }
            if (!isActive) return@launch
            preflightJob = null
            loadExoNow(context, mediaSlices, subSources, audioSources, onlineSource)
        }
    }

    /** Reads the video format of [mediaItem] without playing it, null when it takes too long */
    private fun probeVideoFormat(
        context: Context,
        mediaItem: MediaItem,
        onlineSource: HttpDataSource.Factory?
    ): Format? {
        return try {
            val dataSource: androidx.media3.datasource.DataSource.Factory =
                onlineSource ?: DefaultDataSource.Factory(context)
            val factory = DefaultMediaSourceFactory(
                dataSource,
                UpdatedDefaultExtractorsFactory()
                    .setFragmentedMp4ExtractorFlags(FragmentedMp4Extractor.FLAG_MERGE_FRAGMENTED_SIDX)
            )
            androidx.media3.inspector.MetadataRetriever.Builder(context, mediaItem)
                .setMediaSourceFactory(factory)
                .build()
                .use { retriever ->
                    val groups = retriever.retrieveTrackGroups()
                        .get(PREFLIGHT_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                    (0 until groups.length).asSequence()
                        .map { groups[it] }
                        .filter { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }
                        .map { it.getFormat(0) }
                        .firstOrNull()
                }
        } catch (t: Throwable) {
            Log.w(TAG, "Preflight probe failed: $t")
            null
        }
    }

    private fun loadExoNow(
        context: Context,
        mediaSlices: List<MediaItemSlice>,
        subSources: List<SingleSampleMediaSource>,
        audioSources: List<MediaSource> = emptyList(),
        onlineSource: HttpDataSource.Factory? = null,
    ) {
        Log.i(TAG, "loadExo")
        val settingsManager = PreferenceManager.getDefaultSharedPreferences(context)
        val maxVideoHeight = settingsManager.getInt(
            context.getString(if (context.isUsingMobileData()) R.string.quality_pref_mobile_data_key else R.string.quality_pref_key),
            Int.MAX_VALUE
        )
        val settings = AppSettings(context)
        try {
            hasUsedFirstRender = false

            val playWhenReady = if (settings.player.startPaused.get()) {
                false
            } else {
                isPlaying // this keep the current state of the player
            }

            // ye this has to be a val for whatever reason
            // this makes no sense
            exoPlayer = buildExoPlayer(
                context,
                mediaSlices,
                subSources,
                currentWindow,
                playbackPosition,
                playBackSpeed,
                cacheSize = cacheSize,
                videoBufferMs = videoBufferMs,
                playWhenReady = playWhenReady,
                subtitleOffset = currentSubtitleOffset,
                maxVideoHeight = maxVideoHeight,
                audioSources = audioSources,
                onlineSource = onlineSource
            )

            event(PlayerAttachedEvent(exoPlayer))
            exoPlayer?.prepare()
            startDiagnostics(context)
            freezeHandler.removeCallbacks(freezeCheck)
            if (!isLayout(PHONE)) freezeHandler.postDelayed(freezeCheck, FREEZE_CHECK_MS)

            // For offline fragmented MP4s, FLAG_MERGE_FRAGMENTED_SIDX builds the SIDX seek map
            // incrementally as data is buffered. The initial seek resolves to the nearest merged
            // entry (~first fragment, 3 s). On STATE_READY, re-seek to the actual saved position.
            // This may only be reproducible on large and fairly long fragmented MP4 files with
            // multiple sidx boxes.
            if (onlineSource == null && playbackPosition > (exoPlayer?.duration ?: 0L)) {
                exoPlayer?.addListener(object : Player.Listener {
                    private var seekApplied = false
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (seekApplied || playbackState != Player.STATE_READY) return
                        seekApplied = true
                        exoPlayer?.seekTo(currentWindow, playbackPosition)
                        exoPlayer?.removeListener(this)
                    }
                })
            }

            exoPlayer?.let { exo ->
                event(StatusEvent(CSPlayerLoading.IsBuffering, CSPlayerLoading.IsBuffering))
                isPlaying = exo.isPlaying
            }

            // we want to avoid an empty exoplayer from sending events
            // this is because we need PlayerAttachedEvent to be called to render the UI
            // but don't really want the rest like Player.STATE_ENDED calling next episode
            if (mediaSlices.isEmpty() && subSources.isEmpty()) {
                return
            }

            LiveHelper.registerPlayer(exoPlayer)

            exoPlayer?.addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    safe {
                        val textTracks = tracks.groups.filter { it.type == TRACK_TYPE_TEXT }

                        playerSelectedSubtitleTracks =
                            textTracks.flatMapIndexed { groupIndex, group ->
                                getFormats(group, groupIndex).map { indexed ->
                                    indexed.trackId to group.isSelected
                                }
                            }

                        val exoPlayerReportedTracks =
                            textTracks.flatMapIndexed { groupIndex, group ->
                                getFormats(group, groupIndex)
                            }.mapNotNull { indexed ->
                                val format = indexed.format
                                val language = format.language ?: return@mapNotNull null
                                // Filter out non subs, already used subs and subs without languages
                                if (language.startsWith("-")) return@mapNotNull null

                                return@mapNotNull SubtitleData(
                                    // Nicer looking displayed names
                                    fromTagToLanguageName(language) ?: language,
                                    format.label ?: "",
                                    // See setPreferredTextLanguage
                                    indexed.trackId,
                                    SubtitleOrigin.EMBEDDED_IN_VIDEO,
                                    format.sampleMimeType ?: MimeTypes.APPLICATION_SUBRIP,
                                    emptyMap(),
                                    language,
                                )
                            }

                        event(EmbeddedSubtitlesFetchedEvent(tracks = exoPlayerReportedTracks))
                        event(TracksChangedEvent())
                        event(SubtitlesUpdatedEvent())
                    }
                }

                // fixme: Use onPlaybackStateChanged(int) and onPlayWhenReadyChanged(boolean, int) instead.
                @Suppress("OVERRIDE_DEPRECATION")
                override fun onPlayerStateChanged(playWhenReady: Boolean, playbackState: Int) {
                    exoPlayer?.let { exo ->
                        event(
                            StatusEvent(
                                wasPlaying = if (isPlaying) CSPlayerLoading.IsPlaying else CSPlayerLoading.IsPaused,
                                isPlaying =
                                    when (playbackState) {
                                        Player.STATE_ENDED -> CSPlayerLoading.IsEnded
                                        Player.STATE_BUFFERING -> CSPlayerLoading.IsBuffering
                                        else -> if (exo.isPlaying) CSPlayerLoading.IsPlaying else CSPlayerLoading.IsPaused
                                    }
                            )
                        )
                        isPlaying = exo.isPlaying
                    }

                    when (playbackState) {
                        Player.STATE_READY -> {
                            onRenderFirst()
                        }

                        else -> {}
                    }


                    if (playWhenReady) {
                        when (playbackState) {
                            Player.STATE_READY -> {

                            }

                            Player.STATE_ENDED -> {
                                event(VideoEndedEvent())
                            }

                            Player.STATE_BUFFERING -> {
                                updatedTime(source = PlayerEventSource.Player)
                            }

                            Player.STATE_IDLE -> {

                            }

                            else -> Unit
                        }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    // If the Network fails then ignore the exception if the stream has started playing.
                    // This is to switch mirrors automatically if the stream has not been fetched, but
                    // allow playing the buffer without internet. The duration alone does not tell:
                    // a HLS playlist gives it before any of the video has loaded.
                    when {
                        recoverWithoutTunnel(error) -> Unit

                        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                                && exoPlayer?.duration != TIME_UNSET && hasUsedFirstRender -> {
                            exoPlayer?.prepare()
                        }

                        error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                            // Re-initialize player at the current live window default position.
                            exoPlayer?.seekToDefaultPosition()
                            exoPlayer?.prepare()
                        }

                        // PlaylistStuckException usually happens when the player position is ahead of the live window.
                        // Seek to the default location in that case
                        error.cause is HlsPlaylistTracker.PlaylistStuckException -> {
                            val position = exoPlayer?.currentPosition ?: exoPlayer?.duration ?: 0

                            // Seek to live head
                            val aheadOfLive =
                                LiveHelper.getLiveManager(exoPlayer)?.getTimeAheadOfLive(position)
                                    ?: 0

                            if (aheadOfLive > 100) {
                                exoPlayer?.seekTo(position - aheadOfLive)
                            } else {
                                exoPlayer?.seekToDefaultPosition()
                            }
                            exoPlayer?.prepare()
                        }


                        else -> {
                            event(ErrorEvent(error))
                        }
                    }

                    super.onPlayerError(error)
                }

                //override fun onCues(cues: MutableList<Cue>) {
                //    super.onCues(cues.map { cue -> cue.buildUpon().setText("Hello world").setSize(Cue.DIMEN_UNSET).build() })
                //}

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    super.onIsPlayingChanged(isPlaying)
                    if (isPlaying) {
                        event(RequestAudioFocusEvent())
                        onRenderFirst()
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    super.onPlaybackStateChanged(playbackState)
                    when (playbackState) {
                        Player.STATE_READY -> {

                        }

                        Player.STATE_ENDED -> {
                            // Only play next episode if autoplay is on (default)
                            if (PreferenceManager.getDefaultSharedPreferences(context)
                                    ?.getBoolean(
                                        context.getString(R.string.autoplay_next_key),
                                        true
                                    ) == true
                            ) {
                                handleEvent(
                                    CSPlayerEvent.NextEpisode,
                                    source = PlayerEventSource.Player
                                )
                            }
                        }

                        Player.STATE_BUFFERING -> {
                            updatedTime(source = PlayerEventSource.Player)
                        }

                        Player.STATE_IDLE -> {
                            // IDLE
                        }

                        else -> Unit
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    super.onVideoSizeChanged(videoSize)
                    event(ResizedEvent(height = videoSize.height, width = videoSize.width))
                }

                override fun onRenderedFirstFrame() {
                    super.onRenderedFirstFrame()
                    onRenderFirst()
                    updatedTime(source = PlayerEventSource.Player)
                }
            }.also { playerListener = it })
        } catch (t: Throwable) {
            Log.e(TAG, "loadExo error", t)
            event(ErrorEvent(t))
        }
    }

    private var lastTimeStamps: List<VideoSkipStamp> = emptyList()

    override fun addTimeStamps(timeStamps: List<VideoSkipStamp>) {
        lastTimeStamps = timeStamps
        timeStamps.forEach { timestamp ->
            exoPlayer?.createMessage { _, _ ->
                updatedTime(source = PlayerEventSource.Player)
                //if (payload is EpisodeSkip.SkipStamp) // this should always be true
                //    onTimestampInvoked?.invoke(payload)
            }
                ?.setLooper(Looper.getMainLooper())
                ?.setPosition(timestamp.timestamp.startMs)
                //?.setPayload(timestamp)
                ?.setDeleteAfterDelivery(false)
                ?.send()
        }
        updatedTime(source = PlayerEventSource.Player)
    }

    fun onRenderFirst() {
        if (hasUsedFirstRender) { // this insures that we only call this once per player load
            return
        }
        Log.i(TAG, "Rendered first frame")
        hasUsedFirstRender = true
        pendingPreview?.invoke()
        pendingPreview = null

        setPreferredSubtitles(currentSubtitles)
        val format = exoPlayer?.videoFormat
        val width = format?.width
        val height = format?.height
        if (height != null && width != null) {
            event(ResizedEvent(width = width, height = height))
            updatedTime()
            exoPlayer?.apply {
                requestedListeningPercentages?.forEach { percentage ->
                    createMessage { _, _ ->
                        updatedTime()
                    }
                        .setLooper(Looper.getMainLooper())
                        .setPosition(contentDuration * percentage / 100)
                        //   .setPayload(customPayloadData)
                        .setDeleteAfterDelivery(false)
                        .send()
                }
            }
        }
    }

    private fun loadOfflinePlayer(context: Context, data: ExtractorUri) {
        Log.i(TAG, "loadOfflinePlayer")
        try {
            currentDownloadedFile = data

            val mediaItem = getMediaItem(MimeTypes.VIDEO_MP4, data.uri)
            val offlineSourceFactory = context.createOfflineSource()

            val (subSources, activeSubtitles) = getSubSources(
                offlineSourceFactory = offlineSourceFactory,
                subHelper = subtitleHelper,
                interceptor = null,
            )

            subtitleHelper.setActiveSubtitles(activeSubtitles.toSet())
            loadExo(context, listOf(MediaItemSlice(mediaItem, Long.MIN_VALUE)), subSources)
        } catch (t: Throwable) {
            Log.e(TAG, "loadOfflinePlayer error", t)
            event(ErrorEvent(t))
        }
    }

    private fun getSubSources(
        offlineSourceFactory: DataSource.Factory?,
        subHelper: PlayerSubtitleHelper,
        interceptor: Interceptor?,
    ): Pair<List<SingleSampleMediaSource>, List<SubtitleData>> {
        val activeSubtitles = ArrayList<SubtitleData>()
        val subSources = subHelper.getAllSubtitles().mapNotNull { sub ->
            val subConfig = MediaItem.SubtitleConfiguration.Builder(sub.getFixedUrl().toUri())
                .setMimeType(sub.mimeType)
                .setLanguage("_${sub.name}")
                .setId(sub.getId())
                .setSelectionFlags(0)
                .build()
            when (sub.origin) {
                SubtitleOrigin.DOWNLOADED_FILE, SubtitleOrigin.EMBEDDED_IN_VIDEO -> {
                    if (offlineSourceFactory != null) {
                        activeSubtitles.add(sub)
                        SingleSampleMediaSource.Factory(offlineSourceFactory)
                            .createMediaSource(subConfig, TIME_UNSET)
                    } else {
                        null
                    }
                }

                SubtitleOrigin.URL -> {
                    val dataSourceFactory = createOnlineSource(sub.headers, interceptor)
                    activeSubtitles.add(sub)
                    SingleSampleMediaSource.Factory(dataSourceFactory)
                        .createMediaSource(subConfig, TIME_UNSET)
                }
            }
        }
        return Pair(subSources, activeSubtitles)
    }

    /**
     * Creates audio media sources from ExtractorLink's audioTracks
     * @param audioTracks List of audio tracks from ExtractorLink
     * @return List of MediaSource for audio tracks
     */
    private fun getAudioSources(
        audioTracks: List<AudioFile>,
        interceptor: Interceptor?,
    ): List<MediaSource> {
        return audioTracks.mapNotNull { audio ->
            try {
                val mediaItem = getMediaItem(MimeTypes.AUDIO_UNKNOWN, audio.url)
                val dataSourceFactory = createOnlineSource(audio.headers, interceptor)
                DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(mediaItem)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create audio source for ${audio.url}: ${e.message}")
                null
            }
        }
    }

    override fun isActive(): Boolean {
        return exoPlayer != null
    }

    @MainThread
    private fun loadTorrent(context: Context, link: ExtractorLink) {
        ioSafe {
            // we check exoPlayer a lot here, and that is because we don't want to load exo after
            // the user has left the player, in the case that the user click back when this is
            // happening
            try {
                if (exoPlayer == null) return@ioSafe
                val (newLink, status) = Torrent.transformLink(link)
                val hash = status.hash
                if (exoPlayer == null) return@ioSafe
                runOnMainThread {
                    if (exoPlayer == null) return@runOnMainThread
                    releasePlayer()
                    if (hash != null) {
                        torrentEventLooper(hash)
                    }
                    loadOnlinePlayer(context, newLink)
                }
            } catch (t: Throwable) {
                event(ErrorEvent(t))
            }
        }
    }

    @SuppressLint("UnsafeOptInUsageError")
    @MainThread
    private fun loadOnlinePlayer(context: Context, link: ExtractorLink, retry: Boolean = false) {
        Log.i(TAG, "loadOnlinePlayer $link")
        try {
            val mime = when (link.type) {
                ExtractorLinkType.M3U8 -> MimeTypes.APPLICATION_M3U8
                ExtractorLinkType.DASH -> MimeTypes.APPLICATION_MPD
                ExtractorLinkType.VIDEO -> MimeTypes.VIDEO_MP4
                ExtractorLinkType.TORRENT, ExtractorLinkType.MAGNET -> {
                    // we check settings first, todo cleanup
                    val default = TvType.entries.toTypedArray()
                        .sorted()
                        .filter { it != TvType.NSFW }
                        .map { it.ordinal }

                    val defaultSet = default.map { it.toString() }.toSet()
                    val currentPrefMedia = try {
                        PreferenceManager.getDefaultSharedPreferences(context)
                            .getStringSet(
                                context.getString(R.string.prefer_media_type_key),
                                defaultSet
                            )
                            ?.mapNotNull { it.toIntOrNull() ?: return@mapNotNull null }
                    } catch (_: Throwable) {
                        null
                    } ?: default

                    if (!currentPrefMedia.contains(TvType.Torrent.ordinal)) {
                        val errorMessage = context.getString(R.string.torrent_preferred_media)
                        event(ErrorEvent(ErrorLoadingException(errorMessage)))
                        return
                    }

                    if (Torrent.hasAcceptedTorrentForThisSession == false) {
                        val errorMessage = context.getString(R.string.torrent_not_accepted)
                        event(ErrorEvent(ErrorLoadingException(errorMessage)))
                        return
                    }
                    // load the initial UI, we require an exoPlayer to be alive
                    if (!retry) {
                        // this causes a *bug* that restarts all torrents from 0
                        // but I would call this a feature
                        releasePlayer()
                        loadExo(context, listOf(), listOf())
                    }
                    event(
                        StatusEvent(
                            wasPlaying = CSPlayerLoading.IsPlaying,
                            isPlaying = CSPlayerLoading.IsBuffering
                        )
                    )

                    if (Torrent.hasAcceptedTorrentForThisSession == true) {
                        loadTorrent(context, link)
                        return
                    }

                    val builder: AlertDialog.Builder = AlertDialog.Builder(context)

                    val dialogClickListener =
                        DialogInterface.OnClickListener { _, which ->
                            when (which) {
                                DialogInterface.BUTTON_POSITIVE -> {
                                    Torrent.hasAcceptedTorrentForThisSession = true
                                    loadTorrent(context, link)
                                }

                                DialogInterface.BUTTON_NEGATIVE -> {
                                    Torrent.hasAcceptedTorrentForThisSession = false
                                    val errorMessage =
                                        context.getString(R.string.torrent_not_accepted)
                                    event(ErrorEvent(ErrorLoadingException(errorMessage)))
                                }
                            }
                        }

                    builder.setTitle(R.string.play_torrent_button)
                        .setMessage(R.string.torrent_info)
                        // Ensure that the user will not accidentally start a torrent session.
                        .setCancelable(false).setOnCancelListener {
                            val errorMessage = context.getString(R.string.torrent_not_accepted)
                            event(ErrorEvent(ErrorLoadingException(errorMessage)))
                        }
                        .setPositiveButton(R.string.ok, dialogClickListener)
                        .setNegativeButton(R.string.go_back, dialogClickListener)
                        .show().setDefaultFocus()

                    return
                }
            }

            currentLink = link


            val mediaItems = when (link) {
                is ExtractorLinkPlayList -> link.playlist.map {
                    MediaItemSlice(getMediaItem(mime, it.url), it.durationUs)
                }

                is DrmExtractorLink -> {
                    listOf(
                        // Single sliced list with unset length
                        MediaItemSlice(
                            getMediaItem(mime, link.url), Long.MIN_VALUE,
                            drm = DrmMetadata(
                                kid = link.kid,
                                key = link.key,
                                uuid = link.uuid.toJavaUuid(),
                                kty = link.kty,
                                licenseUrl = link.licenseUrl,
                                keyRequestParameters = link.keyRequestParameters,
                            )
                        )
                    )
                }

                else -> listOf(
                    // Single sliced list with unset length
                    MediaItemSlice(getMediaItem(mime, link.url), Long.MIN_VALUE)
                )
            }

            // For DASH or HLS single streams (non-playlist), prefer the player's default
            // live position instead of starting at 0. Use TIME_UNSET to let ExoPlayer pick
            // the live/default position when no explicit start position was provided.
            if (playbackPosition == 0L && (link.type == ExtractorLinkType.M3U8 || link.type == ExtractorLinkType.DASH)) {
                playbackPosition = TIME_UNSET
            }

            val provider = getApiFromNameNull(link.source)
            val interceptor: Interceptor? = provider?.getVideoInterceptor(link)

            val onlineSourceFactory =
                createVideoSource(
                    link = link,
                    // The standard engine downloads over OkHttp, like NuvioTV, not Cronet
                    // and a link with its own interceptor always needs OkHttp
                    engine = if (interceptor != null || useStandardEngine(context)) null
                    else tryCreateEngine(context, simpleCacheSize),
                    interceptor = interceptor
                )

            val offlineSourceFactory = context.createOfflineSource()

            val (subSources, activeSubtitles) = getSubSources(
                offlineSourceFactory = offlineSourceFactory,
                subHelper = subtitleHelper,
                interceptor = interceptor, // Backwards compatibility, needs a new api to work properly
            )

            // Create audio sources from ExtractorLink's audioTracks
            val audioSources = getAudioSources(
                audioTracks = link.audioTracks,
                interceptor = interceptor, // Backwards compatibility, needs a new api to work properly
            )

            subtitleHelper.setActiveSubtitles(activeSubtitles.toSet())

            loadExo(
                context = context,
                mediaSlices = mediaItems,
                subSources = subSources,
                audioSources = audioSources,
                onlineSource = onlineSourceFactory
            )
        } catch (t: Throwable) {
            Log.e(TAG, "loadOnlinePlayer error", t)
            event(ErrorEvent(t))
        }
    }

    override fun reloadPlayer(context: Context) {
        Log.i(TAG, "reloadPlayer")

        releasePlayer(false)
        currentLink?.let {
            loadOnlinePlayer(context, it)
        } ?: currentDownloadedFile?.let {
            loadOfflinePlayer(context, it)
        }
    }

    private val tracksAnalyticsListener = object : AnalyticsListener {

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            videoDecoderName = decoderName
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            // Fires before the first frame is shown, so the display can switch while buffering.
            // It fires again whenever the video is re-read (track change, reload). If the real
            // rate of this file was measured, that one wins over the rate the file states,
            // else the TV went back to e.g. 24.000 Hz for 23.976 fps video
            val measured = frameRateKey?.let { synchronized(measuredFrameRates) { measuredFrameRates[it] } }
            val rate = measured ?: format.frameRate
            if (format.width > 0 && format.height > 0) {
                videoWidth = format.width
                videoHeight = format.height
            }
            if (rate > 0f) {
                event(FrameRateEvent(rate, format.width.coerceAtLeast(0), format.height.coerceAtLeast(0)))
            }
            event(TracksChangedEvent())
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            event(TracksChangedEvent())
        }

        override fun onVideoDisabled(
            eventTime: AnalyticsListener.EventTime,
            decoderCounters: DecoderCounters
        ) {
            event(TracksChangedEvent())
        }

        override fun onAudioDisabled(
            eventTime: AnalyticsListener.EventTime,
            decoderCounters: DecoderCounters
        ) {
            event(TracksChangedEvent())
        }
    }

}
