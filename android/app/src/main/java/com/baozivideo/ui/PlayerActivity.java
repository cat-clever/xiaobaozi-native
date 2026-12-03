package com.baozivideo.ui;

import android.app.Dialog;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.Lifecycle;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import com.baozivideo.R;
import com.baozivideo.api.Aggregator;
import com.baozivideo.api.source1.Source1Service;
import com.baozivideo.api.source2.Source2Service;
import com.baozivideo.cast.DlnaClient;
import com.baozivideo.cast.RelayKeepAliveService;
import com.baozivideo.media.StreamResolver;
import com.baozivideo.model.Models;
import com.baozivideo.utils.StorageManager;
import com.baozivideo.utils.TvHelper;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public class PlayerActivity extends AppCompatActivity {
    private static final float[] SPEEDS = { 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f };
    private static final String ACTION_PIP_CONTROL = "com.baozivideo.PIP_CONTROL";
    private static final String EXTRA_PIP_TYPE = "pip_type";
    private static final int PIP_REWIND = 1;
    private static final int PIP_TOGGLE = 2;
    private static final int PIP_FORWARD = 3;
    private static final int COLLAPSED_EPISODE_LIMIT = 12;

    private static final int TV_TAB_EPISODES = 0;
    private static final int TV_TAB_LINES = 1;
    private static final int TV_TAB_QUALITY = 2;
    private static final int TV_TAB_SEASONS = 3;
    private static final int TV_TAB_SPEED = 4;

    private Models.VodItem item;
    private Models.VodDetail detail;
    private String currentVodId;
    private int episodeIndex = 0;

    private List<Models.PlayLine> lines = new ArrayList<>();
    private Models.PlayLine selectedLine;
    private Integer selectedQuality;
    private List<JSONObject> s2Candidates = new ArrayList<>();

    private Models.ResolvedMediaStream currentStream;
    private Models.CastSource activeCastSource;
    private Models.CastDevice activeCastDevice;

    private boolean isTvMode = false;
    private boolean isFullscreen = false;
    private boolean initialLandscape = false;
    private float playbackSpeed = 1.0f;
    private int playGeneration = 0;

    // Mobile UI state
    private boolean synopsisExpanded = false;
    private boolean episodesReversed = false;
    private boolean episodesExpanded = false;

    // Shared player views
    private ExoPlayer player;
    private PlayerView playerView;
    private LinearLayout root;
    private FrameLayout videoBox;
    private FrameLayout controlsOverlay;
    private ProgressBar loadingBar;
    private TextView curTimeTv;
    private TextView durTimeTv;
    private SeekBar seekBar;
    private boolean isDraggingSeek = false;
    private boolean controlsVisible = true;
    private boolean suppressAutoShowOnFocus = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    // Mobile-specific views
    private ScrollView detailScroll;
    private LinearLayout infoContainer;
    private TextView errorTv;
    private ImageView backBtn;
    private TextView overlayTitleTv;
    private TextView overlayEpTv;
    private ImageView castBtn;
    private ImageView pipBtn;
    private ImageView epListBtn;
    private ImageView gearBtn;
    private ImageView playPauseBtn;
    private ImageView nextEpBtn;
    private TextView speedOverlayBtn;
    private ImageView fsBtn;
    private View detailFullscreenBtn;

    // TV-specific views & state
    private TextView tvTitleTv;
    private TextView tvMetaTv;
    private TextView tvHudTv;
    private TextView tvErrorBanner;
    private LinearLayout tvActionRow;
    private TextView tvPlayPauseBtn;
    private TextView tvNextBtn;
    private TextView tvEpisodesBtn;
    private TextView tvLinesBtn;
    private TextView tvSpeedBtn;
    private TextView tvInfoBtn;
    private TextView tvCastBtn;
    private FrameLayout tvDrawerOverlay;
    private LinearLayout tvDrawerTabRow;
    private ScrollView tvDrawerScroll;
    private LinearLayout tvDrawerContent;
    private boolean tvDrawerVisible = false;
    private int tvDrawerTab = TV_TAB_EPISODES;
    private long lastBackPressMs = 0L;

    private final Runnable hideHudTask = () -> {
        if (tvHudTv != null) {
            tvHudTv.setVisibility(View.GONE);
        }
    };

    private final BroadcastReceiver pipReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !ACTION_PIP_CONTROL.equals(intent.getAction()) || player == null)
                return;
            int type = intent.getIntExtra(EXTRA_PIP_TYPE, 0);
            if (type == PIP_REWIND) {
                player.seekTo(Math.max(0, player.getCurrentPosition() - 10000));
            } else if (type == PIP_FORWARD) {
                player.seekTo(Math.max(0, player.getCurrentPosition() + 10000));
            } else if (type == PIP_TOGGLE) {
                if (player.isPlaying())
                    player.pause();
                else
                    player.play();
                updatePlayPauseUi();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode()) {
                    setPictureInPictureParams(buildPipParams());
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        item = (Models.VodItem) getIntent().getSerializableExtra("item");
        if (item == null) {
            finish();
            return;
        }
        currentVodId = item.id;
        isTvMode = TvHelper.isTv(this);
        initialLandscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (isTvMode) {
            isFullscreen = true;
        }

        float dp = getResources().getDisplayMetrics().density;

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(isTvMode ? Color.BLACK : UiTheme.bg(this));
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            if (isTvMode || isFullscreen
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode())) {
                v.setPadding(0, 0, 0, 0);
            } else {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        ViewCompat.requestApplyInsets(root);

        videoBox = new FrameLayout(this);
        videoBox.setBackgroundColor(Color.BLACK);
        playerView = new PlayerView(this);
        AudioAttributes audioAttrs = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(audioAttrs, true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        playerView.setPlayer(player);
        playerView.setUseController(false);
        playerView.setFocusable(true);
        playerView.setOnFocusChangeListener((v, hasFocus) -> {
            if (!isTvMode && hasFocus && !controlsVisible && !suppressAutoShowOnFocus) {
                showControllerNow(true);
            }
        });
        videoBox.addView(playerView,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        loadingBar = new ProgressBar(this);
        FrameLayout.LayoutParams lpLoad = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpLoad.gravity = Gravity.CENTER;
        videoBox.addView(loadingBar, lpLoad);

        buildHudOverlay(dp);

        if (isTvMode) {
            buildTvPlayerOverlay(dp);
            root.addView(videoBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            hideSystemBars();
        } else {
            buildMobilePlayerOverlay(dp);
            videoBox.setOnClickListener(v -> toggleControls());
            root.addView(videoBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, calcPortraitVideoHeight(dp)));

            detailScroll = new ScrollView(this);
            detailScroll.setBackgroundColor(UiTheme.bg(this));
            detailScroll.setClipChildren(false);
            detailScroll.setClipToPadding(false);
            infoContainer = new LinearLayout(this);
            infoContainer.setOrientation(LinearLayout.VERTICAL);
            infoContainer.setClipChildren(false);
            infoContainer.setClipToPadding(false);
            infoContainer.setPadding((int) (14 * dp), (int) (12 * dp), (int) (14 * dp), (int) (28 * dp));

            errorTv = new TextView(this);
            errorTv.setTextColor(0xFFFF6B6B);
            errorTv.setTextSize(13);
            errorTv.setPadding((int) (12 * dp), (int) (10 * dp), (int) (12 * dp), (int) (10 * dp));
            GradientDrawable errBg = new GradientDrawable();
            errBg.setCornerRadius(12 * dp);
            errBg.setColor(0x22FF4D4F);
            errBg.setStroke((int) (1 * dp), 0x44FF4D4F);
            errorTv.setBackground(errBg);
            errorTv.setVisibility(View.GONE);
            LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            errLp.bottomMargin = (int) (12 * dp);
            infoContainer.addView(errorTv, errLp);

            detailScroll.addView(infoContainer);
            root.addView(detailScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                updatePlayPauseUi();
                if (isPlaying) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    scheduleHideControls();
                } else {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode()) {
                    setPictureInPictureParams(buildPipParams());
                }
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState == Player.STATE_ENDED) {
                    if (hasNextEpisode()) {
                        Models.Episode next = detail.episodes.get(episodeIndex + 1);
                        Toast.makeText(PlayerActivity.this, "即将播放下一集：" + next.title, Toast.LENGTH_SHORT).show();
                        playEpisode(next, selectedQuality);
                    }
                }
            }
        });

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(pipReceiver, new IntentFilter(ACTION_PIP_CONTROL), Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(pipReceiver, new IntentFilter(ACTION_PIP_CONTROL));
        }
        startProgressTicker();
        setContentView(root);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (isTvMode) {
                    if (tvDrawerVisible) {
                        closeTvDrawer(false);
                        return;
                    }
                    if (controlsVisible) {
                        hideControlsNow();
                        return;
                    }
                    long now = System.currentTimeMillis();
                    if (now - lastBackPressMs < 2000) {
                        finish();
                    } else {
                        lastBackPressMs = now;
                        Toast.makeText(PlayerActivity.this, "再按一次返回键退出播放", Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                if (isFullscreen) {
                    if (controlsVisible) {
                        hideControlsNow();
                    } else {
                        toggleFullscreen();
                    }
                    return;
                }
                finish();
            }
        });

        if (isTvMode) {
            updateTvOverlayMeta();
            showControllerNow(true);
        } else {
            updateMobileOverlayMeta();
        }

        loadDetailAndPlay(currentVodId, 0);
    }

    private int calcPortraitVideoHeight(float dp) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int aspect16x9 = Math.round(dm.widthPixels * 9f / 16f);
        int minH = (int) (210 * dp);
        int maxH = (int) (280 * dp);
        return Math.max(minH, Math.min(maxH, aspect16x9));
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(),
                getWindow().getDecorView());
        if (controller != null) {
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void showSystemBars() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(),
                getWindow().getDecorView());
        if (controller != null) {
            controller.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    // ==================== Mobile Player Overlay (Matches Reference Screenshot) ====================

    private void buildMobilePlayerOverlay(float dp) {
        controlsOverlay = new FrameLayout(this);
        videoBox.addView(controlsOverlay,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 顶部栏：返回 + 标题/分集 + 投屏 + 小窗 + 选集列表 + 设置
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setClipChildren(false);
        topBar.setClipToPadding(false);
        GradientDrawable topGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0xCC000000, 0x00000000 });
        topBar.setBackground(topGrad);
        topBar.setPadding((int) (6 * dp), (int) (8 * dp), (int) (6 * dp), (int) (14 * dp));

        backBtn = makeIconBtn(dp, R.drawable.ic_player_back, 36);
        backBtn.setOnClickListener(v -> {
            if (isFullscreen)
                toggleFullscreen();
            else
                finish();
        });
        topBar.addView(backBtn);

        LinearLayout titleStack = new LinearLayout(this);
        titleStack.setOrientation(LinearLayout.VERTICAL);
        titleStack.setPadding((int) (4 * dp), 0, (int) (8 * dp), 0);

        overlayTitleTv = new TextView(this);
        overlayTitleTv.setText(item.title);
        overlayTitleTv.setTextColor(Color.WHITE);
        overlayTitleTv.setTextSize(15);
        overlayTitleTv.setTypeface(null, Typeface.BOLD);
        overlayTitleTv.setSingleLine(true);
        overlayTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleStack.addView(overlayTitleTv);

        overlayEpTv = new TextView(this);
        overlayEpTv.setText("加载中…");
        overlayEpTv.setTextColor(0xCCFFFFFF);
        overlayEpTv.setTextSize(11);
        overlayEpTv.setSingleLine(true);
        overlayEpTv.setEllipsize(TextUtils.TruncateAt.END);
        titleStack.addView(overlayEpTv);

        topBar.addView(titleStack, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        castBtn = makeIconBtn(dp, R.drawable.ic_player_cast, 34);
        castBtn.setOnClickListener(v -> {
            showCastDialog();
            scheduleHideControls();
        });
        topBar.addView(castBtn);

        pipBtn = makeIconBtn(dp, R.drawable.ic_player_pip, 34);
        pipBtn.setVisibility(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? View.VISIBLE : View.GONE);
        pipBtn.setOnClickListener(v -> enterPip());
        topBar.addView(pipBtn);

        epListBtn = makeIconBtn(dp, R.drawable.ic_player_episodes, 34);
        epListBtn.setOnClickListener(v -> {
            showQuickEpisodesDialog();
            scheduleHideControls();
        });
        topBar.addView(epListBtn);

        gearBtn = makeIconBtn(dp, R.drawable.ic_player_settings, 34);
        gearBtn.setOnClickListener(v -> {
            showSpeedDialog();
            scheduleHideControls();
        });
        topBar.addView(gearBtn);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        controlsOverlay.addView(topBar, topLp);

        // 底部两行控制栏：第一行 进度条 + 时间；第二行 播放/暂停 + 下一集 + (间距) + 倍速 + 全屏
        LinearLayout bottomWrap = new LinearLayout(this);
        bottomWrap.setOrientation(LinearLayout.VERTICAL);
        bottomWrap.setClipChildren(false);
        bottomWrap.setClipToPadding(false);
        GradientDrawable botGrad = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP, new int[] { 0xDD000000, 0x00000000 });
        bottomWrap.setBackground(botGrad);
        bottomWrap.setPadding((int) (10 * dp), (int) (16 * dp), (int) (10 * dp), (int) (6 * dp));

        LinearLayout progressRow = new LinearLayout(this);
        progressRow.setOrientation(LinearLayout.HORIZONTAL);
        progressRow.setGravity(Gravity.CENTER_VERTICAL);
        progressRow.setClipChildren(false);
        progressRow.setClipToPadding(false);

        curTimeTv = new TextView(this);
        curTimeTv.setText("00:00");
        curTimeTv.setTextColor(Color.WHITE);
        curTimeTv.setTextSize(11);
        curTimeTv.setPadding((int) (2 * dp), 0, (int) (6 * dp), 0);
        progressRow.addView(curTimeTv);

        seekBar = createSeekBar(dp);
        TvHelper.applySeekBarFocus(seekBar);
        progressRow.addView(seekBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        durTimeTv = new TextView(this);
        durTimeTv.setText("00:00");
        durTimeTv.setTextColor(0xDDFFFFFF);
        durTimeTv.setTextSize(11);
        durTimeTv.setPadding((int) (6 * dp), 0, (int) (2 * dp), 0);
        progressRow.addView(durTimeTv);

        bottomWrap.addView(progressRow);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        actionRow.setClipChildren(false);
        actionRow.setClipToPadding(false);
        actionRow.setPadding(0, (int) (2 * dp), 0, 0);

        playPauseBtn = makeIconBtn(dp, R.drawable.ic_player_pause, 36);
        playPauseBtn.setOnClickListener(v -> {
            togglePlayPause();
            scheduleHideControls();
        });
        actionRow.addView(playPauseBtn);

        nextEpBtn = makeIconBtn(dp, R.drawable.ic_player_next, 34);
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams((int) (34 * dp), (int) (34 * dp));
        nextLp.leftMargin = (int) (4 * dp);
        nextEpBtn.setLayoutParams(nextLp);
        nextEpBtn.setOnClickListener(v -> {
            playNextEpisode();
            scheduleHideControls();
        });
        actionRow.addView(nextEpBtn);

        actionRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        speedOverlayBtn = new TextView(this);
        speedOverlayBtn.setId(View.generateViewId());
        speedOverlayBtn.setText(formatSpeed(playbackSpeed));
        speedOverlayBtn.setTextColor(Color.WHITE);
        speedOverlayBtn.setTextSize(13);
        speedOverlayBtn.setTypeface(null, Typeface.BOLD);
        speedOverlayBtn.setGravity(Gravity.CENTER);
        speedOverlayBtn.setPadding((int) (10 * dp), (int) (5 * dp), (int) (10 * dp), (int) (5 * dp));
        speedOverlayBtn.setClickable(true);
        speedOverlayBtn.setFocusable(true);
        TvHelper.applyChipFocus(speedOverlayBtn);
        speedOverlayBtn.setOnClickListener(v -> {
            showSpeedDialog();
            scheduleHideControls();
        });
        actionRow.addView(speedOverlayBtn);

        fsBtn = makeIconBtn(dp, R.drawable.ic_player_fullscreen, 34);
        LinearLayout.LayoutParams fsLp = new LinearLayout.LayoutParams((int) (34 * dp), (int) (34 * dp));
        fsLp.leftMargin = (int) (4 * dp);
        fsBtn.setLayoutParams(fsLp);
        fsBtn.setOnClickListener(v -> {
            toggleFullscreen();
            scheduleHideControls();
        });
        actionRow.addView(fsBtn);

        bottomWrap.addView(actionRow);

        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bottomLp.gravity = Gravity.BOTTOM;
        controlsOverlay.addView(bottomWrap, bottomLp);

        updateMobileOverlayFocusChain();
        scheduleHideControls();
    }

    private void updateMobileOverlayFocusChain() {
        if (isTvMode || backBtn == null || seekBar == null || playPauseBtn == null || fsBtn == null)
            return;

        List<View> topViews = new ArrayList<>();
        topViews.add(backBtn);
        if (castBtn != null)
            topViews.add(castBtn);
        if (pipBtn != null && pipBtn.getVisibility() == View.VISIBLE)
            topViews.add(pipBtn);
        if (epListBtn != null)
            topViews.add(epListBtn);
        if (gearBtn != null)
            topViews.add(gearBtn);

        for (int i = 0; i < topViews.size(); i++) {
            View cur = topViews.get(i);
            cur.setNextFocusLeftId(i > 0 ? topViews.get(i - 1).getId() : cur.getId());
            cur.setNextFocusRightId(i < topViews.size() - 1 ? topViews.get(i + 1).getId() : cur.getId());
            cur.setNextFocusUpId(cur.getId());
            cur.setNextFocusDownId(seekBar.getId());
        }

        boolean hasNext = hasNextEpisode();
        if (nextEpBtn != null) {
            nextEpBtn.setFocusable(hasNext);
        }

        List<View> botViews = new ArrayList<>();
        botViews.add(playPauseBtn);
        if (nextEpBtn != null && hasNext)
            botViews.add(nextEpBtn);
        if (speedOverlayBtn != null)
            botViews.add(speedOverlayBtn);
        botViews.add(fsBtn);

        for (int i = 0; i < botViews.size(); i++) {
            View cur = botViews.get(i);
            cur.setNextFocusLeftId(i > 0 ? botViews.get(i - 1).getId() : cur.getId());
            cur.setNextFocusRightId(i < botViews.size() - 1 ? botViews.get(i + 1).getId() : cur.getId());
            cur.setNextFocusUpId(seekBar.getId());
            cur.setNextFocusDownId(isFullscreen ? cur.getId() : View.NO_ID);
        }

        seekBar.setNextFocusUpId(backBtn.getId());
        seekBar.setNextFocusDownId(playPauseBtn.getId());
    }

    private void updateMobileOverlayMeta() {
        if (overlayTitleTv != null) {
            overlayTitleTv.setText(detail != null && !TextUtils.isEmpty(detail.name) ? detail.name : item.title);
        }
        if (overlayEpTv != null) {
            String epTitle = getCurrentEpisodeTitle();
            if (currentStream != null && !TextUtils.isEmpty(currentStream.lineName)) {
                overlayEpTv.setText(epTitle + " · " + currentStream.lineName);
            } else {
                overlayEpTv.setText(epTitle);
            }
        }
        if (nextEpBtn != null) {
            boolean hasNext = hasNextEpisode();
            nextEpBtn.setEnabled(hasNext);
            nextEpBtn.setAlpha(hasNext ? 1.0f : 0.35f);
        }
        if (speedOverlayBtn != null) {
            speedOverlayBtn.setText(formatSpeed(playbackSpeed));
        }
        updateMobileOverlayFocusChain();
    }

    // ==================== Shared Center HUD ====================

    private void buildHudOverlay(float dp) {
        tvHudTv = new TextView(this);
        tvHudTv.setTextColor(Color.WHITE);
        tvHudTv.setTextSize(18);
        tvHudTv.setTypeface(null, Typeface.BOLD);
        tvHudTv.setGravity(Gravity.CENTER);
        tvHudTv.setPadding((int) (20 * dp), (int) (12 * dp), (int) (20 * dp), (int) (12 * dp));
        GradientDrawable hudBg = new GradientDrawable();
        hudBg.setCornerRadius(14 * dp);
        hudBg.setColor(0xCC12141C);
        hudBg.setStroke((int) (1 * dp), 0x44FFFFFF);
        tvHudTv.setBackground(hudBg);
        tvHudTv.setVisibility(View.GONE);
        FrameLayout.LayoutParams hudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hudLp.gravity = Gravity.CENTER;
        videoBox.addView(tvHudTv, hudLp);
    }

    // ==================== TV Fullscreen Remote-Friendly Overlay & Drawer ====================

    private void buildTvPlayerOverlay(float dp) {
        // 错误提示浮层
        tvErrorBanner = new TextView(this);
        tvErrorBanner.setTextColor(0xFFFFB4B4);
        tvErrorBanner.setTextSize(15);
        tvErrorBanner.setGravity(Gravity.CENTER);
        tvErrorBanner.setPadding((int) (18 * dp), (int) (10 * dp), (int) (18 * dp), (int) (10 * dp));
        GradientDrawable tvErrBg = new GradientDrawable();
        tvErrBg.setCornerRadius(12 * dp);
        tvErrBg.setColor(0xDD3A1418);
        tvErrBg.setStroke((int) (1 * dp), 0x88FF6B6B);
        tvErrorBanner.setBackground(tvErrBg);
        tvErrorBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams errLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        errLp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
        errLp.topMargin = (int) (90 * dp);
        videoBox.addView(tvErrorBanner, errLp);

        // 主 OSD 控制层
        controlsOverlay = new FrameLayout(this);
        videoBox.addView(controlsOverlay,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 顶部信息栏
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable topGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[] { 0xDD000000, 0x00000000 });
        topBar.setBackground(topGrad);
        topBar.setPadding((int) (32 * dp), (int) (24 * dp), (int) (32 * dp), (int) (28 * dp));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        tvTitleTv = new TextView(this);
        tvTitleTv.setText(item.title);
        tvTitleTv.setTextColor(Color.WHITE);
        tvTitleTv.setTextSize(22);
        tvTitleTv.setTypeface(null, Typeface.BOLD);
        tvTitleTv.setSingleLine(true);
        tvTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(tvTitleTv);

        tvMetaTv = new TextView(this);
        tvMetaTv.setText("正在加载…");
        tvMetaTv.setTextColor(0xCCFFFFFF);
        tvMetaTv.setTextSize(13);
        tvMetaTv.setPadding(0, (int) (4 * dp), 0, 0);
        tvMetaTv.setSingleLine(true);
        tvMetaTv.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(tvMetaTv);

        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView hintPill = new TextView(this);
        hintPill.setText("◀▶ 快进退  ·  ▼ 选集换源  ·  OK 暂停");
        hintPill.setTextColor(0xCCFFFFFF);
        hintPill.setTextSize(12);
        hintPill.setPadding((int) (12 * dp), (int) (6 * dp), (int) (12 * dp), (int) (6 * dp));
        GradientDrawable hintBg = new GradientDrawable();
        hintBg.setCornerRadius(14 * dp);
        hintBg.setColor(0x66000000);
        hintBg.setStroke((int) (1 * dp), 0x33FFFFFF);
        hintPill.setBackground(hintBg);
        topBar.addView(hintPill);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        controlsOverlay.addView(topBar, topLp);

        // 底部 TV 控制坞：大进度条 + 单行文字标签按钮（遥控器极易操作）
        LinearLayout bottomDock = new LinearLayout(this);
        bottomDock.setOrientation(LinearLayout.VERTICAL);
        bottomDock.setClipChildren(false);
        bottomDock.setClipToPadding(false);
        GradientDrawable botGrad = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP, new int[] { 0xEB000000, 0x00000000 });
        bottomDock.setBackground(botGrad);
        bottomDock.setPadding((int) (32 * dp), (int) (28 * dp), (int) (32 * dp), (int) (24 * dp));

        LinearLayout progressRow = new LinearLayout(this);
        progressRow.setOrientation(LinearLayout.HORIZONTAL);
        progressRow.setGravity(Gravity.CENTER_VERTICAL);
        progressRow.setPadding(0, 0, 0, (int) (14 * dp));

        curTimeTv = new TextView(this);
        curTimeTv.setText("00:00");
        curTimeTv.setTextColor(Color.WHITE);
        curTimeTv.setTextSize(15);
        curTimeTv.setTypeface(null, Typeface.BOLD);
        curTimeTv.setPadding(0, 0, (int) (12 * dp), 0);
        progressRow.addView(curTimeTv);

        seekBar = createSeekBar(dp);
        seekBar.setPadding((int) (10 * dp), (int) (8 * dp), (int) (10 * dp), (int) (8 * dp));
        TvHelper.applySeekBarFocus(seekBar);
        progressRow.addView(seekBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        durTimeTv = new TextView(this);
        durTimeTv.setText("00:00");
        durTimeTv.setTextColor(0xDDFFFFFF);
        durTimeTv.setTextSize(15);
        durTimeTv.setTypeface(null, Typeface.BOLD);
        durTimeTv.setPadding((int) (12 * dp), 0, 0, 0);
        progressRow.addView(durTimeTv);

        bottomDock.addView(progressRow);

        tvActionRow = new LinearLayout(this);
        tvActionRow.setOrientation(LinearLayout.HORIZONTAL);
        tvActionRow.setGravity(Gravity.CENTER_VERTICAL);
        tvActionRow.setClipChildren(false);
        tvActionRow.setClipToPadding(false);
        bottomDock.addView(tvActionRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        rebuildTvActionRow();

        FrameLayout.LayoutParams bottomLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bottomLp.gravity = Gravity.BOTTOM;
        controlsOverlay.addView(bottomDock, bottomLp);

        // 底部遥控器快捷抽屉（选集 / 线路 / 清晰度 / 分季 / 倍速）
        buildTvDrawerOverlay(dp);
    }

    private void rebuildTvActionRow() {
        if (!isTvMode || tvActionRow == null)
            return;
        boolean hadActionFocus = tvActionRow.hasFocus();
        float dp = getResources().getDisplayMetrics().density;
        tvActionRow.removeAllViews();

        List<View> buttons = new ArrayList<>();

        boolean playing = player != null && player.isPlaying();
        tvPlayPauseBtn = makeTvActionPill(dp, playing ? "⏸ 暂停" : "▶ 播放", true);
        tvPlayPauseBtn.setOnClickListener(v -> {
            togglePlayPause();
            scheduleHideControls();
        });
        buttons.add(tvPlayPauseBtn);

        if (hasNextEpisode()) {
            tvNextBtn = makeTvActionPill(dp, "⏭ 下一集", false);
            tvNextBtn.setOnClickListener(v -> {
                playNextEpisode();
                scheduleHideControls();
            });
            buttons.add(tvNextBtn);
        } else {
            tvNextBtn = null;
        }

        if (detail != null && !detail.episodes.isEmpty()) {
            tvEpisodesBtn = makeTvActionPill(dp, "选集 (" + detail.episodes.size() + ")", false);
            tvEpisodesBtn.setOnClickListener(v -> openTvDrawer(TV_TAB_EPISODES));
            buttons.add(tvEpisodesBtn);
        } else {
            tvEpisodesBtn = null;
        }

        int lineTab = defaultSourceTab();
        if (lineTab >= 0) {
            String label = lineTab == TV_TAB_LINES ? "切换线路"
                    : (lineTab == TV_TAB_QUALITY ? "清晰度" : "切换分季");
            tvLinesBtn = makeTvActionPill(dp, label, false);
            tvLinesBtn.setOnClickListener(v -> openTvDrawer(lineTab));
            buttons.add(tvLinesBtn);
        } else {
            tvLinesBtn = null;
        }

        tvSpeedBtn = makeTvActionPill(dp, "倍速 " + formatSpeed(playbackSpeed), false);
        tvSpeedBtn.setOnClickListener(v -> openTvDrawer(TV_TAB_SPEED));
        buttons.add(tvSpeedBtn);

        if (hasSynopsisOrCast()) {
            tvInfoBtn = makeTvActionPill(dp, "简介", false);
            tvInfoBtn.setOnClickListener(v -> showTvInfoDialog());
            buttons.add(tvInfoBtn);
        } else {
            tvInfoBtn = null;
        }

        tvCastBtn = makeTvActionPill(dp, activeCastDevice != null ? "投屏中" : "投屏", false);
        tvCastBtn.setOnClickListener(v -> {
            showCastDialog();
            scheduleHideControls();
        });
        buttons.add(tvCastBtn);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = (int) (12 * dp);

        for (int i = 0; i < buttons.size(); i++) {
            View b = buttons.get(i);
            b.setId(View.generateViewId());
            tvActionRow.addView(b, new LinearLayout.LayoutParams(lp));
        }

        // 绑定严格闭环焦点链：左右平滑切换，上到进度条，下呼出抽屉（在 dispatchKeyEvent 中拦截）
        for (int i = 0; i < buttons.size(); i++) {
            View cur = buttons.get(i);
            cur.setNextFocusLeftId(i > 0 ? buttons.get(i - 1).getId() : cur.getId());
            cur.setNextFocusRightId(i < buttons.size() - 1 ? buttons.get(i + 1).getId() : cur.getId());
            if (seekBar != null) {
                cur.setNextFocusUpId(seekBar.getId());
            }
        }
        if (seekBar != null && tvPlayPauseBtn != null) {
            seekBar.setNextFocusDownId(tvPlayPauseBtn.getId());
            seekBar.setNextFocusUpId(seekBar.getId());
        }
        if (hadActionFocus && controlsVisible && !tvDrawerVisible && tvPlayPauseBtn != null) {
            tvPlayPauseBtn.post(tvPlayPauseBtn::requestFocus);
        }
    }

    private TextView makeTvActionPill(float dp, String label, boolean primary) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(14);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding((int) (18 * dp), (int) (10 * dp), (int) (18 * dp), (int) (10 * dp));
        tv.setMinHeight((int) (44 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(22 * dp);
        if (primary) {
            bg.setColor(0xFFFFB454);
            tv.setTextColor(0xFF1A1002);
        } else {
            bg.setColor(0x99202430);
            bg.setStroke((int) (1 * dp), 0x33FFFFFF);
            tv.setTextColor(Color.WHITE);
        }
        tv.setBackground(bg);
        TvHelper.applyChipFocus(tv);
        return tv;
    }

    private void buildTvDrawerOverlay(float dp) {
        tvDrawerOverlay = new FrameLayout(this);
        tvDrawerOverlay.setVisibility(View.GONE);
        tvDrawerOverlay.setBackgroundColor(0x88000000);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding((int) (32 * dp), (int) (20 * dp), (int) (32 * dp), (int) (24 * dp));
        sheet.setClipChildren(false);
        sheet.setClipToPadding(false);
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(0xF212151E);
        sheetBg.setCornerRadii(new float[] {
                20 * dp, 20 * dp, 20 * dp, 20 * dp, 0, 0, 0, 0
        });
        sheetBg.setStroke((int) (1 * dp), 0x33FFFFFF);
        sheet.setBackground(sheetBg);

        tvDrawerTabRow = new LinearLayout(this);
        tvDrawerTabRow.setOrientation(LinearLayout.HORIZONTAL);
        tvDrawerTabRow.setGravity(Gravity.CENTER_VERTICAL);
        tvDrawerTabRow.setClipChildren(false);
        tvDrawerTabRow.setClipToPadding(false);
        tvDrawerTabRow.setPadding(0, 0, 0, (int) (14 * dp));
        sheet.addView(tvDrawerTabRow);

        tvDrawerScroll = new ScrollView(this);
        tvDrawerScroll.setClipChildren(false);
        tvDrawerScroll.setClipToPadding(false);
        tvDrawerContent = new LinearLayout(this);
        tvDrawerContent.setOrientation(LinearLayout.VERTICAL);
        tvDrawerContent.setClipChildren(false);
        tvDrawerContent.setClipToPadding(false);
        tvDrawerContent.setPadding((int) (4 * dp), (int) (4 * dp), (int) (4 * dp), (int) (12 * dp));
        tvDrawerScroll.addView(tvDrawerContent);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int drawerHeight = Math.max((int) (240 * dp), (int) (dm.heightPixels * 0.46f));
        sheet.addView(tvDrawerScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, drawerHeight));

        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sheetLp.gravity = Gravity.BOTTOM;
        tvDrawerOverlay.addView(sheet, sheetLp);

        videoBox.addView(tvDrawerOverlay,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private int defaultSourceTab() {
        if (!lines.isEmpty())
            return TV_TAB_LINES;
        if (detail != null && !detail.qualities.isEmpty())
            return TV_TAB_QUALITY;
        if (detail != null && detail.seasons.size() > 1)
            return TV_TAB_SEASONS;
        return -1;
    }

    private void openTvDrawer(int tab) {
        if (!isTvMode || tvDrawerOverlay == null)
            return;
        tvDrawerTab = tab;
        tvDrawerVisible = true;
        uiHandler.removeCallbacks(hideControlsTask);
        if (controlsOverlay != null) {
            controlsVisible = false;
            controlsOverlay.setVisibility(View.GONE);
        }
        tvDrawerOverlay.setVisibility(View.VISIBLE);
        renderTvDrawer(true);
    }

    private void closeTvDrawer(boolean showOsdAfter) {
        if (!tvDrawerVisible)
            return;
        tvDrawerVisible = false;
        if (tvDrawerOverlay != null) {
            tvDrawerOverlay.setVisibility(View.GONE);
        }
        if (showOsdAfter) {
            showControllerNow(true);
        } else if (playerView != null) {
            suppressAutoShowOnFocus = true;
            playerView.requestFocus();
            suppressAutoShowOnFocus = false;
        }
    }

    private void renderTvDrawer(boolean focusContentItem) {
        if (tvDrawerTabRow == null || tvDrawerContent == null)
            return;
        float dp = getResources().getDisplayMetrics().density;
        tvDrawerTabRow.removeAllViews();
        tvDrawerContent.removeAllViews();

        List<Integer> tabIds = new ArrayList<>();
        List<String> tabLabels = new ArrayList<>();
        if (detail != null && !detail.episodes.isEmpty()) {
            tabIds.add(TV_TAB_EPISODES);
            tabLabels.add("选集 (" + detail.episodes.size() + ")");
        }
        if (!lines.isEmpty()) {
            tabIds.add(TV_TAB_LINES);
            tabLabels.add("线路 (" + lines.size() + ")");
        }
        if (detail != null && !detail.qualities.isEmpty()) {
            tabIds.add(TV_TAB_QUALITY);
            tabLabels.add("清晰度");
        }
        if (detail != null && detail.seasons.size() > 1) {
            tabIds.add(TV_TAB_SEASONS);
            tabLabels.add("分季");
        }
        tabIds.add(TV_TAB_SPEED);
        tabLabels.add("倍速");

        if (!tabIds.contains(tvDrawerTab) && !tabIds.isEmpty()) {
            tvDrawerTab = tabIds.get(0);
        }

        List<View> headerFocusViews = new ArrayList<>();
        View activeTabView = null;
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabLp.rightMargin = (int) (10 * dp);

        for (int i = 0; i < tabIds.size(); i++) {
            final int tabType = tabIds.get(i);
            boolean active = (tabType == tvDrawerTab);
            TextView tabTv = makeTvDrawerTab(dp, tabLabels.get(i), active);
            tabTv.setId(View.generateViewId());
            tabTv.setOnClickListener(v -> {
                tvDrawerTab = tabType;
                renderTvDrawer(false);
            });
            tvDrawerTabRow.addView(tabTv, new LinearLayout.LayoutParams(tabLp));
            headerFocusViews.add(tabTv);
            if (active)
                activeTabView = tabTv;
        }

        tvDrawerTabRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        if (tvDrawerTab == TV_TAB_EPISODES && detail != null && detail.episodes.size() > 1) {
            TextView sortBtn = makeTvDrawerTab(dp, episodesReversed ? "⇅ 倒序" : "⇅ 正序", false);
            sortBtn.setId(View.generateViewId());
            sortBtn.setOnClickListener(v -> {
                episodesReversed = !episodesReversed;
                renderTvDrawer(false);
            });
            tvDrawerTabRow.addView(sortBtn, new LinearLayout.LayoutParams(tabLp));
            headerFocusViews.add(sortBtn);
        }

        TextView closeHint = new TextView(this);
        closeHint.setText("按返回键关闭");
        closeHint.setTextColor(0x99FFFFFF);
        closeHint.setTextSize(12);
        tvDrawerTabRow.addView(closeHint);

        for (int i = 0; i < headerFocusViews.size(); i++) {
            View v = headerFocusViews.get(i);
            v.setNextFocusLeftId(i > 0 ? headerFocusViews.get(i - 1).getId() : v.getId());
            v.setNextFocusRightId(i < headerFocusViews.size() - 1 ? headerFocusViews.get(i + 1).getId() : v.getId());
            v.setNextFocusUpId(v.getId());
        }

        int activeTabId = activeTabView != null ? activeTabView.getId() : View.NO_ID;
        View initialFocus = null;
        View firstContentView = null;

        if (tvDrawerTab == TV_TAB_EPISODES && detail != null) {
            List<Models.Episode> list = getOrderedEpisodes();
            int cols = 6;
            List<View> gridViews = new ArrayList<>();
            for (int r = 0; r < list.size(); r += cols) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = (int) (10 * dp);

                for (int c = 0; c < cols; c++) {
                    int idx = r + c;
                    LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, (int) (46 * dp), 1f);
                    if (c < cols - 1)
                        cellLp.rightMargin = (int) (10 * dp);

                    if (idx < list.size()) {
                        Models.Episode ep = list.get(idx);
                        boolean active = ep.episodeIndex == episodeIndex;
                        TextView btn = makeTvGridCell(dp, active ? ("▶ " + ep.title) : ep.title, active, true);
                        btn.setId(View.generateViewId());
                        btn.setOnClickListener(v -> {
                            closeTvDrawer(false);
                            playEpisode(ep, selectedQuality);
                        });
                        row.addView(btn, cellLp);
                        gridViews.add(btn);
                        if (firstContentView == null)
                            firstContentView = btn;
                        if (active)
                            initialFocus = btn;
                    } else {
                        row.addView(new View(this), cellLp);
                    }
                }
                tvDrawerContent.addView(row, rowLp);
            }
            wireGridFocus(gridViews, cols, activeTabId);
        } else if (tvDrawerTab == TV_TAB_LINES) {
            int cols = 4;
            List<View> gridViews = new ArrayList<>();
            for (int r = 0; r < lines.size(); r += cols) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = (int) (10 * dp);
                for (int c = 0; c < cols; c++) {
                    int idx = r + c;
                    LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, (int) (48 * dp), 1f);
                    if (c < cols - 1)
                        cellLp.rightMargin = (int) (10 * dp);
                    if (idx < lines.size()) {
                        Models.PlayLine l = lines.get(idx);
                        boolean active = selectedLine == l;
                        String label = active ? ("✓ " + l.name) : l.name;
                        TextView btn = makeTvGridCell(dp, label, active, l.playable);
                        btn.setId(View.generateViewId());
                        btn.setOnClickListener(v -> {
                            if (!l.playable)
                                return;
                            closeTvDrawer(false);
                            switchS1Line(l);
                        });
                        row.addView(btn, cellLp);
                        gridViews.add(btn);
                        if (firstContentView == null && l.playable)
                            firstContentView = btn;
                        if (active)
                            initialFocus = btn;
                    } else {
                        row.addView(new View(this), cellLp);
                    }
                }
                tvDrawerContent.addView(row, rowLp);
            }
            wireGridFocus(gridViews, cols, activeTabId);
        } else if (tvDrawerTab == TV_TAB_QUALITY && detail != null) {
            int cols = 4;
            List<View> gridViews = new ArrayList<>();
            for (int r = 0; r < detail.qualities.size(); r += cols) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = (int) (10 * dp);
                for (int c = 0; c < cols; c++) {
                    int idx = r + c;
                    LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, (int) (48 * dp), 1f);
                    if (c < cols - 1)
                        cellLp.rightMargin = (int) (10 * dp);
                    if (idx < detail.qualities.size()) {
                        Models.QualityOption q = detail.qualities.get(idx);
                        boolean active = selectedQuality != null && selectedQuality == q.value;
                        TextView btn = makeTvGridCell(dp, active ? ("✓ " + q.label) : q.label, active, true);
                        btn.setId(View.generateViewId());
                        btn.setOnClickListener(v -> {
                            selectedQuality = q.value;
                            closeTvDrawer(false);
                            if (episodeIndex < detail.episodes.size()) {
                                playEpisode(detail.episodes.get(episodeIndex), q.value);
                            }
                        });
                        row.addView(btn, cellLp);
                        gridViews.add(btn);
                        if (firstContentView == null)
                            firstContentView = btn;
                        if (active)
                            initialFocus = btn;
                    } else {
                        row.addView(new View(this), cellLp);
                    }
                }
                tvDrawerContent.addView(row, rowLp);
            }
            wireGridFocus(gridViews, cols, activeTabId);
        } else if (tvDrawerTab == TV_TAB_SEASONS && detail != null) {
            int cols = 4;
            List<View> gridViews = new ArrayList<>();
            for (int r = 0; r < detail.seasons.size(); r += cols) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = (int) (10 * dp);
                for (int c = 0; c < cols; c++) {
                    int idx = r + c;
                    LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, (int) (48 * dp), 1f);
                    if (c < cols - 1)
                        cellLp.rightMargin = (int) (10 * dp);
                    if (idx < detail.seasons.size()) {
                        Models.SeasonOption s = detail.seasons.get(idx);
                        boolean active = s.sid.equals(currentVodId);
                        TextView btn = makeTvGridCell(dp, active ? ("✓ " + s.title) : s.title, active, true);
                        btn.setId(View.generateViewId());
                        btn.setOnClickListener(v -> {
                            closeTvDrawer(false);
                            loadDetailAndPlay(s.sid, 0);
                        });
                        row.addView(btn, cellLp);
                        gridViews.add(btn);
                        if (firstContentView == null)
                            firstContentView = btn;
                        if (active)
                            initialFocus = btn;
                    } else {
                        row.addView(new View(this), cellLp);
                    }
                }
                tvDrawerContent.addView(row, rowLp);
            }
            wireGridFocus(gridViews, cols, activeTabId);
        } else if (tvDrawerTab == TV_TAB_SPEED) {
            int cols = 3;
            List<View> gridViews = new ArrayList<>();
            for (int r = 0; r < SPEEDS.length; r += cols) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = (int) (10 * dp);
                for (int c = 0; c < cols; c++) {
                    int idx = r + c;
                    LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, (int) (48 * dp), 1f);
                    if (c < cols - 1)
                        cellLp.rightMargin = (int) (10 * dp);
                    if (idx < SPEEDS.length) {
                        float sp = SPEEDS[idx];
                        boolean active = Math.abs(playbackSpeed - sp) < 0.01f;
                        TextView btn = makeTvGridCell(dp, active ? ("✓ " + formatSpeed(sp)) : formatSpeed(sp), active,
                                true);
                        btn.setId(View.generateViewId());
                        btn.setOnClickListener(v -> {
                            applyPlaybackSpeed(sp);
                            closeTvDrawer(false);
                            showTvHud("倍速：" + formatSpeed(sp));
                        });
                        row.addView(btn, cellLp);
                        gridViews.add(btn);
                        if (firstContentView == null)
                            firstContentView = btn;
                        if (active)
                            initialFocus = btn;
                    } else {
                        row.addView(new View(this), cellLp);
                    }
                }
                tvDrawerContent.addView(row, rowLp);
            }
            wireGridFocus(gridViews, cols, activeTabId);
        }

        if (firstContentView != null) {
            for (View hv : headerFocusViews) {
                hv.setNextFocusDownId(firstContentView.getId());
            }
        }

        final View targetFocus = focusContentItem
                ? (initialFocus != null ? initialFocus : firstContentView)
                : activeTabView;
        if (targetFocus != null) {
            targetFocus.post(() -> {
                targetFocus.requestFocus();
                if (focusContentItem && tvDrawerScroll != null && targetFocus.getParent() instanceof View) {
                    View parentRow = (View) targetFocus.getParent();
                    int y = Math.max(0, parentRow.getTop() - (int) (48 * dp));
                    tvDrawerScroll.smoothScrollTo(0, y);
                }
            });
        }
    }

    private void wireGridFocus(List<View> items, int cols, int headerUpId) {
        int n = items.size();
        for (int i = 0; i < n; i++) {
            View cur = items.get(i);
            int col = i % cols;
            cur.setNextFocusLeftId(col > 0 ? items.get(i - 1).getId() : cur.getId());
            cur.setNextFocusRightId(col < cols - 1 && i + 1 < n ? items.get(i + 1).getId() : cur.getId());
            if (i < cols && headerUpId != View.NO_ID) {
                cur.setNextFocusUpId(headerUpId);
            } else if (i >= cols) {
                cur.setNextFocusUpId(items.get(i - cols).getId());
            }
            if (i + cols < n) {
                cur.setNextFocusDownId(items.get(i + cols).getId());
            } else {
                cur.setNextFocusDownId(cur.getId());
            }
        }
    }

    private TextView makeTvDrawerTab(float dp, String label, boolean active) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(15);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding((int) (16 * dp), (int) (8 * dp), (int) (16 * dp), (int) (8 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(18 * dp);
        if (active) {
            bg.setColor(0x28FFB454);
            bg.setStroke((int) (1.5f * dp), 0xFFFFB454);
            tv.setTextColor(0xFFFFB454);
        } else {
            bg.setColor(0x18FFFFFF);
            bg.setStroke((int) (1 * dp), 0x22FFFFFF);
            tv.setTextColor(0xDDFFFFFF);
        }
        tv.setBackground(bg);
        TvHelper.applyChipFocus(tv);
        return tv;
    }

    private TextView makeTvGridCell(float dp, String label, boolean active, boolean enabled) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(14);
        tv.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding((int) (10 * dp), (int) (8 * dp), (int) (10 * dp), (int) (8 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(10 * dp);
        if (active) {
            bg.setColor(0xFFFFB454);
            tv.setTextColor(0xFF1A1002);
        } else {
            bg.setColor(0xFF1E222E);
            bg.setStroke((int) (1 * dp), 0x26FFFFFF);
            tv.setTextColor(enabled ? Color.WHITE : 0x66FFFFFF);
        }
        tv.setBackground(bg);
        tv.setEnabled(enabled);
        if (enabled) {
            TvHelper.applyChipFocus(tv);
        } else {
            tv.setFocusable(false);
            tv.setAlpha(0.45f);
        }
        return tv;
    }

    private void updateTvOverlayMeta() {
        if (!isTvMode)
            return;
        if (tvTitleTv != null) {
            tvTitleTv.setText(detail != null && !TextUtils.isEmpty(detail.name) ? detail.name : item.title);
        }
        if (tvMetaTv != null) {
            List<String> parts = new ArrayList<>();
            parts.add(getCurrentEpisodeTitle());
            if (currentStream != null && !TextUtils.isEmpty(currentStream.lineName)) {
                parts.add(currentStream.lineName);
            }
            parts.add(formatSpeed(playbackSpeed));
            if (isValidRating(item.rating)) {
                parts.add(formatRating(item.rating));
            }
            String meta = buildMetadataLine();
            if (!meta.isEmpty()) {
                parts.add(meta);
            }
            tvMetaTv.setText(TextUtils.join(" · ", parts));
        }
        rebuildTvActionRow();
    }

    private void showTvHud(String message) {
        if (tvHudTv == null)
            return;
        tvHudTv.setText(message);
        tvHudTv.setVisibility(View.VISIBLE);
        uiHandler.removeCallbacks(hideHudTask);
        uiHandler.postDelayed(hideHudTask, 1800);
    }

    private void showTvInfoDialog() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        float dp = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (22 * dp), (int) (20 * dp), (int) (22 * dp), (int) (20 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(18 * dp);
        bg.setColor(0xF5141720);
        bg.setStroke((int) (1 * dp), 0x33FFFFFF);
        box.setBackground(bg);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText((detail != null && !TextUtils.isEmpty(detail.name) ? detail.name : item.title) + " · 简介与演职表");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = makeTvDrawerTab(dp, "关闭", false);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        header.addView(closeBtn);
        box.addView(header);

        ScrollView sc = new ScrollView(this);
        sc.setPadding(0, (int) (14 * dp), 0, 0);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        String meta = buildMetadataLine();
        if (!meta.isEmpty()) {
            TextView metaTv = new TextView(this);
            metaTv.setText(meta);
            metaTv.setTextColor(0xFFFFB454);
            metaTv.setTextSize(13);
            metaTv.setPadding(0, 0, 0, (int) (10 * dp));
            content.addView(metaTv);
        }
        if (detail != null && !TextUtils.isEmpty(detail.director)) {
            TextView dirTv = new TextView(this);
            dirTv.setText("导演：" + detail.director);
            dirTv.setTextColor(0xDDFFFFFF);
            dirTv.setTextSize(14);
            dirTv.setPadding(0, 0, 0, (int) (6 * dp));
            content.addView(dirTv);
        }
        if (detail != null && !TextUtils.isEmpty(detail.actor)) {
            TextView actTv = new TextView(this);
            actTv.setText("主演：" + detail.actor);
            actTv.setTextColor(0xDDFFFFFF);
            actTv.setTextSize(14);
            actTv.setPadding(0, 0, 0, (int) (10 * dp));
            content.addView(actTv);
        }
        String blurb = getEffectiveBlurb();
        if (!TextUtils.isEmpty(blurb)) {
            TextView blurbTv = new TextView(this);
            blurbTv.setText(blurb);
            blurbTv.setTextColor(0xCCFFFFFF);
            blurbTv.setTextSize(14);
            blurbTv.setLineSpacing(4 * dp, 1.15f);
            content.addView(blurbTv);
        }

        sc.addView(content);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        box.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.min((int) (320 * dp), (int) (dm.heightPixels * 0.55f))));

        dialog.setContentView(box);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            int w = Math.min((int) (dm.widthPixels * 0.72f), (int) (600 * dp));
            dialog.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        closeBtn.requestFocus();
    }

    // ==================== Mobile Detail Section (Matches Reference Screenshot) ====================

    private void renderDetailUi() {
        if (isTvMode) {
            updateTvOverlayMeta();
            if (tvDrawerVisible) {
                renderTvDrawer(false);
            }
            return;
        }

        updateMobileOverlayMeta();
        if (infoContainer == null)
            return;

        while (infoContainer.getChildCount() > 1) {
            infoContainer.removeViewAt(1);
        }

        float dp = getResources().getDisplayMetrics().density;
        int accent = UiTheme.accent(this);
        int accentTint = (accent & 0x00FFFFFF) | 0x22000000;
        int accentStroke = (accent & 0x00FFFFFF) | 0x88000000;
        boolean dark = UiTheme.isDark(this);

        // 1. 标题 + 元信息 + 右侧评分/来源徽章
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams titleRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleRowLp.bottomMargin = (int) (14 * dp);

        LinearLayout titleLeft = new LinearLayout(this);
        titleLeft.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText(detail != null && !TextUtils.isEmpty(detail.name) ? detail.name : item.title);
        titleTv.setTextSize(22);
        titleTv.setTextColor(UiTheme.text(this));
        titleTv.setTypeface(null, Typeface.BOLD);
        titleLeft.addView(titleTv);

        String metaText = buildMetadataLine();
        if (!metaText.isEmpty()) {
            TextView metaTv = new TextView(this);
            metaTv.setText(metaText);
            metaTv.setTextSize(12.5f);
            metaTv.setTextColor(UiTheme.textDim(this));
            metaTv.setPadding(0, (int) (4 * dp), 0, 0);
            titleLeft.addView(metaTv);
        }

        titleRow.addView(titleLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 右侧金色评分胶囊（若无评分则显示片源胶囊）
        TextView badgeTv = new TextView(this);
        boolean hasRating = isValidRating(item.rating);
        badgeTv.setText(hasRating ? formatRating(item.rating) : item.sourceId.label);
        badgeTv.setTextSize(13);
        badgeTv.setTypeface(null, Typeface.BOLD);
        badgeTv.setTextColor(dark ? 0xFFFFB454 : 0xFFC26A0E);
        badgeTv.setPadding((int) (11 * dp), (int) (5 * dp), (int) (11 * dp), (int) (5 * dp));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(10 * dp);
        badgeBg.setColor(dark ? 0x26FFB454 : 0x1FD97516);
        badgeBg.setStroke((int) (1 * dp), dark ? 0x44FFB454 : 0x44D97516);
        badgeTv.setBackground(badgeBg);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.leftMargin = (int) (10 * dp);
        titleRow.addView(badgeTv, badgeLp);

        infoContainer.addView(titleRow, titleRowLp);

        // 2. 快捷操作栏（全屏 / 下一集 / 倍速 / 投屏 / 小窗）
        LinearLayout actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.HORIZONTAL);
        actionBar.setGravity(Gravity.CENTER);
        actionBar.setClipChildren(false);
        actionBar.setClipToPadding(false);
        LinearLayout.LayoutParams actionBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionBarLp.bottomMargin = (int) (14 * dp);

        LinearLayout actFs = makeQuickActionItem(dp, R.drawable.ic_player_fullscreen, "全屏", false, true);
        actFs.setOnClickListener(v -> toggleFullscreen());
        detailFullscreenBtn = actFs;
        actionBar.addView(actFs, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        boolean hasNext = hasNextEpisode();
        LinearLayout actNext = makeQuickActionItem(dp, R.drawable.ic_player_next, "下一集", false, hasNext);
        actNext.setOnClickListener(v -> {
            if (hasNextEpisode())
                playNextEpisode();
        });
        actionBar.addView(actNext, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        boolean speedActive = Math.abs(playbackSpeed - 1.0f) >= 0.01f;
        LinearLayout actSpeed = makeQuickActionItem(dp, R.drawable.ic_player_speed,
                speedActive ? ("倍速 " + formatSpeed(playbackSpeed)) : "倍速", speedActive, true);
        actSpeed.setOnClickListener(v -> showSpeedDialog());
        actionBar.addView(actSpeed, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        boolean casting = activeCastDevice != null;
        LinearLayout actCast = makeQuickActionItem(dp, R.drawable.ic_player_cast,
                casting ? "投屏中" : "投屏", casting, true);
        actCast.setOnClickListener(v -> showCastDialog());
        actionBar.addView(actCast, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            LinearLayout actPip = makeQuickActionItem(dp, R.drawable.ic_player_pip, "小窗", false, true);
            actPip.setOnClickListener(v -> enterPip());
            actionBar.addView(actPip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        infoContainer.addView(actionBar, actionBarLp);

        // 3. 简介与演职表可折叠卡片
        if (hasSynopsisOrCast()) {
            LinearLayout synopsisCard = UiTheme.makeCard(this);
            synopsisCard.setPadding((int) (14 * dp), (int) (13 * dp), (int) (14 * dp), (int) (13 * dp));
            TvHelper.applyListRowFocus(synopsisCard);
            LinearLayout.LayoutParams synLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            synLp.bottomMargin = (int) (14 * dp);

            LinearLayout synHeader = new LinearLayout(this);
            synHeader.setOrientation(LinearLayout.HORIZONTAL);
            synHeader.setGravity(Gravity.CENTER_VERTICAL);

            TextView synTitle = new TextView(this);
            synTitle.setText("简介与演职表");
            synTitle.setTextSize(15);
            synTitle.setTypeface(null, Typeface.BOLD);
            synTitle.setTextColor(UiTheme.text(this));
            synHeader.addView(synTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            ImageView chevronIv = new ImageView(this);
            chevronIv.setImageResource(synopsisExpanded
                    ? R.drawable.ic_player_chevron_up
                    : R.drawable.ic_player_chevron_down);
            chevronIv.setColorFilter(UiTheme.textDim(this));
            synHeader.addView(chevronIv, new LinearLayout.LayoutParams((int) (20 * dp), (int) (20 * dp)));
            synopsisCard.addView(synHeader);

            String blurb = getEffectiveBlurb();
            TextView blurbTv = new TextView(this);
            blurbTv.setTextSize(13);
            blurbTv.setTextColor(UiTheme.textDim(this));
            blurbTv.setLineSpacing(2 * dp, 1.15f);
            blurbTv.setPadding(0, (int) (8 * dp), 0, 0);
            if (!TextUtils.isEmpty(blurb)) {
                blurbTv.setText(blurb);
            } else {
                StringBuilder sb = new StringBuilder();
                if (detail != null && !TextUtils.isEmpty(detail.director))
                    sb.append("导演：").append(detail.director);
                if (detail != null && !TextUtils.isEmpty(detail.actor)) {
                    if (sb.length() > 0)
                        sb.append("  ");
                    sb.append("主演：").append(detail.actor);
                }
                blurbTv.setText(sb.toString());
            }
            if (!synopsisExpanded) {
                blurbTv.setMaxLines(2);
                blurbTv.setEllipsize(TextUtils.TruncateAt.END);
            } else {
                blurbTv.setMaxLines(Integer.MAX_VALUE);
                blurbTv.setEllipsize(null);
            }
            synopsisCard.addView(blurbTv);

            LinearLayout castExtra = new LinearLayout(this);
            castExtra.setOrientation(LinearLayout.VERTICAL);
            castExtra.setPadding(0, (int) (8 * dp), 0, 0);
            boolean hasCastLines = false;
            if (detail != null && !TextUtils.isEmpty(detail.director) && !TextUtils.isEmpty(blurb)) {
                TextView dirTv = new TextView(this);
                dirTv.setText("导演：" + detail.director);
                dirTv.setTextSize(12.5f);
                dirTv.setTextColor(UiTheme.textDim(this));
                dirTv.setPadding(0, 0, 0, (int) (4 * dp));
                castExtra.addView(dirTv);
                hasCastLines = true;
            }
            if (detail != null && !TextUtils.isEmpty(detail.actor) && !TextUtils.isEmpty(blurb)) {
                TextView actTv = new TextView(this);
                actTv.setText("主演：" + detail.actor);
                actTv.setTextSize(12.5f);
                actTv.setTextColor(UiTheme.textDim(this));
                castExtra.addView(actTv);
                hasCastLines = true;
            }
            if (hasCastLines) {
                castExtra.setVisibility(synopsisExpanded ? View.VISIBLE : View.GONE);
                synopsisCard.addView(castExtra);
            }

            final boolean hasCastFinal = hasCastLines;
            synopsisCard.setOnClickListener(v -> {
                synopsisExpanded = !synopsisExpanded;
                chevronIv.setImageResource(synopsisExpanded
                        ? R.drawable.ic_player_chevron_up
                        : R.drawable.ic_player_chevron_down);
                if (synopsisExpanded) {
                    blurbTv.setMaxLines(Integer.MAX_VALUE);
                    blurbTv.setEllipsize(null);
                } else {
                    blurbTv.setMaxLines(2);
                    blurbTv.setEllipsize(TextUtils.TruncateAt.END);
                }
                if (hasCastFinal) {
                    castExtra.setVisibility(synopsisExpanded ? View.VISIBLE : View.GONE);
                }
            });

            infoContainer.addView(synopsisCard, synLp);
        }

        // 4. 播放线路与选集卡片（完全对应参考图排版）
        boolean hasSeasons = detail != null && detail.seasons.size() > 1;
        boolean hasLines = !lines.isEmpty();
        boolean hasQualities = detail != null && !detail.qualities.isEmpty();
        boolean hasEpisodes = detail != null && !detail.episodes.isEmpty();

        if (hasSeasons || hasLines || hasQualities || hasEpisodes) {
            LinearLayout playCard = UiTheme.makeCard(this);
            playCard.setPadding((int) (14 * dp), (int) (14 * dp), (int) (14 * dp), (int) (14 * dp));
            playCard.setClipChildren(false);
            playCard.setClipToPadding(false);
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = (int) (16 * dp);

            // 头部：竖条指示器 + "播放线路与选集" + "共 N 集" 徽章 + 右侧 "⇅ 正序/倒序" 按钮
            LinearLayout cardHeader = new LinearLayout(this);
            cardHeader.setOrientation(LinearLayout.HORIZONTAL);
            cardHeader.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chLp.bottomMargin = (int) (12 * dp);

            View indicator = new View(this);
            GradientDrawable indBg = new GradientDrawable();
            indBg.setColor(accent);
            indBg.setCornerRadius(2 * dp);
            indicator.setBackground(indBg);
            LinearLayout.LayoutParams indLp = new LinearLayout.LayoutParams((int) (3.5f * dp), (int) (16 * dp));
            indLp.rightMargin = (int) (8 * dp);
            cardHeader.addView(indicator, indLp);

            TextView cardTitle = new TextView(this);
            cardTitle.setText("播放线路与选集");
            cardTitle.setTextSize(15.5f);
            cardTitle.setTypeface(null, Typeface.BOLD);
            cardTitle.setTextColor(UiTheme.text(this));
            cardHeader.addView(cardTitle);

            if (hasEpisodes) {
                TextView countBadge = new TextView(this);
                countBadge.setText("共 " + detail.episodes.size() + " 集");
                countBadge.setTextSize(11);
                countBadge.setTypeface(null, Typeface.BOLD);
                countBadge.setTextColor(accent);
                countBadge.setPadding((int) (8 * dp), (int) (3 * dp), (int) (8 * dp), (int) (3 * dp));
                GradientDrawable cbBg = new GradientDrawable();
                cbBg.setCornerRadius(10 * dp);
                cbBg.setColor(accentTint);
                countBadge.setBackground(cbBg);
                LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cbLp.leftMargin = (int) (8 * dp);
                cardHeader.addView(countBadge, cbLp);
            }

            cardHeader.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

            if (hasEpisodes && detail.episodes.size() > 1) {
                LinearLayout sortPill = new LinearLayout(this);
                sortPill.setOrientation(LinearLayout.HORIZONTAL);
                sortPill.setGravity(Gravity.CENTER_VERTICAL);
                sortPill.setPadding((int) (10 * dp), (int) (5 * dp), (int) (10 * dp), (int) (5 * dp));
                GradientDrawable spBg = new GradientDrawable();
                spBg.setCornerRadius(14 * dp);
                spBg.setColor(UiTheme.chipInactiveBg(this));
                spBg.setStroke((int) (1 * dp), UiTheme.cardBorder(this));
                sortPill.setBackground(spBg);

                ImageView sortIv = new ImageView(this);
                sortIv.setImageResource(R.drawable.ic_player_sort);
                sortIv.setColorFilter(UiTheme.textDim(this));
                LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams((int) (14 * dp), (int) (14 * dp));
                siLp.rightMargin = (int) (4 * dp);
                sortPill.addView(sortIv, siLp);

                TextView sortTv = new TextView(this);
                sortTv.setText(episodesReversed ? "倒序" : "正序");
                sortTv.setTextSize(12);
                sortTv.setTextColor(UiTheme.text(this));
                sortPill.addView(sortTv);

                sortPill.setOnClickListener(v -> {
                    episodesReversed = !episodesReversed;
                    renderDetailUi();
                });
                TvHelper.applyChipFocus(sortPill);
                cardHeader.addView(sortPill);
            }

            playCard.addView(cardHeader, chLp);

            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipLp.rightMargin = (int) (8 * dp);

            // 分季选择（多季时显示）
            if (hasSeasons) {
                HorizontalScrollView hsv = new HorizontalScrollView(this);
                hsv.setHorizontalScrollBarEnabled(false);
                hsv.setClipChildren(false);
                hsv.setClipToPadding(false);
                LinearLayout row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                for (Models.SeasonOption s : detail.seasons) {
                    boolean active = s.sid.equals(currentVodId);
                    TextView chip = makeOutlinedChip(dp, s.title, active, true);
                    chip.setOnClickListener(v -> loadDetailAndPlay(s.sid, 0));
                    row.addView(chip, new LinearLayout.LayoutParams(chipLp));
                }
                hsv.addView(row);
                LinearLayout.LayoutParams hsvLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hsvLp.bottomMargin = (int) (10 * dp);
                playCard.addView(hsv, hsvLp);
            }

            // 源1线路胶囊行（参考图中 Line 2 (12) / Line 1 (12) 样式）
            if (hasLines) {
                HorizontalScrollView hsv = new HorizontalScrollView(this);
                hsv.setHorizontalScrollBarEnabled(false);
                hsv.setClipChildren(false);
                hsv.setClipToPadding(false);
                LinearLayout row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                int epCount = detail != null ? detail.episodes.size() : 0;
                for (Models.PlayLine l : lines) {
                    boolean active = selectedLine == l;
                    String label = epCount > 0 ? (l.name + " (" + epCount + ")") : l.name;
                    TextView chip = makeOutlinedChip(dp, label, active, l.playable);
                    chip.setOnClickListener(v -> {
                        if (l.playable)
                            switchS1Line(l);
                    });
                    row.addView(chip, new LinearLayout.LayoutParams(chipLp));
                }
                hsv.addView(row);
                LinearLayout.LayoutParams hsvLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hsvLp.bottomMargin = (int) (12 * dp);
                playCard.addView(hsv, hsvLp);
            }

            // 源2清晰度胶囊行
            if (hasQualities) {
                HorizontalScrollView hsv = new HorizontalScrollView(this);
                hsv.setHorizontalScrollBarEnabled(false);
                hsv.setClipChildren(false);
                hsv.setClipToPadding(false);
                LinearLayout row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                for (Models.QualityOption q : detail.qualities) {
                    boolean active = selectedQuality != null && selectedQuality == q.value;
                    TextView chip = makeOutlinedChip(dp, q.label, active, true);
                    chip.setOnClickListener(v -> {
                        selectedQuality = q.value;
                        if (detail != null && episodeIndex < detail.episodes.size()) {
                            playEpisode(detail.episodes.get(episodeIndex), q.value);
                        }
                    });
                    row.addView(chip, new LinearLayout.LayoutParams(chipLp));
                }
                hsv.addView(row);
                LinearLayout.LayoutParams hsvLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                hsvLp.bottomMargin = (int) (12 * dp);
                playCard.addView(hsv, hsvLp);
            }

            // 4列选集网格（选中项实心强调色+音波图标）
            if (hasEpisodes) {
                List<Models.Episode> ordered = getOrderedEpisodes();
                int total = ordered.size();
                int showCount = (!episodesExpanded && total > COLLAPSED_EPISODE_LIMIT)
                        ? COLLAPSED_EPISODE_LIMIT
                        : total;
                int cols = 4;

                for (int r = 0; r < showCount; r += cols) {
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setClipChildren(false);
                    row.setClipToPadding(false);
                    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rowLp.bottomMargin = (int) (8 * dp);

                    for (int c = 0; c < cols; c++) {
                        int idx = r + c;
                        LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, (int) (38 * dp), 1f);
                        if (c < cols - 1)
                            cellLp.rightMargin = (int) (8 * dp);

                        if (idx < showCount) {
                            Models.Episode ep = ordered.get(idx);
                            boolean active = ep.episodeIndex == episodeIndex;
                            LinearLayout cell = makeEpisodeGridCell(dp, ep.title, active);
                            cell.setOnClickListener(v -> playEpisode(ep, selectedQuality));
                            row.addView(cell, cellLp);
                        } else {
                            row.addView(new View(this), cellLp);
                        }
                    }
                    playCard.addView(row, rowLp);
                }

                // 展开全部 / 收起选集 居中胶囊按钮
                if (total > COLLAPSED_EPISODE_LIMIT) {
                    LinearLayout togglePill = new LinearLayout(this);
                    togglePill.setOrientation(LinearLayout.HORIZONTAL);
                    togglePill.setGravity(Gravity.CENTER);
                    togglePill.setPadding((int) (22 * dp), (int) (9 * dp), (int) (22 * dp), (int) (9 * dp));
                    GradientDrawable tpBg = new GradientDrawable();
                    tpBg.setCornerRadius(20 * dp);
                    tpBg.setColor(accentTint);
                    tpBg.setStroke((int) (1 * dp), accentStroke);
                    togglePill.setBackground(tpBg);

                    ImageView arrowIv = new ImageView(this);
                    arrowIv.setImageResource(episodesExpanded
                            ? R.drawable.ic_player_chevron_up
                            : R.drawable.ic_player_chevron_down);
                    arrowIv.setColorFilter(accent);
                    LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams((int) (16 * dp), (int) (16 * dp));
                    aLp.rightMargin = (int) (6 * dp);
                    togglePill.addView(arrowIv, aLp);

                    TextView labelTv = new TextView(this);
                    labelTv.setText(episodesExpanded ? "收起选集" : ("展开全部 " + total + " 集"));
                    labelTv.setTextSize(13);
                    labelTv.setTypeface(null, Typeface.BOLD);
                    labelTv.setTextColor(accent);
                    togglePill.addView(labelTv);

                    togglePill.setOnClickListener(v -> {
                        episodesExpanded = !episodesExpanded;
                        renderDetailUi();
                    });
                    TvHelper.applyChipFocus(togglePill);

                    LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    tpLp.gravity = Gravity.CENTER_HORIZONTAL;
                    tpLp.topMargin = (int) (6 * dp);
                    playCard.addView(togglePill, tpLp);
                }
            }

            infoContainer.addView(playCard, cardLp);
        }
    }

    private LinearLayout makeQuickActionItem(float dp, int iconRes, String label, boolean active, boolean enabled) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding((int) (6 * dp), (int) (6 * dp), (int) (6 * dp), (int) (6 * dp));
        col.setClickable(enabled);
        col.setAlpha(enabled ? 1.0f : 0.4f);

        int color = active ? UiTheme.accent(this) : UiTheme.text(this);
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(color);
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams((int) (22 * dp), (int) (22 * dp));
        ivLp.bottomMargin = (int) (5 * dp);
        col.addView(iv, ivLp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTextColor(active ? UiTheme.accent(this) : UiTheme.textDim(this));
        tv.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setSingleLine(true);
        col.addView(tv);
        if (enabled) {
            TvHelper.applyChipFocus(col);
        } else {
            col.setFocusable(false);
            col.setClickable(false);
        }
        return col;
    }

    private TextView makeOutlinedChip(float dp, String label, boolean active, boolean enabled) {
        int accent = UiTheme.accent(this);
        int accentTint = (accent & 0x00FFFFFF) | 0x20000000;
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(13);
        tv.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding((int) (14 * dp), (int) (7 * dp), (int) (14 * dp), (int) (7 * dp));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(16 * dp);
        if (active) {
            bg.setColor(accentTint);
            bg.setStroke((int) (1.2f * dp), accent);
            tv.setTextColor(accent);
        } else {
            bg.setColor(UiTheme.chipInactiveBg(this));
            bg.setStroke((int) (1 * dp), UiTheme.cardBorder(this));
            tv.setTextColor(UiTheme.text(this));
        }
        tv.setBackground(bg);
        tv.setEnabled(enabled);
        if (enabled) {
            TvHelper.applyChipFocus(tv);
        } else {
            tv.setFocusable(false);
            tv.setAlpha(0.45f);
        }
        return tv;
    }

    private LinearLayout makeEpisodeGridCell(float dp, String title, boolean active) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding((int) (6 * dp), 0, (int) (6 * dp), 0);

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(9 * dp);
        if (active) {
            bg.setColor(UiTheme.accent(this));
        } else {
            bg.setColor(UiTheme.chipInactiveBg(this));
            bg.setStroke((int) (1 * dp), UiTheme.cardBorder(this));
        }
        cell.setBackground(bg);

        if (active) {
            ImageView wave = new ImageView(this);
            wave.setImageResource(R.drawable.ic_player_playing);
            wave.setColorFilter(0xFF1A1002);
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams((int) (13 * dp), (int) (13 * dp));
            wLp.rightMargin = (int) (3 * dp);
            cell.addView(wave, wLp);
        }

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(12.5f);
        tv.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(active ? 0xFF1A1002 : UiTheme.text(this));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        cell.addView(tv);
        TvHelper.applyChipFocus(cell);
        return cell;
    }

    // ==================== Mobile Quick Episodes Dialog (For Top-Right List Icon & Fullscreen) ====================

    private void showQuickEpisodesDialog() {
        if (detail == null || detail.episodes.isEmpty()) {
            Toast.makeText(this, "暂无可选分集", Toast.LENGTH_SHORT).show();
            return;
        }
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        float dp = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (16 * dp), (int) (16 * dp), (int) (16 * dp), (int) (16 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(18 * dp);
        bg.setColor(UiTheme.bg(this));
        bg.setStroke((int) (1 * dp), UiTheme.cardBorder(this));
        box.setBackground(bg);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, (int) (12 * dp));

        TextView title = new TextView(this);
        title.setText("选集（共 " + detail.episodes.size() + " 集）");
        title.setTextSize(16);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(UiTheme.text(this));
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = UiTheme.makePillButton(this, "关闭", false);
        closeBtn.setId(View.generateViewId());
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        header.addView(closeBtn);
        box.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        grid.setPadding((int) (4 * dp), (int) (4 * dp), (int) (4 * dp), (int) (4 * dp));

        List<Models.Episode> ordered = getOrderedEpisodes();
        int cols = isFullscreen ? 5 : 4;
        List<View> gridViews = new ArrayList<>();
        View initialFocus = null;
        for (int r = 0; r < ordered.size(); r += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setClipChildren(false);
            row.setClipToPadding(false);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = (int) (8 * dp);
            for (int c = 0; c < cols; c++) {
                int idx = r + c;
                LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(0, (int) (38 * dp), 1f);
                if (c < cols - 1)
                    cellLp.rightMargin = (int) (8 * dp);
                if (idx < ordered.size()) {
                    Models.Episode ep = ordered.get(idx);
                    boolean active = ep.episodeIndex == episodeIndex;
                    LinearLayout cell = makeEpisodeGridCell(dp, ep.title, active);
                    cell.setId(View.generateViewId());
                    cell.setOnClickListener(v -> {
                        dialog.dismiss();
                        playEpisode(ep, selectedQuality);
                    });
                    row.addView(cell, cellLp);
                    gridViews.add(cell);
                    if (active)
                        initialFocus = cell;
                } else {
                    row.addView(new View(this), cellLp);
                }
            }
            grid.addView(row, rowLp);
        }
        wireGridFocus(gridViews, cols, closeBtn.getId());
        if (!gridViews.isEmpty()) {
            closeBtn.setNextFocusDownId(gridViews.get(0).getId());
        }
        scroll.addView(grid);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int maxH = Math.min((int) (340 * dp), (int) (dm.heightPixels * 0.6f));
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        dialog.setContentView(box);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            int w = Math.min((int) (dm.widthPixels * 0.9f), (int) (460 * dp));
            dialog.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        final View focusTarget = initialFocus != null ? initialFocus : (gridViews.isEmpty() ? closeBtn : gridViews.get(0));
        focusTarget.post(() -> {
            focusTarget.requestFocus();
            if (focusTarget.getParent() instanceof View) {
                View parentRow = (View) focusTarget.getParent();
                int y = Math.max(0, parentRow.getTop() - (int) (48 * dp));
                scroll.smoothScrollTo(0, y);
            }
        });
    }

    // ==================== Shared Helpers ====================

    private SeekBar createSeekBar(float dp) {
        SeekBar sb = new SeekBar(this);
        sb.setId(View.generateViewId());
        int tint = isTvMode ? 0xFFFFB454 : UiTheme.accent(this);
        sb.getProgressDrawable().setTint(tint);
        sb.getThumb().setTint(tint);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (fromUser) {
                    if (curTimeTv != null)
                        curTimeTv.setText(formatTime(progress));
                    if (!isDraggingSeek && player != null) {
                        player.seekTo(progress);
                        scheduleHideControls();
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
                isDraggingSeek = true;
                uiHandler.removeCallbacks(hideControlsTask);
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                isDraggingSeek = false;
                if (player != null)
                    player.seekTo(s.getProgress());
                scheduleHideControls();
            }
        });
        return sb;
    }

    private ImageView makeIconBtn(float dp, int resId, int sizeDp) {
        ImageView iv = new ImageView(this);
        iv.setId(View.generateViewId());
        iv.setImageResource(resId);
        int pad = (int) (6 * dp);
        iv.setPadding(pad, pad, pad, pad);
        iv.setLayoutParams(new LinearLayout.LayoutParams((int) (sizeDp * dp), (int) (sizeDp * dp)));
        iv.setClickable(true);
        iv.setFocusable(true);
        TvHelper.applyChipFocus(iv);
        return iv;
    }

    private List<Models.Episode> getOrderedEpisodes() {
        List<Models.Episode> list = new ArrayList<>();
        if (detail == null)
            return list;
        if (!episodesReversed) {
            list.addAll(detail.episodes);
        } else {
            for (int i = detail.episodes.size() - 1; i >= 0; i--) {
                list.add(detail.episodes.get(i));
            }
        }
        return list;
    }

    private boolean hasNextEpisode() {
        return detail != null && episodeIndex + 1 < detail.episodes.size();
    }

    private void playNextEpisode() {
        if (!hasNextEpisode()) {
            Toast.makeText(this, "已经是最后一集了", Toast.LENGTH_SHORT).show();
            return;
        }
        playEpisode(detail.episodes.get(episodeIndex + 1), selectedQuality);
    }

    private String getCurrentEpisodeTitle() {
        if (detail != null && episodeIndex >= 0 && episodeIndex < detail.episodes.size()) {
            return detail.episodes.get(episodeIndex).title;
        }
        return "第" + (episodeIndex + 1) + "集";
    }

    private boolean hasSynopsisOrCast() {
        if (!TextUtils.isEmpty(getEffectiveBlurb()))
            return true;
        if (detail != null && (!TextUtils.isEmpty(detail.director) || !TextUtils.isEmpty(detail.actor)))
            return true;
        return false;
    }

    private String getEffectiveBlurb() {
        if (detail != null && !TextUtils.isEmpty(detail.blurb))
            return detail.blurb.trim();
        if (item != null && !TextUtils.isEmpty(item.intro))
            return item.intro.trim();
        return "";
    }

    private String buildMetadataLine() {
        List<String> parts = new ArrayList<>();
        String year = detail != null && !TextUtils.isEmpty(detail.year) ? detail.year : item.year;
        String area = detail != null && !TextUtils.isEmpty(detail.area) ? detail.area : item.area;
        if (!TextUtils.isEmpty(year))
            parts.add(year.trim());
        if (!TextUtils.isEmpty(area))
            parts.add(area.trim());
        if (!TextUtils.isEmpty(item.category))
            parts.add(item.category.trim());
        if (!TextUtils.isEmpty(item.remarks))
            parts.add(item.remarks.trim());
        if (isValidRating(item.rating)) {
            parts.add(item.sourceId.label);
        }
        return TextUtils.join(" · ", parts);
    }

    private static boolean isValidRating(String r) {
        if (TextUtils.isEmpty(r))
            return false;
        String t = r.trim();
        return !t.equals("0") && !t.equals("0.0") && !t.equals("0分");
    }

    private static String formatRating(String r) {
        String t = r.trim();
        return t.endsWith("分") ? t : (t + " 分");
    }

    private static String formatSpeed(float sp) {
        if (Math.abs(sp - Math.round(sp)) < 0.01f) {
            return String.format("%.1fx", sp);
        }
        return sp + "x";
    }

    private void togglePlayPause() {
        if (player == null)
            return;
        if (player.isPlaying()) {
            player.pause();
            if (isTvMode || isFullscreen)
                showTvHud("⏸ 已暂停");
        } else {
            player.play();
            if (isTvMode || isFullscreen)
                showTvHud("▶ 继续播放");
        }
        updatePlayPauseUi();
    }

    private void applyPlaybackSpeed(float sp) {
        playbackSpeed = sp;
        if (player != null) {
            player.setPlaybackParameters(new PlaybackParameters(playbackSpeed));
        }
        if (speedOverlayBtn != null) {
            speedOverlayBtn.setText(formatSpeed(playbackSpeed));
        }
        renderDetailUi();
    }

    private void seekByDelta(long deltaMs) {
        if (player == null)
            return;
        long dur = Math.max(0, player.getDuration());
        long cur = Math.max(0, player.getCurrentPosition());
        long target = cur + deltaMs;
        if (target < 0)
            target = 0;
        if (dur > 0 && target > dur)
            target = dur;
        player.seekTo(target);
        if (seekBar != null && dur > 0) {
            seekBar.setMax((int) dur);
            seekBar.setProgress((int) target);
        }
        if (curTimeTv != null)
            curTimeTv.setText(formatTime(target));
        if (isTvMode || isFullscreen) {
            String arrow = deltaMs >= 0 ? "⏩ +" + (deltaMs / 1000) + "秒" : "⏪ " + (deltaMs / 1000) + "秒";
            String suffix = dur > 0 ? ("  " + formatTime(target) + " / " + formatTime(dur))
                    : ("  " + formatTime(target));
            showTvHud(arrow + suffix);
        }
    }

    // ==================== Fullscreen & PiP ====================

    private void toggleFullscreen() {
        if (isTvMode)
            return;
        isFullscreen = !isFullscreen;
        setRequestedOrientation(isFullscreen ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : (initialLandscape ? ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
        if (isFullscreen) {
            hideSystemBars();
        } else {
            showSystemBars();
        }
        if (detailScroll != null) {
            detailScroll.setVisibility(isFullscreen ? View.GONE : View.VISIBLE);
        }
        if (fsBtn != null) {
            fsBtn.setImageResource(
                    isFullscreen ? R.drawable.ic_player_fullscreen_exit : R.drawable.ic_player_fullscreen);
        }
        ViewGroup.LayoutParams lp = videoBox.getLayoutParams();
        lp.height = isFullscreen ? ViewGroup.LayoutParams.MATCH_PARENT
                : calcPortraitVideoHeight(getResources().getDisplayMetrics().density);
        videoBox.setLayoutParams(lp);
        if (root != null) {
            if (isFullscreen)
                root.setPadding(0, 0, 0, 0);
            else
                ViewCompat.requestApplyInsets(root);
        }
        updateMobileOverlayFocusChain();
        if (isFullscreen) {
            showControllerNow(true);
        } else {
            showControllerNow(false);
            if (detailFullscreenBtn != null) {
                detailFullscreenBtn.post(() -> detailFullscreenBtn.requestFocus());
            } else if (fsBtn != null) {
                fsBtn.post(() -> fsBtn.requestFocus());
            }
        }
    }

    private void enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            enterPictureInPictureMode(buildPipParams());
        }
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.O)
    private PictureInPictureParams buildPipParams() {
        java.util.ArrayList<RemoteAction> actions = new java.util.ArrayList<>();
        actions.add(makePipAction(android.R.drawable.ic_media_rew, "快退10秒", PIP_REWIND));
        boolean playing = player != null && player.isPlaying();
        actions.add(makePipAction(
                playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? "暂停" : "播放",
                PIP_TOGGLE));
        actions.add(makePipAction(android.R.drawable.ic_media_ff, "快进10秒", PIP_FORWARD));
        return new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(16, 9))
                .setActions(actions)
                .build();
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.O)
    private RemoteAction makePipAction(int iconRes, String title, int type) {
        Intent intent = new Intent(ACTION_PIP_CONTROL).setPackage(getPackageName()).putExtra(EXTRA_PIP_TYPE, type);
        PendingIntent pi = PendingIntent.getBroadcast(
                this,
                type,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new RemoteAction(Icon.createWithResource(this, iconRes), title, title, pi);
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!isTvMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && player != null && player.isPlaying()) {
            enterPip();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (controlsOverlay != null) {
            controlsOverlay.setVisibility(isInPictureInPictureMode ? View.GONE : (controlsVisible ? View.VISIBLE : View.GONE));
        }
        if (detailScroll != null) {
            detailScroll.setVisibility(isInPictureInPictureMode || isFullscreen ? View.GONE : View.VISIBLE);
        }
        if (videoBox != null) {
            ViewGroup.LayoutParams lp = videoBox.getLayoutParams();
            if (isInPictureInPictureMode || isFullscreen || isTvMode) {
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            } else {
                lp.height = calcPortraitVideoHeight(getResources().getDisplayMetrics().density);
            }
            videoBox.setLayoutParams(lp);
        }
        if (!isInPictureInPictureMode && getLifecycle().getCurrentState() == Lifecycle.State.CREATED) {
            if (player != null)
                player.pause();
        }
    }

    // ==================== Data Loading & Playback ====================

    private void loadDetailAndPlay(String vodId, int epIdx) {
        currentVodId = vodId;
        loadingBar.setVisibility(View.VISIBLE);
        hideError();

        new Thread(() -> {
            try {
                Models.VodDetail d = Aggregator.detail(item.sourceId, vodId);
                detail = d;
                if (selectedQuality == null && !d.qualities.isEmpty()) {
                    for (Models.QualityOption q : d.qualities) {
                        if ((q.label != null && q.label.toLowerCase().contains("720")) || q.value == 2) {
                            selectedQuality = q.value;
                            break;
                        }
                    }
                    if (selectedQuality == null) {
                        selectedQuality = d.qualities.get(0).value;
                    }
                }
                int target = Math.min(epIdx, Math.max(0, d.episodes.size() - 1));
                runOnUiThread(() -> {
                    renderDetailUi();
                    if (!d.episodes.isEmpty()) {
                        playEpisode(d.episodes.get(target), selectedQuality);
                    } else {
                        loadingBar.setVisibility(View.GONE);
                        showError("没有可播放的分集");
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    loadingBar.setVisibility(View.GONE);
                    showError(e.getMessage());
                });
            }
        }).start();
    }

    private void playEpisode(Models.Episode ep, Integer quality) {
        final int gen = ++playGeneration;
        episodeIndex = ep.episodeIndex;
        loadingBar.setVisibility(View.VISIBLE);
        hideError();
        if (player != null) {
            player.stop();
            player.clearMediaItems();
        }
        if (currentStream != null && currentStream.dispose != null) {
            currentStream.dispose.run();
            currentStream = null;
        }
        if (isTvMode) {
            updateTvOverlayMeta();
        } else {
            updateMobileOverlayMeta();
        }

        new Thread(() -> {
            try {
                Models.ResolvedMediaStream resolved;
                if (item.sourceId == Models.SourceId.s1) {
                    lines = Source1Service.playLinesFor(currentVodId, ep);
                    selectedLine = StreamResolver.pickPlayableLine(lines);
                    resolved = StreamResolver.resolveSource1(lines, selectedLine);
                } else {
                    s2Candidates = Source2Service.playFor(currentVodId, ep, quality);
                    if (s2Candidates.isEmpty())
                        throw new Exception("没有拿到播放地址");
                    resolved = StreamResolver.resolveSource2Candidate(s2Candidates.get(0));
                }
                if (gen != playGeneration) {
                    if (resolved.dispose != null)
                        resolved.dispose.run();
                    return;
                }
                runOnUiThread(() -> {
                    if (gen == playGeneration)
                        startPlayback(resolved);
                    else if (resolved.dispose != null)
                        resolved.dispose.run();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (gen == playGeneration) {
                        loadingBar.setVisibility(View.GONE);
                        showError(e.getMessage());
                    }
                });
            }
        }).start();
    }

    private void switchS1Line(Models.PlayLine line) {
        final int gen = ++playGeneration;
        selectedLine = line;
        loadingBar.setVisibility(View.VISIBLE);
        hideError();
        if (player != null) {
            player.stop();
            player.clearMediaItems();
        }
        if (currentStream != null && currentStream.dispose != null) {
            currentStream.dispose.run();
            currentStream = null;
        }
        new Thread(() -> {
            try {
                Models.ResolvedMediaStream resolved = StreamResolver.resolveSource1(lines, line);
                if (gen != playGeneration) {
                    if (resolved.dispose != null)
                        resolved.dispose.run();
                    return;
                }
                runOnUiThread(() -> {
                    if (gen == playGeneration)
                        startPlayback(resolved);
                    else if (resolved.dispose != null)
                        resolved.dispose.run();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (gen == playGeneration) {
                        loadingBar.setVisibility(View.GONE);
                        showError(e.getMessage());
                    }
                });
            }
        }).start();
    }

    private void startPlayback(Models.ResolvedMediaStream resolved) {
        currentStream = resolved;
        loadingBar.setVisibility(View.GONE);
        player.setMediaItem(MediaItem.fromUri(resolved.streamUrl));
        player.setPlaybackParameters(new PlaybackParameters(playbackSpeed));
        player.prepare();
        player.play();
        renderDetailUi();
    }

    // ==================== DLNA Casting ====================

    private void showCastDialog() {
        new CastDialog(this, new CastDialog.CastHost() {
            @Override
            public Models.CastDevice getActiveDevice() {
                return activeCastDevice;
            }

            @Override
            public Models.CastSource getActiveSource() {
                return activeCastSource;
            }

            @Override
            public void castToDevice(Models.CastDevice device, Runnable onSuccess,
                    java.util.function.Consumer<String> onError) {
                startCast(device, onSuccess, onError);
            }

            @Override
            public void stopCast(Runnable onDone) {
                PlayerActivity.this.stopCast(onDone);
            }
        }).show();
    }

    private void startCast(Models.CastDevice device, Runnable onSuccess, java.util.function.Consumer<String> onError) {
        new Thread(() -> {
            try {
                if (activeCastSource != null && activeCastSource.dispose != null)
                    activeCastSource.dispose.run();
                Models.CastSource src;
                if (item.sourceId == Models.SourceId.s1) {
                    src = StreamResolver.castSourceForSource1(lines, selectedLine);
                } else {
                    if (s2Candidates.isEmpty())
                        throw new Exception("没有可投屏的地址");
                    src = StreamResolver.castSourceForSource2Candidate(s2Candidates.get(0));
                }
                String title = (detail != null ? detail.name : item.title) + " - " + getCurrentEpisodeTitle();
                DlnaClient.cast(device, src.url, title);
                activeCastSource = src;
                activeCastDevice = device;
                if (!src.direct)
                    RelayKeepAliveService.start(this, title);
                runOnUiThread(() -> {
                    if (player != null) {
                        player.pause();
                        updatePlayPauseUi();
                    }
                    renderDetailUi();
                    Toast.makeText(this, "已投屏到 " + device.name + (src.direct ? "（直投）" : "（转发）"), Toast.LENGTH_SHORT)
                            .show();
                    if (onSuccess != null)
                        onSuccess.run();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    Toast.makeText(this, "投屏失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                    if (onError != null)
                        onError.accept(e.getMessage());
                });
            }
        }).start();
    }

    private void stopCast() {
        stopCast(null);
    }

    private void stopCast(Runnable onDone) {
        new Thread(() -> {
            if (activeCastDevice != null) {
                try {
                    DlnaClient.stop(activeCastDevice);
                } catch (Exception ignored) {
                }
            }
            if (activeCastSource != null && activeCastSource.dispose != null)
                activeCastSource.dispose.run();
            activeCastSource = null;
            activeCastDevice = null;
            RelayKeepAliveService.stop(this);
            if (!isFinishing() && !isDestroyed()) {
                runOnUiThread(this::renderDetailUi);
            }
            if (onDone != null)
                onDone.run();
        }).start();
    }

    private void showError(String msg) {
        String text = TextUtils.isEmpty(msg) ? "播放失败" : msg;
        if (isTvMode && tvErrorBanner != null) {
            tvErrorBanner.setText(text);
            tvErrorBanner.setVisibility(View.VISIBLE);
        } else if (errorTv != null) {
            errorTv.setText(text);
            errorTv.setVisibility(View.VISIBLE);
        }
    }

    private void hideError() {
        if (tvErrorBanner != null)
            tvErrorBanner.setVisibility(View.GONE);
        if (errorTv != null)
            errorTv.setVisibility(View.GONE);
    }

    // ==================== Speed Dialog (Mobile) ====================

    private void showSpeedDialog() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        float dp = getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (16 * dp), (int) (16 * dp), (int) (16 * dp), (int) (16 * dp));
        GradientDrawable rootBg = new GradientDrawable();
        rootBg.setCornerRadius(20 * dp);
        rootBg.setColor(UiTheme.bg(this));
        rootBg.setStroke((int) (1 * dp), UiTheme.cardBorder(this));
        box.setBackground(rootBg);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, (int) (10 * dp));
        TextView title = new TextView(this);
        title.setText("播放倍速");
        title.setTextSize(17);
        title.setTextColor(UiTheme.text(this));
        title.setTypeface(null, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = UiTheme.makePillButton(this, "关闭", false);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        header.addView(closeBtn);
        box.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setClipToPadding(false);
        list.setClipChildren(false);
        list.setPadding((int) (4 * dp), (int) (4 * dp), (int) (4 * dp), (int) (4 * dp));

        View initialFocus = null;
        for (float sp : SPEEDS) {
            boolean active = Math.abs(playbackSpeed - sp) < 0.01f;
            LinearLayout row = UiTheme.makeCard(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = (int) (8 * dp);

            TextView labelTv = new TextView(this);
            labelTv.setText(formatSpeed(sp));
            labelTv.setTextSize(15);
            labelTv.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            labelTv.setTextColor(active ? UiTheme.accent(this) : UiTheme.text(this));
            row.addView(labelTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (active) {
                TextView checkTv = new TextView(this);
                checkTv.setText("当前");
                checkTv.setTextSize(12);
                checkTv.setTypeface(null, Typeface.BOLD);
                checkTv.setTextColor(UiTheme.accent(this));
                row.addView(checkTv);
            }

            TvHelper.applyListRowFocus(row);
            row.setOnClickListener(v -> {
                applyPlaybackSpeed(sp);
                dialog.dismiss();
            });
            list.addView(row, rowLp);
            if (active)
                initialFocus = row;
        }
        scroll.addView(list);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int maxH = Math.min((int) (320 * dp), (int) (dm.heightPixels * 0.55f));
        box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        dialog.setContentView(box);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            int w = Math.min((int) (dm.widthPixels * 0.88f), (int) (380 * dp));
            dialog.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        if (initialFocus != null)
            initialFocus.requestFocus();
        else if (list.getChildCount() > 0)
            list.getChildAt(0).requestFocus();
    }

    // ==================== Controller Visibility & Progress ====================

    private final Runnable hideControlsTask = () -> {
        if (controlsOverlay != null && player != null && player.isPlaying() && !tvDrawerVisible) {
            if (controlsOverlay.hasFocus() && playerView != null) {
                suppressAutoShowOnFocus = true;
                playerView.requestFocus();
                suppressAutoShowOnFocus = false;
            }
            controlsVisible = false;
            controlsOverlay.setVisibility(View.GONE);
        }
    };

    private void toggleControls() {
        if (controlsOverlay == null)
            return;
        if (controlsVisible) {
            hideControlsNow();
        } else {
            showControllerNow(false);
        }
    }

    private void hideControlsNow() {
        if (controlsOverlay == null)
            return;
        uiHandler.removeCallbacks(hideControlsTask);
        if (controlsOverlay.hasFocus() && playerView != null) {
            suppressAutoShowOnFocus = true;
            playerView.requestFocus();
            suppressAutoShowOnFocus = false;
        }
        controlsVisible = false;
        controlsOverlay.setVisibility(View.GONE);
    }

    private void showControllerNow(boolean focusPlayPause) {
        if (controlsOverlay == null)
            return;
        controlsVisible = true;
        controlsOverlay.setVisibility(View.VISIBLE);
        scheduleHideControls();
        if (focusPlayPause) {
            View target = isTvMode ? tvPlayPauseBtn : playPauseBtn;
            if (target != null) {
                target.post(target::requestFocus);
            }
        }
    }

    private void scheduleHideControls() {
        uiHandler.removeCallbacks(hideControlsTask);
        uiHandler.postDelayed(hideControlsTask, isTvMode ? 5000 : 4000);
    }

    private void updatePlayPauseUi() {
        boolean playing = player != null && player.isPlaying();
        if (playPauseBtn != null) {
            playPauseBtn.setImageResource(playing ? R.drawable.ic_player_pause : R.drawable.ic_player_play);
        }
        if (tvPlayPauseBtn != null) {
            tvPlayPauseBtn.setText(playing ? "⏸ 暂停" : "▶ 播放");
        }
    }

    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            if (player != null && !isDraggingSeek) {
                long dur = Math.max(0, player.getDuration());
                long pos = Math.max(0, player.getCurrentPosition());
                if (dur > 0 && seekBar != null) {
                    seekBar.setMax((int) dur);
                    seekBar.setProgress((int) pos);
                }
                if (curTimeTv != null)
                    curTimeTv.setText(formatTime(pos));
                if (durTimeTv != null)
                    durTimeTv.setText(formatTime(dur));
            }
            uiHandler.postDelayed(this, 500);
        }
    };

    private void startProgressTicker() {
        uiHandler.removeCallbacks(progressTicker);
        uiHandler.post(progressTicker);
    }

    private static String formatTime(long ms) {
        long totalSec = Math.max(0, ms / 1000);
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%02d:%02d", m, s);
    }

    // ==================== Remote Control & Key Handling ====================

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && player != null) {
            int code = event.getKeyCode();

            // 通用硬件媒体键
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                togglePlayPause();
                showControllerNow(false);
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_PLAY) {
                player.play();
                updatePlayPauseUi();
                if (isTvMode)
                    showTvHud("▶ 继续播放");
                showControllerNow(false);
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                player.pause();
                updatePlayPauseUi();
                if (isTvMode)
                    showTvHud("⏸ 已暂停");
                showControllerNow(false);
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                seekByDelta(10000);
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                seekByDelta(-10000);
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_NEXT) {
                playNextEpisode();
                return true;
            } else if (code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                if (detail != null && episodeIndex > 0) {
                    playEpisode(detail.episodes.get(episodeIndex - 1), selectedQuality);
                }
                return true;
            }

            if (isTvMode) {
                return handleTvKeyDown(code, event);
            }

            return handleMobileKeyDown(code, event);
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean handleMobileKeyDown(int code, KeyEvent event) {
        boolean inPlayerArea = isFullscreen
                || (playerView != null && playerView.hasFocus())
                || (controlsOverlay != null && controlsOverlay.hasFocus());

        if (isFullscreen && code == KeyEvent.KEYCODE_BACK) {
            if (controlsVisible) {
                hideControlsNow();
            } else {
                toggleFullscreen();
            }
            return true;
        }

        if (!controlsVisible && inPlayerArea) {
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                seekByDelta(10000);
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                seekByDelta(-10000);
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                togglePlayPause();
                showControllerNow(true);
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_MENU) {
                showControllerNow(true);
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_DOWN && isFullscreen) {
                showQuickEpisodesDialog();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        if (controlsVisible && inPlayerArea) {
            if (code == KeyEvent.KEYCODE_MENU) {
                showQuickEpisodesDialog();
                return true;
            }
            if (seekBar != null && seekBar.hasFocus()) {
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    seekByDelta(-15000);
                    scheduleHideControls();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    seekByDelta(15000);
                    scheduleHideControls();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                    togglePlayPause();
                    scheduleHideControls();
                    return true;
                }
            }
            if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                    || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                scheduleHideControls();
                if (playerView != null && playerView.hasFocus() && playPauseBtn != null) {
                    playPauseBtn.requestFocus();
                    return true;
                }
            }
        }

        return super.dispatchKeyEvent(event);
    }

    private boolean handleTvKeyDown(int code, KeyEvent event) {
        // 1. 底部抽屉打开时：返回/菜单关闭抽屉，方向键交给焦点系统
        if (tvDrawerVisible) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU) {
                closeTvDrawer(false);
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        // 2. 控制栏隐藏（纯播放态）
        if (!controlsVisible) {
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                seekByDelta(10000);
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                seekByDelta(-10000);
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                openTvDrawer(TV_TAB_EPISODES);
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_MENU) {
                showControllerNow(true);
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                togglePlayPause();
                showControllerNow(true);
                return true;
            } else if (code == KeyEvent.KEYCODE_BACK) {
                long now = System.currentTimeMillis();
                if (now - lastBackPressMs < 2000) {
                    finish();
                } else {
                    lastBackPressMs = now;
                    Toast.makeText(this, "再按一次返回键退出播放", Toast.LENGTH_SHORT).show();
                }
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        // 3. 控制栏显示态
        if (code == KeyEvent.KEYCODE_BACK) {
            hideControlsNow();
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            openTvDrawer(TV_TAB_EPISODES);
            return true;
        }

        // 进度条聚焦时，左右键精准步进 ±15 秒，避免毫秒 max 导致原生步进异常
        if (seekBar != null && seekBar.hasFocus()) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                seekByDelta(-15000);
                scheduleHideControls();
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                seekByDelta(15000);
                scheduleHideControls();
                return true;
            } else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                togglePlayPause();
                scheduleHideControls();
                return true;
            }
        }

        // 底部按钮行聚焦时按“下”直接打开对应抽屉
        if (code == KeyEvent.KEYCODE_DPAD_DOWN && tvActionRow != null && tvActionRow.hasFocus()) {
            View focused = getCurrentFocus();
            int targetTab = TV_TAB_EPISODES;
            if (focused == tvLinesBtn) {
                int srcTab = defaultSourceTab();
                if (srcTab >= 0)
                    targetTab = srcTab;
            } else if (focused == tvSpeedBtn) {
                targetTab = TV_TAB_SPEED;
            }
            openTvDrawer(targetTab);
            return true;
        }

        // 延长控制栏自动隐藏；若焦点意外落在 playerView 上，拉回播放/暂停按钮
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            scheduleHideControls();
            if (playerView != null && playerView.hasFocus() && tvPlayPauseBtn != null) {
                tvPlayPauseBtn.requestFocus();
                return true;
            }
        }

        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onDestroy() {
        try {
            unregisterReceiver(pipReceiver);
        } catch (Exception ignored) {
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        uiHandler.removeCallbacksAndMessages(null);
        if (player != null) {
            long pos = player.getCurrentPosition() / 1000;
            if (pos > 0) {
                StorageManager.getInstance().saveWatchRecord(item.id, item.sourceId.name(), item.title, item.coverUrl,
                        episodeIndex, pos);
            }
            player.release();
        }
        if (currentStream != null && currentStream.dispose != null)
            currentStream.dispose.run();
        stopCast();
        super.onDestroy();
    }
}
