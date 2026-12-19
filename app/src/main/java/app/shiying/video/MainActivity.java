package app.shiying.video;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MainActivity extends Activity implements SaveService.Listener {
    private final ExecutorService thumbnails = Executors.newSingleThreadExecutor();
    private Future<?> load;
    private int generation;
    private ScrollView scroll;
    private LinearLayout recent;
    private View action;
    private TextView actionText;
    private ImageView actionIcon;
    private TextView bubble;
    private final Runnable hideBubble = () -> bubble.setVisibility(View.GONE);
    private boolean starting;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_main);
        scroll = findViewById(R.id.scroll);
        recent = findViewById(R.id.recent);
        action = findViewById(R.id.action);
        actionText = findViewById(R.id.action_text);
        actionIcon = findViewById(R.id.action_icon);
        bubble = findViewById(R.id.bubble);
        fitWindow();

        findViewById(R.id.help).setOnClickListener(v -> new AlertDialog.Builder(this,
                getResources().getBoolean(R.bool.light_bars) ? AlertDialog.THEME_DEVICE_DEFAULT_LIGHT
                        : AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(R.string.help).setMessage(R.string.help_body)
                .setPositiveButton(R.string.understood, null).show());
        action.setOnClickListener(v -> {
            if (SaveService.busy()) {
                startService(new Intent(this, SaveService.class).setAction(SaveService.CANCEL));
            } else if (!starting) {
                paste();
            }
        });
        if (saved == null) acceptShare(getIntent());
    }

    private void fitWindow() {
        View root = findViewById(android.R.id.content);
        View header = findViewById(R.id.header);
        View content = findViewById(R.id.screen_content);
        float density = getResources().getDisplayMetrics().density;
        content.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            int margin = getResources().getDimensionPixelSize(R.dimen.side)
                    + Math.max(0, (r - l - Math.round(540 * density)) / 2);
            v.setPaddingRelative(margin, 0, margin, 0);
            // Short landscape windows need room for the toolbar and action.
            int height = b - t;
            int target = Math.min(Math.max(height / 2, Math.round(183 * density)),
                    Math.max(0, height - Math.round(64 * density)));
            if (header.getLayoutParams().height != target) {
                header.getLayoutParams().height = target;
                header.requestLayout();
            }
        });
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() |
                        WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
    }

    @Override protected void onStart() {
        super.onStart();
        SaveService.observe(this);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshLibrary();
    }

    @Override protected void onStop() {
        SaveService.detach(this);
        super.onStop();
    }

    @Override protected void onDestroy() {
        generation++;
        bubble.removeCallbacks(hideBubble);
        thumbnails.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptShare(intent);
    }

    private void acceptShare(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction())) return;
        if (SaveService.busy() || starting) {
            toast(R.string.busy_share);
            return;
        }
        PostLink post = PostLink.extract(intent.getCharSequenceExtra(Intent.EXTRA_TEXT));
        setIntent(new Intent(this, MainActivity.class));
        if (post == null) {
            showBubble(getString(R.string.invalid_link), true);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("下载分享的视频？").setMessage(post.url())
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> begin(post)).show();
    }

    private void paste() {
        ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
        PostLink post = PostLink.extract(text);
        if (post == null) {
            showBubble(getString(text == null ? R.string.no_clip : R.string.invalid_link), true);
            return;
        }
        begin(post);
    }

    private void begin(PostLink post) {
        if (starting || SaveService.busy()) return;
        bubble.setVisibility(View.GONE);
        starting = true;
        action.setEnabled(false);
        try {
            startForegroundService(new Intent(this, SaveService.class).putExtra(SaveService.POST, post.url()));
        } catch (RuntimeException e) {
            starting = false;
            action.setEnabled(true);
            showBubble(getString(R.string.unable_to_start), true);
        }
    }

    private void showBubble(String message, boolean error) {
        bubble.removeCallbacks(hideBubble);
        bubble.setBackgroundResource(error ? R.drawable.bg_alert : R.drawable.bg_chip);
        bubble.setTextColor(getColor(error ? R.color.error : R.color.ink));
        bubble.setText(message);
        bubble.setVisibility(View.VISIBLE);
        bubble.postDelayed(hideBubble, error ? 3900 : 2300);
    }

    @Override public void onState(SaveService.State state) {
        starting = false;
        boolean busy = state != null && state.busy();
        action.setEnabled(true);
        action.setBackgroundResource(busy ? R.drawable.bg_cancel : R.drawable.bg_primary);
        int color = getColor(busy ? R.color.ink : R.color.button_text);
        actionIcon.setImageResource(busy ? R.drawable.ic_clear : R.drawable.ic_download);
        actionIcon.setColorFilter(color);
        actionText.setTextColor(color);
        if (busy) {
            String label = state.title + (state.percent >= 0 ? " " + state.percent + "%" : "");
            actionText.setText(getString(R.string.cancel_progress, label));
            return;
        }
        actionText.setText(R.string.paste_save);
        if (state == null) return;
        SaveService.consumeResult();
        boolean error = state.phase == SaveService.Phase.ERROR;
        showBubble(error ? state.detail : state.title, error);
        if (state.phase == SaveService.Phase.SAVED) scroll.scrollTo(0, 0);
        refreshLibrary();
    }

    private void refreshLibrary() {
        int token = ++generation;
        if (load != null) load.cancel(true);
        int thumb = Math.round(96 * getResources().getDisplayMetrics().density);
        load = thumbnails.submit(() -> {
            try {
                List<VideoLibrary.Entry> items = new VideoLibrary(this).recent(thumb);
                runOnUiThread(() -> {
                    if (generation == token) displayItems(items);
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (generation == token) displayItems(null);
                });
            }
        });
    }

    private void displayItems(List<VideoLibrary.Entry> items) {
        recent.removeAllViews();
        boolean empty = items == null || items.isEmpty();
        findViewById(R.id.empty).setVisibility(empty ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.empty)).setText(items == null ? R.string.recent_error : R.string.empty);
        if (empty) return;
        for (VideoLibrary.Entry entry : items) {
            View row = getLayoutInflater().inflate(R.layout.recent_item, recent, false);
            ImageView image = row.findViewById(R.id.thumbnail);
            ((View) image.getParent()).setClipToOutline(true);
            image.setImageBitmap(entry.thumb);
            ((TextView) row.findViewById(R.id.file_name)).setText(entry.name);
            String info = Formatter.formatShortFileSize(this, entry.bytes);
            if (entry.duration > 0) {
                info = DateUtils.formatElapsedTime(Math.max(1, Math.round(entry.duration / 1000.0))) + "  ·  " + info;
            }
            ((TextView) row.findViewById(R.id.file_details)).setText(info);
            row.setOnClickListener(v -> open(entry, false));
            row.findViewById(R.id.share_video).setOnClickListener(v -> open(entry, true));
            recent.addView(row);
        }
    }

    private void open(VideoLibrary.Entry entry, boolean share) {
        Intent intent = share
                ? new Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, entry.uri)
                : new Intent(Intent.ACTION_VIEW).setDataAndType(entry.uri, "video/mp4");
        intent.setClipData(ClipData.newRawUri(entry.name, entry.uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(share ? Intent.createChooser(intent, getString(R.string.share_video)) : intent);
        } catch (RuntimeException e) {
            toast(share ? R.string.share_error : R.string.player_error);
            refreshLibrary();
        }
    }

    private void toast(int text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
