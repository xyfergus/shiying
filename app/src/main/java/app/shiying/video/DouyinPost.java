package app.shiying.video;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read the public mobile share page as data. No scripts, credentials or signing logic. */
final class DouyinPost {
    private static final Pattern ROUTER = Pattern.compile(
            "\\bwindow\\s*\\.\\s*_ROUTER_DATA\\s*=\\s*(?=\\{)");
    private static final Pattern PLAY_PATH = Pattern.compile("/aweme/v1/play(?:wm)?/?");
    private static final Pattern CDN = Pattern.compile("[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.douyinvod\\.com");

    static boolean isVideoUrl(String address) {
        if (address == null || address.length() > 8192) return false;
        try {
            URI uri = URI.create(address);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || !uri.getHost().equalsIgnoreCase(uri.getRawAuthority())
                    || uri.getRawFragment() != null || uri.getRawPath().length() < 2) return false;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (CDN.matcher(host).matches()) {
                return !uri.getRawPath().toLowerCase(Locale.ROOT).endsWith(".m3u8");
            }
            return ("aweme.snssdk.com".equals(host) || "www.iesdouyin.com".equals(host)
                    || "www.douyin.com".equals(host))
                    && PLAY_PATH.matcher(uri.getRawPath()).matches()
                    && uri.getRawQuery() != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static List<VideoPost.Video> parse(String id, String html) throws Problem {
        Matcher marker = ROUTER.matcher(html);
        if (!marker.find()) throw unavailable();
        try {
            Object data = new JSONTokener(html.substring(marker.end())).nextValue();
            if (!(data instanceof JSONObject root)) throw unavailable();
            JSONObject loaders = root.getJSONObject("loaderData");
            for (Iterator<String> keys = loaders.keys(); keys.hasNext();) {
                JSONObject page = loaders.optJSONObject(keys.next());
                if (page == null || page.isNull("videoInfoRes")) continue;
                JSONObject info = page.getJSONObject("videoInfoRes");
                if (info.optInt("status_code", 0) != 0) throw unavailable();
                JSONArray items = info.getJSONArray("item_list");
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.getJSONObject(i);
                    // Never pick a recommendation, even if it has the only playable URL.
                    if (!id.equals(item.optString("aweme_id"))) continue;
                    return parseItem(item);
                }
            }
            throw unavailable();
        } catch (JSONException e) {
            throw unavailable();
        }
    }

    private static List<VideoPost.Video> parseItem(JSONObject item) throws Problem {
        JSONObject status = item.optJSONObject("status");
        JSONObject risk = item.optJSONObject("risk_infos");
        if (flag(status, "is_private") || flag(status, "is_delete")
                || flag(risk, "reflow_unplayable") || flag(item, "is_private")) {
            throw unavailable();
        }
        JSONObject video = item.optJSONObject("video");
        if (disallowsSave(item) || disallowsSave(video) || disallowsSave(status)
                || disallowsSave(item.optJSONObject("video_control"))
                || disallowsSave(item.optJSONObject("aweme_control"))) {
            throw new Problem("这条抖音作品不允许下载。");
        }
        JSONArray images = item.optJSONArray("images");
        if (images != null && images.length() > 0) return Collections.emptyList();
        if (video == null) throw unavailable();

        // Keep the exact addresses (including playwm and CDN query strings) supplied by Douyin.
        Set<String> urls = new LinkedHashSet<>();
        addAddresses(urls, video.optJSONObject("download_addr"));
        addAddresses(urls, video.optJSONObject("play_addr"));
        if (urls.isEmpty()) throw new Problem("这条抖音作品没有可用的 MP4 地址。");
        return Collections.singletonList(VideoPost.Video.direct(new ArrayList<>(urls)));
    }

    private static void addAddresses(Set<String> urls, JSONObject address) {
        if (address == null) return;
        JSONArray list = address.optJSONArray("url_list");
        if (list == null) return;
        for (int i = 0; i < list.length() && urls.size() < 4; i++) {
            String url = list.optString(i);
            if (isVideoUrl(url)) urls.add(url);
        }
    }

    private static boolean flag(JSONObject object, String field) {
        return object != null && (object.optBoolean(field) || object.optInt(field) == 1);
    }

    private static boolean disallowsSave(JSONObject object) {
        if (object == null) return false;
        return flag(object, "prevent_download")
                || (!object.isNull("allow_download") && !flag(object, "allow_download"))
                || (!object.isNull("can_download") && !flag(object, "can_download"));
    }

    static Problem unavailable() {
        return new Problem("无法读取抖音作品，请确认作品仍然公开，或稍后再试。");
    }

    private DouyinPost() {}
}
