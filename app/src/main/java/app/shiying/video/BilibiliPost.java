package app.shiying.video;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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

    String playUrl(boolean dash) {
        return API + "player/playurl?bvid=" + link.value + "&cid=" + cid
                + "&qn=127&fnver=0" + (dash ? "&fnval=4048&fourk=1"
                : "&fnval=1&platform=html5&high_quality=1");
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

    // An advertised quality in accept_quality isn't necessarily available to this client.
    static List<VideoPost.Video> parse(String progressive, String dash) throws Problem {
        List<VideoPost.Variant> variants = new ArrayList<>();
        addProgressive(variants, playback(progressive));
        addDash(variants, playback(dash).optJSONObject("dash"));
        if (variants.isEmpty()) throw new Problem("这条 B 站视频没有可保存的完整视频或配套音轨。");
        variants.sort(Comparator.comparingInt(VideoPost.Variant::quality).reversed()
                .thenComparing(VideoPost.Variant::separate));
        return Collections.singletonList(new VideoPost.Video(variants));
    }

    private static JSONObject playback(String json) throws Problem {
        if (json == null) return new JSONObject();
        try {
            JSONObject response = new JSONObject(json);
            if (response.optInt("code", -1) != 0) return new JSONObject();
            JSONObject play = response.getJSONObject("data");
            if (flag(play, "is_drm")) throw unavailable();
            if (flag(play, "is_preview") || flag(play, "is_pay_preview")) {
                throw new Problem("这条 B 站视频仅提供试看。");
            }
            return play;
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static boolean flag(JSONObject object, String key) {
        return object.optBoolean(key) || object.optInt(key) != 0;
    }

    private static void addProgressive(List<VideoPost.Variant> variants, JSONObject play) {
        JSONArray files = play.optJSONArray("durl");
        // Multiple entries are consecutive segments, not alternative mirrors.
        if (files == null || files.length() != 1 || files.optJSONObject(0) == null) return;
        List<String> urls = mirrors(files.optJSONObject(0), false);
        if (!urls.isEmpty()) variants.add(new VideoPost.Variant(play.optInt("quality"), urls, Collections.emptyList()));
    }

    private static void addDash(List<VideoPost.Variant> variants, JSONObject dash) {
        if (dash == null) return;
        Set<String> audio = new LinkedHashSet<>();
        for (JSONObject track : tracks(dash.optJSONArray("audio"), false)) {
            audio.addAll(mirrors(track, true));
            if (audio.size() >= 12) break;
        }
        if (audio.isEmpty()) return;
        List<String> audioUrls = new ArrayList<>(audio);
        for (JSONObject track : tracks(dash.optJSONArray("video"), true)) {
            List<String> urls = mirrors(track, true);
            if (!urls.isEmpty()) variants.add(new VideoPost.Variant(track.optInt("id"), urls, audioUrls));
        }
    }

    private static List<JSONObject> tracks(JSONArray items, boolean video) {
        List<JSONObject> result = new ArrayList<>();
        if (items == null) return result;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null || flag(item, "is_drm")
                    || (!item.isNull("drm_kid") && !item.optString("drm_kid").isEmpty())) continue;
            String mime = item.optString("mimeType", item.optString("mime_type"));
            if (!mime.equals(video ? "video/mp4" : "audio/mp4")) continue;
            String codec = item.optString("codecs").toLowerCase(Locale.ROOT);
            if (video) {
                if (item.optInt("id") <= 0 || !(codec.startsWith("avc1") || codec.startsWith("hev1")
                        || codec.startsWith("hvc1") || codec.startsWith("av01"))) continue;
            } else if (!codec.startsWith("mp4a")) continue;
            result.add(item);
        }
        result.sort(Comparator.comparingLong((JSONObject t) -> (long) t.optInt("width") * t.optInt("height"))
                .thenComparingLong(t -> t.optLong("bandwidth")).reversed());
        return result;
    }

    private static List<String> mirrors(JSONObject file, boolean track) {
        Set<String> urls = new LinkedHashSet<>();
        String main = track ? file.optString("baseUrl", file.optString("base_url")) : file.optString("url");
        if (isMediaUrl(main, track)) urls.add(main);
        JSONArray backup = file.optJSONArray("backupUrl");
        if (backup == null) backup = file.optJSONArray("backup_url");
        if (backup != null) {
            for (int i = 0; i < backup.length() && urls.size() < 4; i++) {
                String url = backup.optString(i);
                if (isMediaUrl(url, track)) urls.add(url);
            }
        }
        return new ArrayList<>(urls);
    }

    static boolean isVideoUrl(String address) {
        return isMediaUrl(address, false);
    }

    static boolean isMediaUrl(String address, boolean track) {
        if (address == null || address.length() > 8192) return false;
        try {
            URI uri = URI.create(address);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || !uri.getHost().equalsIgnoreCase(uri.getRawAuthority())
                    || uri.getRawFragment() != null) return false;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return (host.endsWith(".bilivideo.com") || host.endsWith(".bilivideo.cn")
                    || host.equals("upos-hz-mirrorakam.akamaized.net"))
                    && uri.getRawPath().toLowerCase(Locale.ROOT).endsWith(track ? ".m4s" : ".mp4");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static Problem unavailable() {
        return new Problem("无法读取 B 站视频，请确认视频公开且无需登录，或稍后重试。");
    }
}
