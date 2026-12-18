package app.shiying.video;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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
    private EditText link;
    private View clear;
    private View action;
    private View status;
    private View hero;
    private TextView actionText;
    private ImageView actionIcon;
    private TextView title;
    private TextView detail;
    private ProgressBar progress;
    private boolean changing;
    private boolean starting;
    private boolean retry;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_main);
        scroll = findViewById(R.id.scroll);
        recent = findViewById(R.id.recent);
        link = findViewById(R.id.link);
        clear = findViewById(R.id.clear);
        action = findViewById(R.id.action);
        actionText = findViewById(R.id.action_text);
        actionIcon = findViewById(R.id.action_icon);
        status = findViewById(R.id.status);
        hero = findViewById(R.id.hero);
        title = findViewById(R.id.status_title);
        detail = findViewById(R.id.status_detail);
        progress = findViewById(R.id.progress);
        fitWindow();

        findViewById(R.id.help).setOnClickListener(v -> new AlertDialog.Builder(this,
                getResources().getBoolean(R.bool.light_bars) ? AlertDialog.THEME_DEVICE_DEFAULT_LIGHT
                        : AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(R.string.help).setMessage(R.string.help_body)
                .setPositiveButton(R.string.understood, null).show());
        clear.setOnClickListener(v -> {
            setInput("");
            SaveService.clearResult();
            hideKeyboard();
        });
        action.setOnClickListener(v -> {
            if (SaveService.busy()) {
                startService(new Intent(this, SaveService.class).setAction(SaveService.CANCEL));
            } else if (!starting) {
                if (link.getText().toString().trim().isEmpty()) paste();
                else begin(link.getText());
            }
        });
        link.setOnEditorActionListener((v, id, event) -> {
            if (id != EditorInfo.IME_ACTION_GO) return false;
            begin(link.getText());
            return true;
        });
        // Restore text ourselves so rotation never triggers the paste shortcut.
        link.setSaveEnabled(false);
        link.addTextChangedListener(new TextWatcher() {
            private boolean insertedBlock;

            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                insertedBlock = count >= 8;
            }

            @Override public void afterTextChanged(Editable s) {
                if (changing || starting || SaveService.busy()) return;
                SaveService.clearResult();
                // The system paste menu and input-method clipboard both insert a block.
                // Do not start a request while the user is typing a post ID digit by digit.
                if (insertedBlock && PostLink.extract(s) != null) {
                    String pasted = s.toString();
                    link.post(() -> {
                        if (hasWindowFocus() && pasted.contentEquals(link.getText())) begin(pasted);
                    });
                }
            }
        });
        if (saved != null) setInput(saved.getString("text", ""));
        else acceptShare(getIntent());
    }

    private void fitWindow() {
        int maxWidth = Math.round(540 * getResources().getDisplayMetrics().density);
        View content = findViewById(R.id.content);
        scroll.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            int margin = getResources().getDimensionPixelSize(R.dimen.side)
                    + Math.max(0, (r - l - v.getPaddingLeft() - v.getPaddingRight() - maxWidth) / 2);
            content.setPaddingRelative(margin, content.getPaddingTop(), margin, content.getPaddingBottom());
        });
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            scroll.setOnApplyWindowInsetsListener((v, insets) -> {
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
        thumbnails.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("text", link.getText().toString());
        super.onSaveInstanceState(out);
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
        SaveService.clearResult();
        setInput(post == null ? "" : post.url());
        if (post == null) toast(R.string.invalid_link);
        scroll.post(() -> scroll.scrollTo(0, 0));
        // An external intent must never start a network request on its own.
        setIntent(new Intent(this, MainActivity.class));
    }

    private void setInput(String text) {
        changing = true;
        link.setText(text);
        changing = false;
        updateAction();
    }

    private void paste() {
        ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
        if (text == null || text.length() == 0) {
            showInputError(R.string.no_clip);
            return;
        }
        begin(text);
    }

    private void begin(CharSequence text) {
        if (starting || SaveService.busy()) return;
        PostLink post = PostLink.extract(text);
        hideKeyboard();
        if (post == null) {
            showInputError(R.string.invalid_link);
            return;
        }
        SaveService.clearResult();
        setInput(post.url());
        starting = true;
        updateAction();
        try {
            startForegroundService(new Intent(this, SaveService.class).putExtra(SaveService.POST, post.url()));
        } catch (RuntimeException e) {
            starting = false;
            showInputError(R.string.unable_to_start);
        }
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(link.getWindowToken(), 0);
        link.clearFocus();
        scroll.requestFocus();
    }

    private void showInputError(int message) {
        SaveService.clearResult();
        int heading = message == R.string.unable_to_start ? R.string.start_error : R.string.no_link;
        onState(new SaveService.State(SaveService.Phase.ERROR, getString(heading),
                getString(message), -1));
    }

    @Override public void onState(SaveService.State state) {
        starting = false;
        retry = state != null && state.phase == SaveService.Phase.ERROR
                && PostLink.extract(link.getText()) != null;
        if (state != null && (state.phase == SaveService.Phase.SAVED || state.phase == SaveService.Phase.EMPTY)) {
            setInput("");
        }
        updateAction();
        boolean firstStatus = status.getVisibility() != View.VISIBLE;
        status.setVisibility(state == null ? View.GONE : View.VISIBLE);
        int target = getResources().getDimensionPixelSize(
                state == null ? R.dimen.hero_height : R.dimen.result_hero_height);
        ViewGroup.LayoutParams params = hero.getLayoutParams();
        if (params.height != target) {
            params.height = target;
            hero.setLayoutParams(params);
        }
        if (state == null) return;
        boolean error = state.phase == SaveService.Phase.ERROR;
        status.setBackgroundResource(error ? R.drawable.bg_alert : R.drawable.bg_chip);
        title.setTextColor(getColor(error ? R.color.error : R.color.accent));
        title.setText(state.title);
        detail.setText(state.detail);
        progress.setVisibility(state.busy() ? View.VISIBLE : View.GONE);
        progress.setIndeterminate(state.percent < 0);
        if (state.percent >= 0) progress.setProgress(state.percent, true);
        if (firstStatus || !state.busy()) {
            // Keep feedback visible in landscape, with large text and on short screens.
            status.post(() -> {
                if (!status.isShown()) return;
                Rect bounds = new Rect();
                status.getDrawingRect(bounds);
                status.requestRectangleOnScreen(bounds, false);
            });
        }
        if (!state.busy() && hasWindowFocus()) refreshLibrary();
    }

    private void updateAction() {
        boolean busy = SaveService.busy();
        boolean empty = link.getText().toString().trim().isEmpty();
        boolean enabled = !busy && !starting;
        link.setEnabled(enabled);
        clear.setVisibility(enabled && !empty ? View.VISIBLE : View.GONE);
        action.setEnabled(!starting);
        action.setBackgroundResource(busy ? R.drawable.bg_cancel : R.drawable.bg_primary);
        int color = getColor(busy ? R.color.ink : R.color.button_text);
        actionIcon.setImageResource(busy ? R.drawable.ic_clear : empty ? R.drawable.ic_paste : R.drawable.ic_download);
        actionIcon.setColorFilter(color);
        actionText.setTextColor(color);
        actionText.setText(busy ? R.string.cancel : empty ? R.string.paste_save :
                retry ? R.string.retry : R.string.save);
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
