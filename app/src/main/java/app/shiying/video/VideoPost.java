package app.shiying.video;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** FxEmbed v2. Only inspect the requested status, never its thread or quoted post. */
final class VideoPost {
    /** Each variant has mirrors of the same video, optionally paired with a separate audio track. */
    record Variant(int quality, List<String> urls, List<String> audio) {
        boolean separate() { return !audio.isEmpty(); }
    }

    record Video(List<Variant> variants) {
        static Video direct(List<String> urls) {
            return new Video(Collections.singletonList(new Variant(0, urls, Collections.emptyList())));
        }

        static Video fromX(JSONObject video) {
            JSONArray formats = video.optJSONArray("formats");
            List<JSONObject> candidates = new ArrayList<>();
            if (formats != null) {
                for (int i = 0; i < formats.length(); i++) {
                    JSONObject item = formats.optJSONObject(i);
                    if (item != null && isVideoUrl(item.optString("url"))) {
                        candidates.add(item);
                    }
                }
            }
            candidates.sort(Comparator.comparingLong(Video::bitrate)
                    .thenComparingLong(Video::area).reversed());
            Set<String> sorted = new LinkedHashSet<>();
            String primary = video.optString("url");
            // The top-level URL is the provider's preferred MP4 when bitrate is absent.
            if (isVideoUrl(primary) && (candidates.isEmpty() || bitrate(candidates.get(0)) == 0)) {
                sorted.add(primary);
            }
            for (JSONObject candidate : candidates) sorted.add(candidate.optString("url"));
            if (isVideoUrl(primary)) sorted.add(primary);
            return direct(new ArrayList<>(sorted));
        }

        private static long bitrate(JSONObject format) {
            return Math.max(0, format.optLong("bitrate"));
        }

        private static long area(JSONObject format) {
            return (long) format.optInt("width") * format.optInt("height");
        }
    }

    static boolean isVideoUrl(String url) {
        if (url == null || url.length() > 8192) return false;
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && "video.twimg.com".equalsIgnoreCase(uri.getRawAuthority())
                    && uri.getRawPath() != null
                    && uri.getRawPath().toLowerCase(Locale.ROOT).endsWith(".mp4")
                    && uri.getRawFragment() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static List<Video> parse(String id, String json) throws Problem {
        try {
            JSONObject envelope = new JSONObject(json);
            int code = envelope.getInt("code");
            if (code != 200) throw Problem.postError(code);
            JSONObject status = envelope.getJSONObject("status");
            if (!id.equals(status.getString("id")) || !"status".equals(status.getString("type"))) {
                throw new Problem("没有收到对应帖子的内容，请稍后重试。");
            }
            JSONObject author = status.optJSONObject("author");
            if (author != null && author.optBoolean("protected")) throw Problem.postError(403);
            List<Video> videos = new ArrayList<>();
            if (status.isNull("media")) return videos;
            JSONObject media = status.getJSONObject("media");
            JSONArray items = !media.isNull("videos") ? media.getJSONArray("videos")
                    : media.optJSONArray("all");
            Set<String> seen = new HashSet<>();
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject entry = items.getJSONObject(i);
                    if (!"video".equals(entry.getString("type"))) continue;
                    String key = entry.optString("id", "");
                    if (!key.isEmpty() && !"null".equals(key) && !seen.add(key)) continue;
                    videos.add(Video.fromX(entry));
                }
            }
            if (videos.isEmpty() && (!media.isNull("external") || !media.isNull("broadcast"))) {
                throw new Problem("这是外部视频或直播，暂不支持保存。");
            }
            return videos;
        } catch (JSONException e) {
            throw new Problem("解析服务返回了无法识别的内容，请稍后重试。");
        }
    }

    private VideoPost() {}
}
