package app.shiying.video;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Keep only an ID or short code. Never fetch arbitrary clipboard text or tracking parameters. */
final class PostLink {
    enum Kind { X, DOUYIN_SHORT, DOUYIN, NOTE }

    final Kind kind;
    final String value;

    private static final String ID = "([1-9][0-9]{0,19})";
    private static final String DY_HOST = "(?:www\\.|m\\.)?(?:ies)?douyin\\.com/";
    private static final Pattern LINK = Pattern.compile(
            "(?i)(?:^|[\\s\\p{Z}（(【\\[<「“\"'：，。】])(?:https?://)?(?:"
            + "(?:(?:www|mobile|m)\\.)?(?:x|twitter)\\.com/"
            + "(?:(?:[a-z0-9_]{1,15}|i/web)/)?status(?:es)?/" + ID
            + "|v\\.douyin\\.com/([a-z0-9_-]{4,64})"
            + "|" + DY_HOST + "(?:share/)?(video|note|slides)/" + ID
            + "|(?:www\\.)?douyin\\.com/(?:[a-z0-9_/-]*)\\?(?:[^\\s&#?]+&){0,32}modal_id=" + ID
            + ")(?=$|[/?&#\\s\\p{Z}。、，！；：）】」”'\"<>),;!\\]]|\\.(?:\\s|$))");

    private PostLink(Kind kind, String value) {
        this.kind = kind;
        this.value = value;
    }

    static PostLink extract(CharSequence text) {
        if (text == null) return null;
        Matcher match = LINK.matcher(text);
        if (!match.find()) return null;
        if (match.group(1) != null) return new PostLink(Kind.X, match.group(1));
        if (match.group(2) != null) return new PostLink(Kind.DOUYIN_SHORT, match.group(2));
        if (match.group(5) != null) return new PostLink(Kind.DOUYIN, match.group(5));
        Kind type = "video".equalsIgnoreCase(match.group(3)) ? Kind.DOUYIN : Kind.NOTE;
        return new PostLink(type, match.group(4));
    }

    static PostLink fromRedirect(String location) throws Problem {
        if (location != null && location.length() <= 8192) {
            try {
                URI uri = URI.create(location);
                if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                        && uri.getHost().equalsIgnoreCase(uri.getRawAuthority())) {
                    // Only accept a direct Douyin work page. Ignore all redirect parameters.
                    Matcher match = LINK.matcher("https://" + uri.getHost() +
                            uri.getRawPath().replaceFirst("/$", ""));
                    if (match.matches() && match.group(4) != null) {
                        return new PostLink("video".equalsIgnoreCase(match.group(3))
                                ? Kind.DOUYIN : Kind.NOTE, match.group(4));
                    }
                }
            } catch (IllegalArgumentException ignored) {
                // An invalid redirect is treated exactly like an unrecognized share link.
            }
        }
        throw new Problem("无法识别这条抖音短链接，请重新复制作品链接。");
    }

    String url() {
        return switch (kind) {
            case X -> "https://x.com/i/status/" + value;
            case DOUYIN_SHORT -> "https://v.douyin.com/" + value + "/";
            case DOUYIN -> "https://www.douyin.com/video/" + value;
            case NOTE -> "https://www.douyin.com/note/" + value;
        };
    }

    String fileName(int index) {
        if (kind != Kind.X && kind != Kind.DOUYIN) throw new IllegalStateException();
        return (kind == Kind.X ? "X_" : "Douyin_") + value + "_" + index + ".mp4";
    }
}
