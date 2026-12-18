package app.shiying.video;

import static org.junit.Assert.*;

import org.junit.Test;

public class PostLinkTest {
    private static String xId(String text) {
        PostLink link = PostLink.extract(text);
        assertNotNull(link);
        assertEquals(PostLink.Kind.X, link.kind);
        return link.value;
    }

    @Test public void canonicalAndTrackingLinks() {
        assertEquals("1753312508062966130", xId(
                "https://x.com/ramblingsloa/status/1753312508062966130?s=46&t=private"));
        assertEquals("20", xId("HTTPS://MOBILE.TWITTER.COM/jack/status/20"));
        assertEquals("91", xId("https://www.x.com/X/statuses/91#foo"));
        assertEquals("127", xId("x.com/user_name/status/127/video/1"));
    }

    @Test public void modernAndLegacyShareVariants() {
        assertEquals("98", xId("分享一下： https://x.com/i/status/98?s=20"));
        assertEquals("353", xId("【https://twitter.com/i/web/status/353】"));
        assertEquals("46", xId("http://mobile.x.com/status/46/"));
        assertEquals("12345", xId("link\nhttps://x.com/L/status/12345/photo/1"));
    }

    @Test public void rejectsLookalikeHostsAndArbitraryUrls() {
        for (String input : new String[] {
                "https://example.com/?u=https://x.com/u/status/2",
                "https://badx.com/r/status/21", "javascript:x.com/u/status/123",
                "https://x.com.something.org/u/status/123",
                "https://x.com@somewhere/u/status/12", "https://unknown.x.com/u/status/3",
                "https://x.com:8000/u/status/12", "https://other.org/x.com/u/status/12",
                "https://x.com/u", "https://t.co/a001", "https://x.com/a/status/123foo",
                "http://x.com/u/status/0", "x.com/u/status/999999999999999999999", "20", null
        }) assertNull(input, PostLink.extract(input));
    }

    @Test public void neverForwardAnythingExceptDigits() {
        PostLink link = PostLink.extract("https://x.com/a/status/20?ref=1");
        assertEquals("https://x.com/i/status/20", link.url());
        assertEquals("X_20_1.mp4", link.fileName(1));
        assertNull(PostLink.extract("2/../../x"));
        assertNull(PostLink.extract("0"));
        assertNull(PostLink.extract(null));
    }
}
