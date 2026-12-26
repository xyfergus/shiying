package app.shiying.video;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** A public, downloadable part identified by its canonical BV number and content ID. */
record BilibiliPost(PostLink link, String cid) {
    private static final String API = "https://api.bilibili.com/x/";

    static String viewUrl(PostLink link) {
        String key = link.value.startsWith("BV") ? "bvid=" + link.value : "aid=" + link.value.substring(2);
        return API + "web-interface/view?" + key;
    }

    String playUrl() {
        return API + "player/playurl?bvid=" + link.value + "&cid=" + cid
                + "&qn=64&fnval=1&fnver=0&platform=html5&high_quality=1";
    }

    private static JSONObject data(String json) throws JSONException, Problem {
        JSONObject result = new JSONObject(json);
        if (result.getInt("code") != 0) throw unavailable();
        return result.getJSONObject("data");
    }

    static BilibiliPost select(PostLink requested, String json) throws Problem {
        try {
            JSONObject view = data(json);
            String bv = view.getString("bvid");
            if (!bv.matches("BV[a-zA-Z0-9]{10}") || !(bv.equals(requested.value)
                    || requested.value.equals("av" + view.getString("aid")))) throw unavailable();
            JSONObject rights = view.getJSONObject("rights");
            if (view.optInt("state") != 0 || (!view.isNull("redirect_url") && !view.optString("redirect_url").isEmpty())
                    || rights.optInt("download") != 1 || rights.optInt("pay") != 0
                    || rights.optInt("ugc_pay") != 0 || rights.optInt("arc_pay") != 0
                    || rights.optInt("ugc_pay_preview") != 0 || rights.optInt("is_stein_gate") != 0) {
                throw new Problem("这条 B 站视频受限或不支持下载。");
            }
            JSONArray pages = view.getJSONArray("pages");
            for (int i = 0; i < pages.length(); i++) {
                JSONObject part = pages.getJSONObject(i);
                if (part.getInt("page") != requested.page) continue;
                String cid = part.getString("cid");
                if (!cid.matches("[1-9][0-9]{0,18}")) throw unavailable();
                return new BilibiliPost(PostLink.bilibili(bv, requested.page), cid);
            }
            throw new Problem("找不到指定的分 P，请重新复制 B 站视频链接。");
        } catch (JSONException e) {
            throw unavailable();
        }
    }

    static List<VideoPost.Video> parse(String json) throws Problem {
        try {
            JSONObject play = data(json);
            if (play.optBoolean("is_drm") || play.optInt("is_drm") != 0) throw unavailable();
            if (play.optBoolean("is_preview") || play.optInt("is_preview") != 0
                    || play.optBoolean("is_pay_preview") || play.optInt("is_pay_preview") != 0) {
                throw new Problem("这条 B 站视频仅提供试看。");
            }
            // Multiple entries are consecutive segments. Never save just the first one.
            JSONArray files = play.optJSONArray("durl");
            if (files == null || files.length() != 1) {
                throw new Problem("暂不支持分段或音画分离的 B 站视频。");
            }
            JSONObject file = files.getJSONObject(0);
            Set<String> urls = new LinkedHashSet<>();
            String main = file.optString("url");
            if (isVideoUrl(main)) urls.add(main);
            JSONArray backup = file.optJSONArray("backup_url");
            if (backup != null) {
                for (int i = 0; i < backup.length() && urls.size() < 4; i++) {
                    String url = backup.optString(i);
                    if (isVideoUrl(url)) urls.add(url);
                }
            }
            if (urls.isEmpty()) throw new Problem("这条 B 站视频没有可用的 MP4 地址。");
            return Collections.singletonList(new VideoPost.Video(new ArrayList<>(urls)));
        } catch (JSONException e) {
            throw unavailable();
        }
    }

    static boolean isVideoUrl(String address) {
        if (address == null || address.length() > 8192) return false;
        try {
            URI uri = URI.create(address);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || !uri.getHost().equalsIgnoreCase(uri.getRawAuthority())
                    || uri.getRawFragment() != null) return false;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return (host.endsWith(".bilivideo.com") || host.endsWith(".bilivideo.cn")
                    || host.equals("upos-hz-mirrorakam.akamaized.net"))
                    && uri.getRawPath().toLowerCase(Locale.ROOT).endsWith(".mp4");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static Problem unavailable() {
        return new Problem("无法读取 B 站视频，请确认视频公开且无需登录，或稍后重试。");
    }
}
