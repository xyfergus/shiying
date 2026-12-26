package app.shiying.video;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.text.format.Formatter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs one user-selected post at a time, including while the activity is in the background. */
public final class SaveService extends Service {
    static final String POST = "post";
    static final String CANCEL = "app.shiying.video.CANCEL";
    private static final String CHANNEL = "saves";
    private static final int NOTIFICATION_ID = 1;
    private static final int FLAGS = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;

    enum Phase { BUSY, SAVED, EMPTY, ERROR, CANCELLED }

    static final class State {
        final Phase phase;
        final String title;
        final String detail;
        final int percent;

        State(Phase phase, String title, String detail, int percent) {
            this.phase = phase;
            this.title = title;
            this.detail = detail;
            this.percent = percent;
        }

        boolean busy() {
            return phase == Phase.BUSY;
        }
    }

    interface Listener {
        void onState(State state);
    }

    // The activity subscribes only while visible. All access is on the main thread.
    private static Listener listener;
    private static State latest;

    static void observe(Listener next) {
        listener = next;
        next.onState(latest);
    }

    static void detach(Listener old) {
        if (listener == old) listener = null;
    }

    static boolean busy() {
        return latest != null && latest.busy();
    }

    static void consumeResult() {
        if (!busy()) latest = null;
    }

    private static void publish(State state) {
        latest = state;
        if (listener != null) listener.onState(state);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private DownloadClient job;
    private NotificationManager notifications;

    @Override public void onCreate() {
        super.onCreate();
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(
                new NotificationChannel(CHANNEL, "保存视频", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || CANCEL.equals(intent.getAction())) {
            if (job != null) {
                job.cancel();
                publish(new State(Phase.BUSY, "正在取消…", "已保存的视频会保留", -1));
            } else stopSelf();
            return START_NOT_STICKY;
        }
        if (job != null) return START_NOT_STICKY;
        PostLink post = PostLink.extract(intent.getStringExtra(POST));
        if (post == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String checking = switch (post.kind) {
            case X -> "正在检测 X 帖子…";
            case BILIBILI, BILIBILI_SHORT -> "正在检测 B 站视频…";
            default -> "正在检测抖音作品…";
        };
        State initial = new State(Phase.BUSY, checking, "查找可保存的视频", -1);
        try {
            startForeground(NOTIFICATION_ID, notification(initial));
        } catch (RuntimeException e) {
            publish(new State(Phase.ERROR, "无法开始下载", "请在应用打开时重试。", -1));
            stopSelf();
            return START_NOT_STICKY;
        }
        DownloadClient client = new DownloadClient();
        job = client;
        publish(initial);
        worker.execute(() -> {
            State result = runJob(client, post);
            main.post(() -> {
                if (job != client) return;
                job = null;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                publish(result);
            });
        });
        return START_NOT_STICKY;
    }

    private State runJob(DownloadClient client, PostLink link) {
        int saved = 0;
        int existing = 0;
        try {
            DownloadClient.Resolved resolved = client.resolve(link);
            PostLink post = resolved.post();
            List<VideoPost.Video> videos = resolved.videos();
            if (videos.isEmpty()) {
                if (post.kind != PostLink.Kind.X) {
                    return new State(Phase.EMPTY, "这是一条抖音图文作品", "暂不支持保存图集或动态照片。", -1);
                }
                return new State(Phase.EMPTY, "这条帖子没有视频", "只检测原帖直接附带的视频。", -1);
            }
            VideoLibrary library = new VideoLibrary(this);
            String failure = null;
            String dimensions = "";
            for (int i = 0; i < videos.size(); i++) {
                client.checkCancelled();
                String label = videos.size() == 1 ? "正在保存视频" :
                        "正在保存视频 " + (i + 1) + " / " + videos.size();
                update(client, new State(Phase.BUSY, label, "准备下载…", -1));
                long[] last = {0L};
                try {
                    VideoLibrary.SaveResult result = library.save(post, i + 1, videos.get(i), client, (stage, bytes, total) -> {
                        long now = SystemClock.elapsedRealtime();
                        if (bytes != 0 && now - last[0] < 350 && bytes != total) return;
                        last[0] = now;
                        int percent = total > 0 ? (int) Math.min(99, bytes * 100.0 / total) : -1;
                        String count = Formatter.formatShortFileSize(this, bytes);
                        if (total > 0) count += " / " + Formatter.formatShortFileSize(this, total);
                        update(client, new State(Phase.BUSY, stage.isEmpty() ? label : stage, count, percent));
                    });
                    if (result.downloaded()) {
                        saved++;
                        dimensions = result.dimensions();
                    } else existing++;
                } catch (IOException e) {
                    client.checkCancelled();
                    failure = message(e, link);
                }
            }
            if (failure != null) {
                String title = saved + existing == 0 ? "保存失败" :
                        "已保存 " + (saved + existing) + " / " + videos.size() + " 个视频";
                return new State(Phase.ERROR, title, failure, -1);
            }
            String title = saved == 0 ? "视频已在相册中" :
                    saved == 1 ? "视频已保存到相册" : "已保存 " + saved + " 个视频";
            if (post.kind == PostLink.Kind.BILIBILI && !dimensions.isEmpty()) title += " · " + dimensions;
            String detail = existing > 0 ? "已跳过 " + existing + " 个重复视频" : "打开「拾影」相册即可查看";
            return new State(Phase.SAVED, title, detail, 100);
        } catch (IOException | RuntimeException e) {
            if (client.isCancelled()) {
                return new State(Phase.CANCELLED, "已取消", saved == 0 ? "未完成的文件已清理" :
                        "已保存的 " + saved + " 个视频会保留", -1);
            }
            return new State(Phase.ERROR, "未能保存视频", message(e, link), -1);
        }
    }

    private static String message(Exception e, PostLink link) {
        if (e instanceof Problem) return e.getMessage();
        if (e instanceof IOException) {
            return switch (link.kind) {
                case X -> "连接失败，请检查网络是否能访问解析服务和 X 视频。";
                case BILIBILI, BILIBILI_SHORT -> "无法连接 B 站，请检查网络后重试。";
                default -> "无法连接抖音分享页或视频服务器，请检查网络后重试。";
            };
        }
        return "无法写入相册，请检查手机存储空间后重试。";
    }

    private void update(DownloadClient client, State state) {
        main.post(() -> {
            if (job != client || client.isCancelled()) return;
            publish(state);
            // No notification permission prompt. Android 13+ shows progress in-app.
            if (Build.VERSION.SDK_INT < 33 && notifications.areNotificationsEnabled()) {
                notifications.notify(NOTIFICATION_ID, notification(state));
            }
        });
    }

    private Notification notification(State state) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), FLAGS);
        PendingIntent cancel = PendingIntent.getService(this, 1,
                new Intent(this, SaveService.class).setAction(CANCEL), FLAGS);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(state.title).setContentText(state.detail)
                .setProgress(100, Math.max(0, state.percent), state.percent < 0)
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "取消", cancel).build()).build();
    }

    @Override public void onTimeout(int startId, int foregroundServiceType) {
        if (job != null) job.cancel();
        stopSelf();
    }

    @Override public void onDestroy() {
        if (job != null) {
            job.cancel();
            job = null;
            publish(new State(Phase.CANCELLED, "下载中断", "请重新检测链接。", -1));
        }
        worker.shutdownNow();
        super.onDestroy();
    }
}
