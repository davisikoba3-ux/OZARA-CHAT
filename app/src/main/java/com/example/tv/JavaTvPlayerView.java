package com.example.tv;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import com.example.data.LiveTvPlaybackConfig;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * Dedicated Java-environment Live TV player supporting fast HLS/Media3 startup,
 * Referer + multi-User-Agent HTTP retry (up to 3 retries), Android MediaPlayer fallback,
 * WebView embed + hls.js fallback, 10s overall startup timeout, and clean offline reporting.
 */
@OptIn(markerClass = UnstableApi.class)
public class JavaTvPlayerView extends FrameLayout {

    public interface OnTvPlayerListener {
        void onLoadingChanged(boolean isLoading);
        void onPlayingChanged(boolean isPlaying);
        void onSingleError(@NonNull String message);
        default void onRetryStatus(@NonNull String statusText) {}
    }

    private final PlayerView playerView;
    private final SurfaceView mediaSurfaceView;
    private final WebView webView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Nullable
    private ExoPlayer exoPlayer;
    @Nullable
    private MediaPlayer fallbackMediaPlayer;
    private boolean surfaceReady = false;

    @Nullable
    private OnTvPlayerListener listener;

    private String currentUrl = "";
    private String currentEmbedUrl = "";
    private String currentReferer = "";
    private boolean currentIsEmbed = false;
    private boolean muted = false;
    private float volumeLevel = 1f;

    // Retry pipeline:
    // 0 -> Initial ExoPlayer (UA 0)
    // 1 -> Retry 1/3 ExoPlayer (UA 1)
    // 2 -> Retry 2/3 Native MediaPlayer fallback
    // 3 -> Retry 3/3 WebView hls.js fallback
    private int attemptIndex = 0;
    private boolean triedMediaPlayer = false;
    private boolean triedWebFallback = false;
    private boolean errorReported = false;
    private boolean released = false;

    private final Runnable attemptWatchdogRunnable = new Runnable() {
        @Override
        public void run() {
            if (released || errorReported) return;
            advanceOrFail("Stream timed out");
        }
    };

