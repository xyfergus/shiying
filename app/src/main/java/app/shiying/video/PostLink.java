package app.shiying.video;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Keep only an ID or short code. Never fetch arbitrary clipboard text or tracking parameters. */
final class PostLink {
    enum Kind { X, DOUYIN_SHORT, DOUYIN, NOTE, BILIBILI_SHORT, BILIBILI }

    final Kind kind;
    final String value;
    final int page; // Short links use 0 until the redirect supplies the default part.

    private static final String ID = "([1-9][0-9]{0,19})";
    private static final String DY_HOST = "(?:www\\.|m\\.)?(?:ies)?douyin\\.com/";
    private static final String BILI_PATH = "(?:(?:www|m)\\.)?bilibili\\.com/video/(BV[a-z0-9]{10}|av[1-9][0-9]{0,18})";
    private static final Pattern BILI_REDIRECT = Pattern.compile("(?i)" + BILI_PATH + "/?");
    private static final Pattern PAGE = Pattern.compile("(?:^|&)p=([^&]*)");
    private static final Pattern LINK = Pattern.compile(
            "(?i)(?:^|[\\s\\p{Z}（(【\\[<「“\"'：，。】])(?:https?://)?(?:"
            + "(?:(?:www|mobile|m)\\.)?(?:x|twitter)\\.com/"
            + "(?:(?:[a-z0-9_]{1,15}|i/web)/)?status(?:es)?/" + ID
            + "|v\\.douyin\\.com/([a-z0-9_-]{4,64})"
            + "|" + DY_HOST + "(?:share/)?(video|note|slides)/" + ID
            + "|(?:www\\.)?douyin\\.com/(?:[a-z0-9_/-]*)\\?(?:[^\\s&#?]+&){0,32}modal_id=" + ID
            + "|(?:" + BILI_PATH + "|b23\\.tv/([a-z0-9]{3,64}))/?(?:\\?([^#\\s\\p{Z}。、，！；：）】」”'\"<>),;!\\]]*))?"
            + ")(?=$|[/?&#\\s\\p{Z}。、，！；：）】」”'\"<>),;!\\]]|\\.(?:\\s|$))");

    private PostLink(Kind kind, String value) {
        this(kind, value, 1);
    }

    private PostLink(Kind kind, String value, int page) {
        this.kind = kind;
        this.value = value;
        this.page = page;
    }

    static PostLink bilibili(String id, int page) {
        String prefix = id.regionMatches(true, 0, "BV", 0, 2) ? "BV" : "av";
        return new PostLink(Kind.BILIBILI, prefix + id.substring(2), page);
    }

    private static int pageOf(String query) {
        if (query == null) return 0;
        Matcher part = PAGE.matcher(query);
        if (!part.find()) return 0;
        String number = part.group(1);
        if (!number.matches("[1-9][0-9]{0,5}") || part.find()) return -1;
        return Integer.parseInt(number);
    }

    static PostLink extract(CharSequence text) {
        if (text == null) return null;
        Matcher match = LINK.matcher(text);
        if (!match.find()) return null;
        if (match.group(1) != null) return new PostLink(Kind.X, match.group(1));
        if (match.group(2) != null) return new PostLink(Kind.DOUYIN_SHORT, match.group(2));
        if (match.group(5) != null) return new PostLink(Kind.DOUYIN, match.group(5));
        if (match.group(6) != null || match.group(7) != null) {
            int page = pageOf(match.group(8));
            if (page < 0) return null;
            return match.group(6) != null ? bilibili(match.group(6), Math.max(1, page))
                    : new PostLink(Kind.BILIBILI_SHORT, match.group(7), page);
        }
        Kind type = "video".equalsIgnoreCase(match.group(3)) ? Kind.DOUYIN : Kind.NOTE;
        return new PostLink(type, match.group(4));
    }

    PostLink expandBilibili(String location) throws Problem {
        if (location != null && location.length() <= 8192) {
            try {
                URI uri = URI.create(location);
                if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                        && uri.getHost().equalsIgnoreCase(uri.getRawAuthority()) && uri.getRawFragment() == null) {
                    Matcher match = BILI_REDIRECT.matcher(uri.getHost() + uri.getRawPath());
                    int targetPage = pageOf(uri.getRawQuery());
                    if (match.matches() && targetPage >= 0) {
                        return bilibili(match.group(1), page > 0 ? page : Math.max(1, targetPage));
                    }
                }
            } catch (IllegalArgumentException ignored) {
                // Never request an unrecognized redirect.
            }
        }
        throw new Problem("无法识别 B 站短链接，请复制视频长链接。");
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
            case BILIBILI_SHORT -> "https://b23.tv/" + value + (page > 0 ? "?p=" + page : "");
            case BILIBILI -> "https://www.bilibili.com/video/" + value + (page > 1 ? "?p=" + page : "");
        };
    }

    String fileName(int index) {
        String prefix = switch (kind) {
            case X -> "X_" + value;
            case DOUYIN -> "Douyin_" + value;
            case BILIBILI -> "Bilibili_" + value + "_P" + page;
            default -> throw new IllegalStateException();
        };
        return prefix + "_" + index + ".mp4";
    }
}
