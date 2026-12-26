package app.shiying.video;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;

/** One instance per user-initiated save. Each redirect is checked before connecting. */
final class DownloadClient {
    interface Progress {
        void update(long bytes, long total);
    }

    private static final int MAX_METADATA = 4 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 4;
    private static final String SHARE_ORIGIN = "https://www.iesdouyin.com/";
    private volatile boolean cancelled;
    private volatile HttpsURLConnection active;

    void cancel() {
        cancelled = true;
        HttpsURLConnection connection = active;
        if (connection != null) {
            // A disconnect can block on a socket. Keep the UI responsive.
            new Thread(connection::disconnect, "cancel-transfer").start();
        }
    }

    boolean isCancelled() {
        return cancelled;
    }

    void checkCancelled() throws InterruptedIOException {
        if (cancelled || Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("已取消");
        }
    }

    enum Request { X_INFO, SHARE, BILI_INFO, X_FILE, DOUYIN_FILE, BILI_FILE }

    private HttpsURLConnection connect(String address, Request request) throws IOException {
        for (int attempt = 0; ; attempt++) {
            checkCancelled();
            HttpsURLConnection connection = (HttpsURLConnection) URI.create(address).toURL().openConnection();
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(30_000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "Shiying/1.3 (Android; Mobile)");
            if (request == Request.BILI_INFO || request == Request.BILI_FILE) {
                connection.setRequestProperty("Referer", "https://www.bilibili.com/");
            }
            switch (request) {
                case SHARE -> connection.setRequestProperty("Accept", "text/html");
                case X_INFO, BILI_INFO -> connection.setRequestProperty("Accept", "application/json");
                case X_FILE, DOUYIN_FILE, BILI_FILE -> {
                    connection.setRequestProperty("Accept-Encoding", "identity");
                    if (request == Request.DOUYIN_FILE) connection.setRequestProperty("Referer", SHARE_ORIGIN);
                }
            }
            active = connection;
            try {
                checkCancelled();
                // Only retry transient connection failures before a response body is written.
                connection.getResponseCode();
                return connection;
            } catch (IOException e) {
                active = null;
                connection.disconnect();
                if (!canRetry(attempt, e)) throw e;
            }
        }
    }

    boolean canRetry(int attempt, IOException failure) {
        if (attempt != 0 || cancelled || Thread.currentThread().isInterrupted()) return false;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof SocketException
                    || cause instanceof EOFException) return true;
        }
        return false;
    }

    private static boolean redirect(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private PostLink expand(PostLink link) throws IOException {
        boolean bili = link.kind == PostLink.Kind.BILIBILI_SHORT;
        if (!bili && link.kind != PostLink.Kind.DOUYIN_SHORT) return link;
        String address = bili ? "https://b23.tv/" + link.value : link.url();
        HttpsURLConnection connection = connect(address, Request.SHARE);
        try {
            checkCancelled();
            if (!redirect(connection.getResponseCode())) {
                if (bili) throw new Problem("B 站短链接已失效，请重新分享或复制视频长链接。");
                throw new Problem("抖音短链接已失效或无法打开，请重新复制作品链接。");
            }
            String location = connection.getHeaderField("Location");
            return bili ? link.expandBilibili(location) : PostLink.fromRedirect(location);
        } finally {
            active = null;
            connection.disconnect();
        }
    }

    record Resolved(PostLink post, List<VideoPost.Video> videos) {}

    Resolved resolve(PostLink link) throws IOException {
        if (link == null) throw new Problem("请粘贴完整的作品链接。");
        PostLink post = expand(link);
        if (post.kind == PostLink.Kind.NOTE) return new Resolved(post, Collections.emptyList());
        if (post.kind == PostLink.Kind.BILIBILI) {
            String view = metadata(BilibiliPost.viewUrl(post), Request.BILI_INFO);
            BilibiliPost part = BilibiliPost.select(post, view);
            String play = metadata(part.playUrl(), Request.BILI_INFO);
            return new Resolved(part.link(), BilibiliPost.parse(play));
        }
        boolean x = post.kind == PostLink.Kind.X;
        String address = x ? "https://api.fxtwitter.com/2/status/" + post.value
                : SHARE_ORIGIN + "share/video/" + post.value + "/";
        String text = metadata(address, x ? Request.X_INFO : Request.SHARE);
        return new Resolved(post, x ? VideoPost.parse(post.value, text) : DouyinPost.parse(post.value, text));
    }

    private String metadata(String address, Request request) throws IOException {
        HttpsURLConnection connection = connect(address, request);
        try {
            checkCancelled();
            int code = connection.getResponseCode();
            if (code != 200) {
                if (request == Request.BILI_INFO) throw BilibiliPost.unavailable();
                throw request == Request.X_INFO ? Problem.postError(code) : DouyinPost.unavailable();
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = input.read(buf)) != -1) {
                    checkCancelled();
                    if (data.size() + n > MAX_METADATA) throw new Problem("作品信息过大，无法读取。");
                    data.write(buf, 0, n);
                }
                return data.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            active = null;
            connection.disconnect();
        }
    }

    long download(PostLink post, String address, OutputStream output, Progress progress) throws IOException {
        Request request = switch (post.kind) {
            case DOUYIN -> Request.DOUYIN_FILE;
            case BILIBILI -> Request.BILI_FILE;
            case X -> Request.X_FILE;
            default -> throw new Problem("无法识别视频来源。");
        };
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            boolean accepted = switch (request) {
                case DOUYIN_FILE -> DouyinPost.isVideoUrl(address);
                case BILI_FILE -> BilibiliPost.isVideoUrl(address);
                default -> VideoPost.isVideoUrl(address);
            };
            if (!accepted) throw new Problem("没有可用的 MP4 地址。");
            HttpsURLConnection connection = connect(address, request);
            try {
                checkCancelled();
                int code = connection.getResponseCode();
                if (request != Request.X_FILE && redirect(code)) {
                    address = connection.getHeaderField("Location");
                    continue;
                }
                if (code != 200) throw new Problem("视频地址暂不可用，请重新检测。");
                try (InputStream input = connection.getInputStream()) {
                    return copyMp4(input, connection.getContentLengthLong(), output, progress);
                }
            } finally {
                active = null;
                connection.disconnect();
            }
        }
        throw new Problem("视频链接跳转次数过多，请稍后重试。");
    }

    long copyMp4(InputStream input, long expected, OutputStream output, Progress progress)
            throws IOException {
        checkCancelled();
        byte[] header = new byte[12];
        new DataInputStream(input).readFully(header);
        if (header[4] != 'f' || header[5] != 't' || header[6] != 'y' || header[7] != 'p') {
            throw new Problem("收到的内容不是 MP4 视频。");
        }
        output.write(header);
        long count = header.length;
        progress.update(count, expected);
        byte[] buffer = new byte[64 * 1024];
        int size;
        while ((size = input.read(buffer)) != -1) {
            checkCancelled();
            output.write(buffer, 0, size);
            count += size;
            progress.update(count, expected);
        }
        checkCancelled();
        if (count <= header.length || (expected > 0 && count != expected)) {
            throw new Problem("视频下载不完整，请重试。");
        }
        output.flush();
        return count;
    }
}