    private final Runnable overallTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (released || errorReported) return;
            notifySingleError("Channel Offline - Tap to Retry");
        }
    };

    public JavaTvPlayerView(@NonNull Context context) {
        this(context, null);
    }

    public JavaTvPlayerView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setBackgroundColor(Color.BLACK);

        playerView = new PlayerView(context);
        playerView.setUseController(true);
        playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        playerView.setShutterBackgroundColor(Color.BLACK);
        playerView.setKeepScreenOn(true);
        addView(playerView, new LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
                Gravity.CENTER
        ));

        mediaSurfaceView = new SurfaceView(context);
        mediaSurfaceView.setVisibility(View.GONE);
        mediaSurfaceView.setKeepScreenOn(true);
        mediaSurfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(@NonNull SurfaceHolder holder) {
                surfaceReady = true;
                if (fallbackMediaPlayer != null) {
                    try {
                        fallbackMediaPlayer.setDisplay(holder);
                    } catch (Throwable ignored) {
                    }
                }
            }

            @Override
            public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {}

            @Override
            public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
                surfaceReady = false;
            }
        });
        addView(mediaSurfaceView, new LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
                Gravity.CENTER
        ));

        webView = new WebView(context);
        configureWebView(webView);
        webView.setVisibility(View.GONE);
        addView(webView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView(@NonNull WebView wv) {
        wv.setBackgroundColor(Color.BLACK);
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(wv, true);
        } catch (Throwable ignored) {
        }
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(LiveTvPlaybackConfig.INSTANCE.userAgentForAttempt(0));

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 80 && !errorReported && webView.getVisibility() == View.VISIBLE) {
                    markPlaybackSucceeded();
                }
            }
        });
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (!errorReported && webView.getVisibility() == View.VISIBLE) {
                    markPlaybackSucceeded();
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame() && webView.getVisibility() == View.VISIBLE) {
                    notifySingleError("Channel Offline - Tap to Retry");
                }
            }
        });
    }

    public void setOnTvPlayerListener(@Nullable OnTvPlayerListener listener) {
        this.listener = listener;
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
        applyAudioVolume();
    }

    public void setVolumeLevel(float level) {
        float clamped = Math.max(0f, Math.min(1f, level));
        this.volumeLevel = clamped;
        this.muted = clamped <= 0.01f;
        applyAudioVolume();
    }

    private void applyAudioVolume() {
        float effective = muted ? 0f : volumeLevel;
        if (exoPlayer != null) {
            exoPlayer.setVolume(effective);
        }
        if (fallbackMediaPlayer != null) {
            try {
                fallbackMediaPlayer.setVolume(effective, effective);
            } catch (Throwable ignored) {
            }
        }
    }

    public boolean togglePlayPause() {
        if (exoPlayer != null) {
            boolean nowPlaying = !exoPlayer.isPlaying();
            exoPlayer.setPlayWhenReady(nowPlaying);
            return nowPlaying;
        }
        if (fallbackMediaPlayer != null) {
            try {
                if (fallbackMediaPlayer.isPlaying()) {
                    fallbackMediaPlayer.pause();
                    notifyPlaying(false);
                    return false;
                } else {
                    fallbackMediaPlayer.start();
                    notifyPlaying(true);
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    public void loadChannel(@Nullable String url, @Nullable String embedUrl, boolean isEmbed) {
        loadChannel(url, embedUrl, isEmbed, "");
    }

    public void loadChannel(
            @Nullable String url,
            @Nullable String embedUrl,
            boolean isEmbed,
            @Nullable String referer
    ) {
        String cleanUrl = url != null ? url.trim() : "";
        String cleanEmbed = embedUrl != null ? embedUrl.trim() : "";
        String cleanRef = referer != null ? referer.trim() : "";

        boolean sameTarget = cleanUrl.equals(currentUrl)
                && cleanEmbed.equals(currentEmbedUrl)
                && cleanRef.equals(currentReferer)
                && isEmbed == currentIsEmbed
                && (exoPlayer != null || fallbackMediaPlayer != null || webView.getVisibility() == View.VISIBLE);
        if (sameTarget && !errorReported) {
            return;
        }

        currentUrl = cleanUrl;
        currentEmbedUrl = cleanEmbed;
        currentReferer = cleanRef;
        currentIsEmbed = isEmbed;
        resetAttemptFlags();
        startPlayback();
    }

    public void retryChannel() {
        resetAttemptFlags();
        startPlayback();
    }

    private void resetAttemptFlags() {
        attemptIndex = 0;
        triedMediaPlayer = false;
        triedWebFallback = false;
        errorReported = false;
    }

    private void startPlayback() {
        if (released) return;
        cancelAllTimeouts();
        errorReported = false;
        notifyRetryStatus("");
        notifyLoading(true);
        notifyPlaying(false);
        scheduleOverallTimeout(10_000L);

        if (currentIsEmbed) {
            startWebEmbed(currentEmbedUrl);
        } else if (currentUrl != null && !currentUrl.isEmpty()) {
            startExoStream(currentUrl);
        } else {
            notifySingleError("Channel Offline - Tap to Retry");
        }
    }

    private void advanceOrFail(@NonNull String reason) {
        if (released || errorReported) return;
        boolean isLocalFile = currentUrl != null && (currentUrl.startsWith("/") || currentUrl.startsWith("file://"));
        if (currentIsEmbed || isLocalFile) {
            notifySingleError("Channel Offline - Tap to Retry");
            return;
        }

        if (attemptIndex == 0) {
            attemptIndex = 1;
            notifyRetryStatus("Retrying... 1/3");
            startExoStream(currentUrl);
        } else if (!triedMediaPlayer) {
            attemptIndex = 2;
            notifyRetryStatus("Retrying... 2/3");
            tryNativeMediaPlayerFallback(currentUrl);
        } else if (!triedWebFallback) {
            attemptIndex = 3;
            notifyRetryStatus("Retrying... 3/3");
            switchToWebFallback();
        } else {
            notifySingleError("Channel Offline - Tap to Retry");
        }
    }

    private void startWebEmbed(@NonNull String targetEmbedUrl) {
        releaseExoOnly();
        releaseMediaPlayerOnly();
        if (targetEmbedUrl.isEmpty()) {
            notifySingleError("Channel Offline - Tap to Retry");
            return;
        }
        playerView.setVisibility(View.GONE);
        mediaSurfaceView.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        if (!currentReferer.isEmpty()) {
            Map<String, String> headers = new HashMap<>();
            headers.put("Referer", currentReferer);
            webView.loadUrl(targetEmbedUrl, headers);
        } else {
            webView.loadUrl(targetEmbedUrl);
        }
    }

    private void switchToWebFallback() {
        if (released || currentUrl == null || currentUrl.isEmpty()) {
            notifySingleError("Channel Offline - Tap to Retry");
            return;
        }
        triedWebFallback = true;
        cancelAttemptWatchdog();
        releaseExoOnly();
        releaseMediaPlayerOnly();
        playerView.setVisibility(View.GONE);
        mediaSurfaceView.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        scheduleAttemptWatchdog(4_000L);
        String html = LiveTvPlaybackConfig.INSTANCE.buildHlsWebPlayerHtml(currentUrl);
        String baseUrl = currentReferer.isEmpty() ? "https://localhost/" : currentReferer;
        webView.loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null);
    }

    private void tryNativeMediaPlayerFallback(@NonNull String streamUrl) {
        if (released || streamUrl.isEmpty()) {
            advanceOrFail("No stream URL");
            return;
        }
        triedMediaPlayer = true;
        cancelAttemptWatchdog();
        releaseExoOnly();
        releaseMediaPlayerOnly();
        webView.stopLoading();
        webView.setVisibility(View.GONE);
        playerView.setVisibility(View.GONE);
        mediaSurfaceView.setVisibility(View.VISIBLE);

        try {
            MediaPlayer mp = new MediaPlayer();
            fallbackMediaPlayer = mp;
            mp.setAudioAttributes(
                    new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build()
            );
            if (surfaceReady) {
                mp.setDisplay(mediaSurfaceView.getHolder());
            }
            Map<String, String> headers = new HashMap<>(
                    LiveTvPlaybackConfig.INSTANCE.hlsRequestHeaders(currentReferer)
            );
            headers.put("User-Agent", LiveTvPlaybackConfig.INSTANCE.userAgentForAttempt(attemptIndex));
            mp.setDataSource(getContext(), Uri.parse(streamUrl), headers);
            mp.setOnPreparedListener(ready -> {
                if (released || errorReported || fallbackMediaPlayer != ready) return;
                try {
                    if (surfaceReady) {
                        ready.setDisplay(mediaSurfaceView.getHolder());
                    }
                    applyAudioVolume();
                    ready.start();
                    markPlaybackSucceeded();
                } catch (Throwable t) {
                    advanceOrFail("Native playback failed");
                }
            });
            mp.setOnErrorListener((player, what, extra) -> {
                if (!released && !errorReported && fallbackMediaPlayer == player) {
                    advanceOrFail("Native MediaPlayer error " + what);
                }
                return true;
            });
            scheduleAttemptWatchdog(3_500L);
            mp.prepareAsync();
        } catch (Throwable t) {
            advanceOrFail("Native fallback unsupported");
        }
    }

    private void startExoStream(@NonNull String streamUrl) {
        cancelAttemptWatchdog();
        webView.stopLoading();
        webView.loadUrl("about:blank");
        webView.setVisibility(View.GONE);
        mediaSurfaceView.setVisibility(View.GONE);
        playerView.setVisibility(View.VISIBLE);
        releaseMediaPlayerOnly();
        releaseExoOnly();

        boolean isLocalFile = streamUrl.startsWith("/") || streamUrl.startsWith("file://");
        Uri mediaUri = streamUrl.startsWith("/") ? Uri.fromFile(new File(streamUrl)) : Uri.parse(streamUrl);

        String ua = LiveTvPlaybackConfig.INSTANCE.userAgentForAttempt(attemptIndex);
        Map<String, String> headers = LiveTvPlaybackConfig.INSTANCE.hlsRequestHeaders(currentReferer);
        DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(ua)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(5_000)
                .setReadTimeoutMs(6_000)
                .setDefaultRequestProperties(headers);

        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                        2_000,
                        14_000,
                        350,
                        1_000
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();

        MediaItem.Builder itemBuilder = new MediaItem.Builder().setUri(mediaUri);
        boolean looksLikeHls = !isLocalFile && (streamUrl.toLowerCase().contains(".m3u8") || attemptIndex == 0);
        if (looksLikeHls) {
            itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8);
        }
        MediaItem mediaItem = itemBuilder.build();

        MediaSource mediaSource;
        if (looksLikeHls) {
            mediaSource = new HlsMediaSource.Factory(httpFactory)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(mediaItem);
        } else {
            DefaultDataSource.Factory dataSourceFactory = new DefaultDataSource.Factory(getContext(), httpFactory);
            mediaSource = new DefaultMediaSourceFactory(dataSourceFactory)
                    .createMediaSource(mediaItem);
        }

        ExoPlayer player = new ExoPlayer.Builder(getContext())
                .setLoadControl(loadControl)
                .build();
        exoPlayer = player;
        playerView.setPlayer(player);
        applyAudioVolume();
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (exoPlayer != player) return;
                if (playbackState == Player.STATE_READY) {
                    markPlaybackSucceeded();
                } else if (playbackState == Player.STATE_BUFFERING) {
                    if (!errorReported) {
                        notifyLoading(true);
                    }
                } else if (playbackState == Player.STATE_ENDED) {
                    notifyLoading(false);
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (exoPlayer != player) return;
                notifyPlaying(isPlaying);
                if (isPlaying) {
                    markPlaybackSucceeded();
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (exoPlayer != player || released || errorReported) return;
                cancelAttemptWatchdog();
                advanceOrFail("ExoPlayer error");
            }
        });

        scheduleAttemptWatchdog(3_500L);
        player.setMediaSource(mediaSource);
        player.setPlayWhenReady(true);
        player.prepare();
    }

    private void markPlaybackSucceeded() {
        cancelAllTimeouts();
        errorReported = false;
        notifyRetryStatus("");
        notifyLoading(false);
        notifyPlaying(true);
    }

    private void scheduleAttemptWatchdog(long delayMs) {
        mainHandler.removeCallbacks(attemptWatchdogRunnable);
        mainHandler.postDelayed(attemptWatchdogRunnable, delayMs);
    }

    private void cancelAttemptWatchdog() {
        mainHandler.removeCallbacks(attemptWatchdogRunnable);
    }

    private void scheduleOverallTimeout(long delayMs) {
        mainHandler.removeCallbacks(overallTimeoutRunnable);
        mainHandler.postDelayed(overallTimeoutRunnable, delayMs);
    }

    private void cancelAllTimeouts() {
        mainHandler.removeCallbacks(attemptWatchdogRunnable);
        mainHandler.removeCallbacks(overallTimeoutRunnable);
    }

    private void notifyLoading(boolean loading) {
        if (listener != null) {
            mainHandler.post(() -> {
                if (listener != null && !released) listener.onLoadingChanged(loading);
            });
        }
    }

    private void notifyPlaying(boolean playing) {
        if (listener != null) {
            mainHandler.post(() -> {
                if (listener != null && !released) listener.onPlayingChanged(playing);
            });
        }
    }

    private void notifyRetryStatus(@NonNull String statusText) {
        if (listener != null) {
            mainHandler.post(() -> {
                if (listener != null && !released) listener.onRetryStatus(statusText);
            });
        }
    }

    private void notifySingleError(@NonNull String msg) {
        if (errorReported || released) return;
        errorReported = true;
        cancelAllTimeouts();
        releaseExoOnly();
        releaseMediaPlayerOnly();
        if (listener != null) {
            mainHandler.post(() -> {
                if (listener != null && !released) {
                    listener.onRetryStatus("");
                    listener.onLoadingChanged(false);
                    listener.onPlayingChanged(false);
                    listener.onSingleError(msg);
                }
            });
        }
    }

    private void releaseExoOnly() {
        ExoPlayer old = exoPlayer;
        exoPlayer = null;
        if (old != null) {
            try {
                playerView.setPlayer(null);
                old.stop();
                old.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private void releaseMediaPlayerOnly() {
        MediaPlayer old = fallbackMediaPlayer;
        fallbackMediaPlayer = null;
        if (old != null) {
            try {
                old.stop();
            } catch (Throwable ignored) {
            }
            try {
                old.release();
            } catch (Throwable ignored) {
            }
        }
        mediaSurfaceView.setVisibility(View.GONE);
    }

    public void releasePlayer() {
        released = true;
        cancelAllTimeouts();
        releaseExoOnly();
        releaseMediaPlayerOnly();
        try {
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.destroy();
        } catch (Throwable ignored) {
        }
    }
}
