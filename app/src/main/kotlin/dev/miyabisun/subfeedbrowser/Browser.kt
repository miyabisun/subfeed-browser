package dev.miyabisun.subfeedbrowser

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate.ContentPermission
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.OrientationController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequestError

/** A page that did not load. */
data class Failure(
    val url: String,
    val reason: LoadFailure,
)

/** One screen's browsing session and what the app remembers about it. */
class Page(
    val screen: Screen,
) {
    val session =
        GeckoSession(
            GeckoSessionSettings
                .Builder()
                .suspendMediaWhenInactive(screen != Screen.VIDEO)
                .build(),
        )
    var url: String? = null
    var canGoBack = false
    var fullScreen = false
    var progress = 100
    var failure: Failure? = null
    var turnedAway = false

    /** The user pulled the page down to read it again, and that load is not over. */
    var reloading = false

    /** The page asked for the whole screen for its video: a phone on its side. */
    var stage = false

    /** Last applied GeckoSession active/priority flags to avoid redundant engine IPC. */
    var lastActive: Boolean? = null
    var lastPriority: Int? = null
}

/**
 * The browser engine and its screens. It outlives the Activity, so a rebuilt Activity finds the
 * list and the video as they were.
 */
class Browser private constructor(
    context: Context,
) {
    private val appContext = context.applicationContext

    /** The Activity, while there is one. */
    interface Window {
        /** Show the state of this browser. */
        fun render()

        fun openInBrowser(url: String)

        /** Follow a page's request to hold the screen in one orientation; null lets it turn again. */
        fun holdOrientation(orientation: Int?)

        /**
         * Let the user pick from what a page offers in a `<select>`, one line or `many`. `done`
         * gets the ids picked, or null when the user picked nothing.
         */
        fun choose(
            title: String?,
            rows: List<ChoiceRow>,
            many: Boolean,
            done: (List<String>?) -> Unit,
        )

        /** Show the user what a page has to say (`alert`). `done` when it was read. */
        fun tell(
            message: String?,
            done: () -> Unit,
        )

        /** Ask the user what a page asks (`confirm`). `done` gets the answer, or null for none. */
        fun ask(
            message: String?,
            done: (Boolean?) -> Unit,
        )

        /** Open Android's share sheet for what a page wants to share. Returns whether it opened. */
        fun share(content: ShareContent): Boolean

        /** Run the in-app release update check on behalf of the host page. */
        fun checkForUpdate()

        fun close()
    }

    private val runtime =
        GeckoRuntime.create(
            context,
            GeckoRuntimeSettings
                .Builder()
                .consoleOutput(BuildConfig.DEBUG)
                .remoteDebuggingEnabled(BuildConfig.DEBUG)
                .glMsaaLevel(0)
                .extensionsProcessEnabled(false)
                .build(),
        )

    /**
     * What a page asks the browser to ask the user. Without an Activity there is nobody to ask,
     * and the engine answers for itself: nothing picked, nothing agreed to. It stands before the
     * screens in this class, which take it as they are made.
     */
    private val prompts =
        object : PromptDelegate {
            override fun onChoicePrompt(
                session: GeckoSession,
                prompt: PromptDelegate.ChoicePrompt,
            ): GeckoResult<PromptDelegate.PromptResponse>? {
                val window = window ?: return null
                val answer = GeckoResult<PromptDelegate.PromptResponse>()
                val many = prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE
                window.choose(
                    prompt.title ?: prompt.message,
                    choiceRows(prompt.choices.map(::choice)),
                    many,
                ) { picked ->
                    answer.complete(
                        when {
                            picked == null -> prompt.dismiss()
                            many -> prompt.confirm(picked.toTypedArray())
                            else -> picked.firstOrNull()?.let(prompt::confirm) ?: prompt.dismiss()
                        },
                    )
                }
                return answer
            }

            override fun onAlertPrompt(
                session: GeckoSession,
                prompt: PromptDelegate.AlertPrompt,
            ): GeckoResult<PromptDelegate.PromptResponse>? {
                val window = window ?: return null
                val answer = GeckoResult<PromptDelegate.PromptResponse>()
                window.tell(prompt.message) { answer.complete(prompt.dismiss()) }
                return answer
            }

            override fun onButtonPrompt(
                session: GeckoSession,
                prompt: PromptDelegate.ButtonPrompt,
            ): GeckoResult<PromptDelegate.PromptResponse>? {
                val window = window ?: return null
                val answer = GeckoResult<PromptDelegate.PromptResponse>()
                window.ask(prompt.message) { agreed ->
                    answer.complete(
                        when (agreed) {
                            true -> prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)
                            false -> prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)
                            null -> prompt.dismiss()
                        },
                    )
                }
                return answer
            }

            override fun onSharePrompt(
                session: GeckoSession,
                prompt: PromptDelegate.SharePrompt,
            ): GeckoResult<PromptDelegate.PromptResponse>? {
                val window = window ?: return null
                val content =
                    shareContent(prompt.title, prompt.text, prompt.uri)
                        ?: return GeckoResult.fromValue(prompt.confirm(PromptDelegate.SharePrompt.Result.ABORT))
                val result =
                    if (window.share(content)) {
                        PromptDelegate.SharePrompt.Result.SUCCESS
                    } else {
                        PromptDelegate.SharePrompt.Result.FAILURE
                    }
                return GeckoResult.fromValue(prompt.confirm(result))
            }

            private fun choice(from: PromptDelegate.ChoicePrompt.Choice): Choice =
                Choice(from.id, from.label, from.selected, from.disabled, from.separator, from.items?.map(::choice))
        }

    val feed = open(Screen.FEED)
    var video: Page? = null
        private set

    /** Video address kept across automatic background release so foreground return restores it. */
    var suspendedVideoUrl: String? = null
        private set

    /**
     * A window the list opened for Google: its sign-in, or its question whether the list may read
     * the user's subscriptions. In front of everything while it is there, and one engine with
     * YouTube, so a sign-in in either serves both.
     */
    var popup: Page? = null
        private set

    /** Which of the list and YouTube is in front, under a window that may be open over them. */
    var front = Screen.FEED
        private set
    val frontPage get() = popup ?: video?.takeIf { front == Screen.VIDEO } ?: feed

    /** Whether the page in front has the whole screen: no bars of the system, nothing of the list. */
    val immersive get() = frontPage.run { fullScreen || stage }

    /** Whether pulling the page in front down from its top reads it again now. */
    val pulls get() = frontPage.run { reloadsOnPull(screen, fullScreen || stage, reloading || progress < 100, url) }

    /** Where the part of the list that stays in view above a video ends, as the list reported it. */
    var keep = 0
        private set

    /** Where what that part has opened out of itself ends: a menu under a header. */
    var keepOver = 0
        private set

    /** The active GeckoView media session of the video screen, if any. */
    private var mediaSession: MediaSession? = null

    /** Whether the video screen is currently playing media. */
    var mediaPlaying = false
        private set

    /** Title and artist reported by YouTube's MediaSession for notifications. */
    var mediaTitle: String? = null
        private set
    var mediaArtist: String? = null
        private set

    /** Dimensions of the active video element when reported, for PiP aspect ratio. */
    var mediaWidth = 0
        private set
    var mediaHeight = 0
        private set

    var window: Window? = null
        set(value) {
            field = value
            if (value == null) {
                inPip = false
                // Stopping the Activity destroys SurfaceViews, which causes GeckoView to call
                // setActive(false) internally; clear cached flags so activate() re-asserts them.
                feed.lastActive = null
                video?.lastActive = null
                popup?.lastActive = null
            } else {
                restoreSuspendedVideo()
            }
            activate()
            syncIdleVideoRelease()
        }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val alarmManager by lazy { appContext.getSystemService(AlarmManager::class.java) }
    private val idleVideoAlarmIntent: PendingIntent by lazy {
        PendingIntent.getBroadcast(
            appContext,
            IDLE_VIDEO_ALARM_REQUEST_CODE,
            Intent(appContext, IdleVideoReleaseReceiver::class.java)
                .setAction(IdleVideoReleaseReceiver.ACTION_RELEASE_IDLE_VIDEO),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
    private var idleVideoDeadlineElapsedMs: Long? = null
    internal var idleVideoReleaseDelayMs: Long = IDLE_VIDEO_RELEASE_MS
    private val releaseIdleVideo = Runnable { onIdleVideoReleaseTimeout() }
    private var feedVisible = true
    private var inPip = false
    private var feedGrace = false
    private val endFeedGrace =
        Runnable {
            feedGrace = false
            activate()
        }

    private var feedUrl: String? = null

    /** The network the device reported last. */
    var link: Link? = null
        private set

    // Pages load only once the extension listens, so the first page can already talk to the app.
    private var extension: WebExtension? = null
    private var extensionReady = false
    private var afterExtension: (() -> Unit)? = null

    init {
        runtime.orientationController.delegate =
            object : OrientationController.OrientationDelegate {
                override fun onOrientationLock(orientation: Int): GeckoResult<AllowOrDeny> {
                    window?.holdOrientation(orientation)
                    return GeckoResult.allow()
                }

                override fun onOrientationUnlock() {
                    window?.holdOrientation(null)
                }
            }
        runtime.webExtensionController.installBuiltIn(EXTENSION).accept(
            { installed ->
                extension = installed
                if (installed != null) {
                    feed.session.webExtensionController.setMessageDelegate(installed, feedMessages, NATIVE_APP)
                }
                extensionReady()
            },
            { extensionReady() },
        )
    }

    /** Pass on what changed on the device, so pages follow the system's light and dark. */
    fun configurationChanged(configuration: Configuration) = runtime.configurationChanged(configuration)

    /** Show the list at `url`. Loads it only when it is not the list already there. */
    fun showFeed(url: String) {
        if (url == feedUrl) return
        feedUrl = url
        val load = {
            feed.failure = null
            feed.session.loadUri(url)
        }
        if (extensionReady) load() else afterExtension = load
    }

    fun back() {
        val page = frontPage
        when (backAction(page.screen, page.fullScreen, page.canGoBack)) {
            BackAction.EXIT_FULL_SCREEN -> {
                page.session.exitFullScreen()
            }

            BackAction.GO_BACK -> {
                page.failure = null
                page.session.goBack()
            }

            BackAction.CLOSE_POPUP -> {
                closePopup()
            }

            BackAction.SHOW_FEED -> {
                closeVideo()
            }

            BackAction.CLOSE_APP -> {
                window?.close()
            }
        }
        window?.render()
    }

    /** The user saved the address of the list, changed or not: read it now. */
    fun feedSaved(url: String) {
        feedUrl = null
        showFeed(url)
        window?.render()
    }

    /** Load the page in front again after it failed. */
    fun retry() {
        reload(frontPage)
        window?.render()
    }

    /** The user pulled the page in front down from its top and let go. Adds nothing to go back to. */
    fun pulled() {
        val page = frontPage
        if (pulls) {
            page.reloading = true
            page.session.reload()
        }
        window?.render()
    }

    /** The app came back to the front. */
    fun foreground() = nudge(Nudge.Foreground)

    /** The device reported the network it is on; null is none. */
    fun network(now: Link?) {
        val before = link
        link = now
        nudge(Nudge.Network(before, now))
    }

    /** Pages that failed may be within reach now. Every screen: a video is not left failed behind the list. */
    private fun nudge(nudge: Nudge) {
        for (page in listOfNotNull(feed, video, popup)) {
            if (loadsAgain(page.failure != null, nudge)) reload(page)
        }
        window?.render()
    }

    /**
     * Updates whether the feed surface is currently shown and whether the Activity is in PiP,
     * then reconciles session active/priority flags (re-asserting any session just detached).
     */
    fun updateVisibility(
        feedVisible: Boolean,
        pip: Boolean,
    ) {
        this.feedVisible = feedVisible
        this.inPip = pip
        if (feedVisible && feedGrace) {
            mainHandler.removeCallbacks(endFeedGrace)
            feedGrace = false
        }
        activate()
        syncIdleVideoRelease()
    }

    /**
     * Notes that a GeckoView released `session`, which causes GeckoView to call `setActive(false)`
     * internally; clears the cached active flag so `activate()` re-asserts it when needed.
     */
    fun sessionDetached(session: GeckoSession) {
        for (page in listOfNotNull(feed, video, popup)) {
            if (page.session === session) page.lastActive = null
        }
    }

    /** Re-asserts video session activity after its SurfaceView is destroyed during playback. */
    fun reassertBackgroundMedia() {
        if (!mediaPlaying) return
        video?.lastActive = null
        activate()
    }

    private fun reload(page: Page) {
        val failed = page.failure ?: return
        page.failure = null
        activate()
        // Past the engine's caches: it remembers for a while that a name did not resolve.
        page.session.load(GeckoSession.Loader().uri(failed.url).flags(GeckoSession.LOAD_FLAGS_BYPASS_CACHE))
    }

    private fun extensionReady() {
        extensionReady = true
        afterExtension?.invoke()
        afterExtension = null
    }

    /** Resume media playback on the video screen, e.g. from the playback notification. */
    fun playMedia() {
        mediaSession?.play()
    }

    /** Pause media playback on the video screen, e.g. from the playback notification. */
    fun pauseMedia() {
        mediaSession?.pause()
    }

    /** Toggle media playback on the video screen, e.g. from Picture-in-Picture controls. */
    fun toggleMedia() {
        if (mediaPlaying) pauseMedia() else playMedia()
    }

    /** Stop media playback and dismiss the ongoing playback service. */
    fun stopMedia() {
        mediaSession?.pause()
        mediaSession?.stop()
        mediaPlaying = false
        activate()
        syncIdleVideoRelease()
        MediaPlaybackService.stop(appContext)
        window?.render()
    }

    private fun openVideo(url: String) {
        // A fresh session each time: back then runs out at the video the list opened.
        cancelIdleVideoRelease()
        suspendedVideoUrl = null
        resetMedia()
        video?.session?.close()
        val page = open(Screen.VIDEO)
        extension?.let { page.session.webExtensionController.setMessageDelegate(it, videoMessages, NATIVE_APP) }
        video = page
        front = Screen.VIDEO
        // Keep the feed briefly active after opening a video so its watched-status request finishes
        // even if the header is hidden immediately (stage, fullscreen, or kept == 0).
        mainHandler.removeCallbacks(endFeedGrace)
        feedGrace = true
        mainHandler.postDelayed(endFeedGrace, FEED_GRACE_MS)
        activate()
        syncIdleVideoRelease()
        page.session.loadUri(url)
        window?.render()
    }

    private fun restoreVideo(url: String) {
        cancelIdleVideoRelease()
        suspendedVideoUrl = null
        resetMedia()
        val page = open(Screen.VIDEO)
        extension?.let { page.session.webExtensionController.setMessageDelegate(it, videoMessages, NATIVE_APP) }
        video = page
        front = Screen.VIDEO
        page.session.loadUri(url)
    }

    private fun restoreSuspendedVideo() {
        when (
            val action =
                idleVideoRestoreAction(
                    windowVisible = window != null,
                    front = front,
                    hasVideo = video != null,
                    hasPopup = popup != null,
                    suspendedVideoUrl = suspendedVideoUrl,
                )
        ) {
            IdleVideoRestoreAction.None -> {
                return
            }

            is IdleVideoRestoreAction.Restore -> {
                restoreVideo(action.url)
            }

            IdleVideoRestoreAction.FallbackToFeed -> {
                suspendedVideoUrl = null
                front = Screen.FEED
            }
        }
    }

    private fun syncIdleVideoRelease() {
        when (
            idleVideoTimerAction(
                windowVisible = window != null,
                pip = inPip,
                hasVideo = video != null,
                mediaPlaying = mediaPlaying,
                timerArmed = idleVideoDeadlineElapsedMs != null,
            )
        ) {
            IdleVideoTimerAction.SCHEDULE -> scheduleIdleVideoRelease()
            IdleVideoTimerAction.CANCEL -> cancelIdleVideoRelease()
            IdleVideoTimerAction.KEEP -> Unit
        }
    }

    private fun scheduleIdleVideoRelease() {
        val delayMs = idleVideoReleaseDelayMs.coerceAtLeast(0L)
        val deadline = SystemClock.elapsedRealtime() + delayMs
        idleVideoDeadlineElapsedMs = deadline
        mainHandler.removeCallbacks(releaseIdleVideo)
        mainHandler.postDelayed(releaseIdleVideo, delayMs)
        runCatching {
            alarmManager.set(AlarmManager.ELAPSED_REALTIME, deadline, idleVideoAlarmIntent)
        }
    }

    private fun cancelIdleVideoRelease() {
        if (idleVideoDeadlineElapsedMs == null) return
        idleVideoDeadlineElapsedMs = null
        mainHandler.removeCallbacks(releaseIdleVideo)
        runCatching {
            alarmManager.cancel(idleVideoAlarmIntent)
        }
    }

    internal fun onIdleVideoReleaseTimeout() {
        val now = SystemClock.elapsedRealtime()
        val deadline = idleVideoDeadlineElapsedMs
        val page = video
        when (
            val outcome =
                idleVideoTimeoutOutcome(
                    windowVisible = window != null,
                    pip = inPip,
                    hasVideo = page != null,
                    mediaPlaying = mediaPlaying,
                    videoUrl = page?.url,
                    failedUrl = page?.failure?.url,
                    nowElapsedMs = now,
                    deadlineElapsedMs = deadline,
                )
        ) {
            IdleVideoTimeoutOutcome.Ignore -> {
                val stillEligible = window == null && !inPip && page != null && !mediaPlaying
                if (!stillEligible || deadline == null) {
                    cancelIdleVideoRelease()
                }
            }

            is IdleVideoTimeoutOutcome.Release -> {
                cancelIdleVideoRelease()
                mainHandler.removeCallbacks(endFeedGrace)
                feedGrace = false
                resetMedia()
                page?.session?.close()
                video = null
                suspendedVideoUrl = outcome.savedUrl
                front = outcome.nextFront
                activate()
            }
        }
    }

    /** The window the engine is about to fill for a page of the list. The engine opens its session. */
    private fun openPopup(): Page {
        popup?.session?.close()
        val page = open(Screen.POPUP, attach = false)
        popup = page
        activate()
        window?.render()
        return page
    }

    private fun closePopup() {
        popup?.session?.close()
        popup = null
        restoreSuspendedVideo()
        activate()
        syncIdleVideoRelease()
    }

    private fun closeVideo() {
        cancelIdleVideoRelease()
        suspendedVideoUrl = null
        mainHandler.removeCallbacks(endFeedGrace)
        feedGrace = false
        resetMedia()
        video?.session?.close()
        video = null
        front = Screen.FEED
        window?.holdOrientation(null)
        activate()
    }

    private fun resetMedia() {
        mediaSession = null
        mediaPlaying = false
        mediaTitle = null
        mediaArtist = null
        mediaWidth = 0
        mediaHeight = 0
        MediaPlaybackService.stop(appContext)
    }

    private fun syncPlaybackService() {
        MediaPlaybackService.sync(appContext, mediaTitle, mediaArtist, mediaPlaying)
    }

    /**
     * Activates only the sessions needed for the current UI state and assigns high priority to the
     * foreground screen. Skips redundant calls to avoid Gecko IPC overhead.
     */
    private fun activate() {
        val state =
            sessionActivity(
                windowVisible = window != null,
                pip = inPip,
                screen = frontPage.screen,
                hasVideo = video != null,
                hasPopup = popup != null,
                feedVisible = feedVisible,
                feedGrace = feedGrace,
                videoFailed = video?.failure != null,
                mediaPlaying = mediaPlaying,
            )
        applySessionState(feed, state.feedActive, state.priority == Screen.FEED)
        video?.let { applySessionState(it, state.videoActive, state.priority == Screen.VIDEO) }
        popup?.let { applySessionState(it, state.popupActive, state.priority == Screen.POPUP) }
    }

    private fun applySessionState(
        page: Page,
        active: Boolean,
        highPriority: Boolean,
    ) {
        if (page.lastActive != active) {
            page.lastActive = active
            page.session.setActive(active)
        }
        val priority = if (highPriority) GeckoSession.PRIORITY_HIGH else GeckoSession.PRIORITY_DEFAULT
        if (page.lastPriority != priority) {
            page.lastPriority = priority
            page.session.setPriorityHint(priority)
        }
    }

    /** `attach` is false for a window the engine itself opens, which must reach it unopened. */
    private fun open(
        screen: Screen,
        attach: Boolean = true,
    ): Page {
        val page = Page(screen)
        val session = page.session
        session.navigationDelegate =
            object : NavigationDelegate {
                override fun onLoadRequest(
                    session: GeckoSession,
                    request: NavigationDelegate.LoadRequest,
                ): GeckoResult<AllowOrDeny> {
                    if (screen == Screen.VIDEO && video !== page) return GeckoResult.deny()
                    val newWindow = request.target == NavigationDelegate.TARGET_WINDOW_NEW
                    val allow =
                        when (val route = route(screen, request.uri, newWindow)) {
                            Route.Stay -> {
                                // There are no extra windows: what asks for one loads in place.
                                if (newWindow) session.loadUri(request.uri)
                                !newWindow
                            }

                            is Route.Video -> {
                                openVideo(route.url)
                                false
                            }

                            // The engine asks for the window itself next, in onNewSession.
                            is Route.Popup -> {
                                true
                            }

                            is Route.Browser -> {
                                window?.openInBrowser(route.url)
                                false
                            }

                            Route.Refuse -> {
                                false
                            }
                        }
                    // Turning away a redirect ends the load it belongs to; the engine reports that
                    // as an error, which is no failure to show.
                    page.turnedAway = !allow && request.isRedirect
                    return if (allow) GeckoResult.allow() else GeckoResult.deny()
                }

                override fun onNewSession(
                    session: GeckoSession,
                    uri: String,
                ): GeckoResult<GeckoSession>? {
                    if (route(screen, uri, newWindow = true) !is Route.Popup) return null
                    return GeckoResult.fromValue(openPopup().session)
                }

                override fun onLocationChange(
                    session: GeckoSession,
                    url: String?,
                    permissions: List<ContentPermission>,
                    hasUserGesture: Boolean,
                ) {
                    val moved = screen == Screen.FEED && listMoved(front, page.url, url)
                    page.url = url
                    if (moved) {
                        closeVideo()
                        window?.render()
                    }
                }

                override fun onCanGoBack(
                    session: GeckoSession,
                    canGoBack: Boolean,
                ) {
                    page.canGoBack = canGoBack
                }

                override fun onLoadError(
                    session: GeckoSession,
                    uri: String?,
                    error: WebRequestError,
                ): GeckoResult<String>? {
                    if (screen == Screen.VIDEO && video !== page) return null
                    if (page.turnedAway) {
                        page.turnedAway = false
                    } else if (uri != null) {
                        page.failure = Failure(uri, loadFailure(error.code))
                        activate()
                    }
                    window?.render()
                    return null
                }
            }
        session.progressDelegate =
            object : GeckoSession.ProgressDelegate {
                override fun onPageStart(
                    session: GeckoSession,
                    url: String,
                ) {
                    // What the list kept in view belongs to the page that is going away, and so
                    // does the whole screen a video asked for.
                    var keptCleared = false
                    if (clearsKeptOnPageStart(screen, url)) {
                        keptCleared = keep != 0 || keepOver != 0
                        keep = 0
                        keepOver = 0
                    }
                    page.stage = false
                    if (keptCleared) window?.render()
                }

                override fun onPageStop(
                    session: GeckoSession,
                    success: Boolean,
                ) {
                    // A load that ends early never reports the last of its progress.
                    val changed = page.progress != 100 || page.reloading
                    page.progress = 100
                    page.reloading = false
                    if (changed && page === frontPage) window?.render()
                }

                override fun onProgressChange(
                    session: GeckoSession,
                    progress: Int,
                ) {
                    if (page.progress == progress) return
                    page.progress = progress
                    if (page === frontPage) window?.render()
                }
            }
        session.contentDelegate =
            object : GeckoSession.ContentDelegate {
                override fun onFullScreen(
                    session: GeckoSession,
                    fullScreen: Boolean,
                ) {
                    if (screen == Screen.VIDEO && video !== page) return
                    page.fullScreen = fullScreen
                    window?.render()
                }

                // The page closed its own window: the question a window was opened for is answered.
                override fun onCloseRequest(session: GeckoSession) {
                    if (popup !== page) return
                    closePopup()
                    window?.render()
                }

                override fun onCrash(session: GeckoSession) = reopen()

                override fun onKill(session: GeckoSession) = reopen()

                // The engine closed the session; bring its page back. A window the list opened
                // cannot answer the list any more: it goes, and the list may ask again.
                private fun reopen() {
                    if (screen == Screen.POPUP) return onCloseRequest(session)
                    if (screen == Screen.VIDEO && video !== page) return
                    page.fullScreen = false
                    page.reloading = false
                    page.stage = false
                    page.lastActive = null
                    page.lastPriority = null
                    session.open(runtime)
                    page.url?.let(session::loadUri)
                    activate()
                    window?.render()
                }
            }
        session.permissionDelegate =
            object : PermissionDelegate {
                override fun onContentPermissionRequest(
                    session: GeckoSession,
                    permission: ContentPermission,
                ): GeckoResult<Int> {
                    val autoplay =
                        permission.permission == PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE ||
                            permission.permission == PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE
                    val answer = if (autoplay) ContentPermission.VALUE_ALLOW else ContentPermission.VALUE_PROMPT
                    return GeckoResult.fromValue(answer)
                }
            }
        if (screen == Screen.VIDEO) {
            session.mediaSessionDelegate =
                object : MediaSession.Delegate {
                    override fun onActivated(
                        session: GeckoSession,
                        mediaSession: MediaSession,
                    ) {
                        if (video !== page) return
                        this@Browser.mediaSession = mediaSession
                    }

                    override fun onDeactivated(
                        session: GeckoSession,
                        mediaSession: MediaSession,
                    ) {
                        if (video !== page) return
                        resetMedia()
                        activate()
                        syncIdleVideoRelease()
                        window?.render()
                    }

                    override fun onMetadata(
                        session: GeckoSession,
                        mediaSession: MediaSession,
                        meta: MediaSession.Metadata,
                    ) {
                        if (video !== page) return
                        if (mediaTitle == meta.title && mediaArtist == meta.artist) return
                        mediaTitle = meta.title
                        mediaArtist = meta.artist
                        syncPlaybackService()
                    }

                    override fun onPlay(
                        session: GeckoSession,
                        mediaSession: MediaSession,
                    ) {
                        if (video !== page) return
                        this@Browser.mediaSession = mediaSession
                        mediaPlaying = true
                        activate()
                        syncIdleVideoRelease()
                        syncPlaybackService()
                        window?.render()
                    }

                    override fun onPause(
                        session: GeckoSession,
                        mediaSession: MediaSession,
                    ) {
                        if (video !== page) return
                        mediaPlaying = false
                        activate()
                        syncIdleVideoRelease()
                        syncPlaybackService()
                        window?.render()
                    }

                    override fun onStop(
                        session: GeckoSession,
                        mediaSession: MediaSession,
                    ) {
                        if (video !== page) return
                        mediaPlaying = false
                        activate()
                        syncIdleVideoRelease()
                        MediaPlaybackService.stop(appContext)
                        window?.render()
                    }

                    override fun onFullscreen(
                        session: GeckoSession,
                        mediaSession: MediaSession,
                        enabled: Boolean,
                        meta: MediaSession.ElementMetadata?,
                    ) {
                        if (video !== page || meta == null) return
                        val width = safeDimension(meta.width)
                        val height = safeDimension(meta.height)
                        if (width > 0 && height > 0) {
                            mediaWidth = width
                            mediaHeight = height
                            window?.render()
                        }
                    }
                }
        }
        session.promptDelegate = prompts
        if (attach) session.open(runtime)
        return page
    }

    private val feedMessages =
        object : WebExtension.MessageDelegate {
            override fun onMessage(
                nativeApp: String,
                message: Any,
                sender: WebExtension.MessageSender,
            ): GeckoResult<Any>? {
                if (sender.session !== feed.session || !sender.isTopLevel || message !is JSONObject) return null
                val type = message.opt("type")
                if (asksForHostInfo(type)) {
                    return GeckoResult.fromValue(BuildConfig.VERSION_NAME)
                }
                if (asksToCheckUpdate(type)) {
                    window?.checkForUpdate()
                    return null
                }
                openVideoUrl(type, message.opt("url"))?.let {
                    openVideo(it)
                    return null
                }
                keepBottom(type, message.opt("bottom"))?.let { nextKeep ->
                    val nextKeepOver = keepBottom(type, message.opt("over")) ?: 0
                    if (keep != nextKeep || keepOver != nextKeepOver) {
                        keep = nextKeep
                        keepOver = nextKeepOver
                        window?.render()
                    }
                }
                return null
            }
        }

    private val videoMessages =
        object : WebExtension.MessageDelegate {
            override fun onMessage(
                nativeApp: String,
                message: Any,
                sender: WebExtension.MessageSender,
            ): GeckoResult<Any>? {
                val page = video
                if (page == null || sender.session !== page.session || !sender.isTopLevel ||
                    message !is JSONObject
                ) {
                    return null
                }
                val type = message.opt("type")
                if (asksToGoBack(type) && frontPage === page) return null.also { back() }
                stageRequest(type, message.opt("on"))?.let { on ->
                    if (page.stage != on) {
                        page.stage = on
                        window?.render()
                    }
                }
                return null
            }
        }

    companion object {
        private const val EXTENSION = "resource://android/assets/extension/"
        private const val NATIVE_APP = "browser"
        private const val FEED_GRACE_MS = 3_000L
        private const val IDLE_VIDEO_ALARM_REQUEST_CODE = 20

        private var instance: Browser? = null

        fun of(context: Context): Browser = instance ?: Browser(context.applicationContext).also { instance = it }

        /** Fires the idle release check when woken by the background alarm without cold-starting Gecko. */
        fun releaseIdleVideoIfRunning() {
            instance?.onIdleVideoReleaseTimeout()
        }
    }
}
