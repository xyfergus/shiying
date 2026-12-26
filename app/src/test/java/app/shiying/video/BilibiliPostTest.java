package app.shiying.video;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;

public class BilibiliPostTest {
    private static final String URL = "https://www.bilibili.com/video/BV17x411w7KC";
    private static final String VIEW = """
            {"code":0,"data":{"bvid":"BV17x411w7KC","aid":170001,"rights":{"download":1},
             "pages":[{"page":2,"cid":32049596637},{"page":1,"cid":101}]}}
            """;
    private static final String FILE = "https://upos.example.bilivideo.com/test.mp4?foo=1&bar=2";

    @Test public void extractsOnlyIdAndPartAndPreservesFirstPlatform() {
        PostLink post = PostLink.extract("【示例】 https://m.bilibili.com/video/bv17x411w7KC/?ref=abc&p=2&x=1。");
        assertEquals(URL + "?p=2", post.url());
        assertEquals(2, PostLink.extract(post.url()).page);
        assertEquals("Bilibili_BV17x411w7KC_P2_1.mp4", post.fileName(1));
        assertEquals("https://api.bilibili.com/x/web-interface/view?bvid=BV17x411w7KC",
                BilibiliPost.viewUrl(post));
        assertEquals(PostLink.Kind.X, PostLink.extract("x.com/status/42 " + URL).kind);
        assertEquals(PostLink.Kind.BILIBILI, PostLink.extract(URL + " x.com/status/42").kind);
        for (String text : new String[] { "b23.tv.example.org/abc1234", "bilibili.com.evil/video/av42",
                "other.com/?next=" + URL, "bilibili.com/video/av0", URL + "x", URL + "?p=2&p=1",
                URL + "?p=0", URL + "?p=-1", URL + "?p=99999999999999999999999" }) {
            assertNull(text, PostLink.extract(text));
        }
    }

    @Test public void shortCodeExpandsOnlyToDirectVideoAndKeepsPage() throws Problem {
        PostLink link = PostLink.extract("【示例】 https://b23.tv/AbCd123?share=1");
        assertEquals("https://b23.tv/AbCd123", link.url());
        assertEquals(URL + "?p=2", link.expandBilibili(URL + "/?p=2&ref=abc").url());
        PostLink explicit = PostLink.extract(link.url() + "?p=1");
        assertEquals(1, PostLink.extract(explicit.url()).expandBilibili(URL + "?p=2").page);
        for (String target : new String[] {null, "https://x.com/i/status/42", "https://b23.tv/AbCd123",
                "https://bilibili.com@other.org/video/av42", "http://www.bilibili.com/video/av42",
                "https://www.bilibili.com:8080/video/av42", URL + "/extra", URL + "?p=x"}) {
            assertThrows(Problem.class, () -> link.expandBilibili(target));
        }
    }

    @Test public void selectsByPageAndDeduplicatesAvAndBv() throws Problem {
        PostLink av = PostLink.extract("bilibili.com/video/AV170001?p=2");
        assertEquals("https://api.bilibili.com/x/web-interface/view?aid=170001", BilibiliPost.viewUrl(av));
        BilibiliPost part = BilibiliPost.select(av, VIEW);
        assertTrue(part.playUrl().contains("bvid=BV17x411w7KC&cid=32049596637&"));
        assertEquals(PostLink.extract(URL + "?p=2").fileName(1), part.link().fileName(1));
        assertEquals("101", BilibiliPost.select(PostLink.extract(URL), VIEW).cid());
        for (String bad : new String[] {"bilibili.com/video/av42", URL + "?p=3", URL.replace("KC", "Kc")}) {
            assertThrows(Problem.class, () -> BilibiliPost.select(PostLink.extract(bad), VIEW));
        }
    }

    @Test public void rejectsRestrictedAndMalformedMetadata() {
        for (String json : new String[] {"{}", "<html>", VIEW.replace("\"code\":0", "\"code\":-404"),
                VIEW.replace("\"download\":1", "\"download\":0"), VIEW.replace("rights", "missing"),
                VIEW.replace("\"download\":1", "\"download\":1,\"ugc_pay\":1"),
                VIEW.replace("101", "\"12&foo=2\"")}) {
            assertThrows(Problem.class, () -> BilibiliPost.select(PostLink.extract(URL), json));
        }
    }

    @Test public void keepsOnlyCompleteMp4AndTrustedBackups() throws Problem {
        String backup = "https://b.bilivideo.cn/b.mp4";
        String file = "{\"url\":\"" + FILE + "\",\"backup_url\":[\"" + FILE + "\",\"" + backup + "\"]}";
        String play = "{\"code\":0,\"data\":{\"durl\":[" + file + "]}}";
        assertEquals(List.of(FILE, backup), BilibiliPost.parse(play).get(0).urls);
        String overseas = "https://upos-hz-mirrorakam.akamaized.net/upgcxcode/main.mp4?foo=1";
        assertEquals(List.of(overseas, backup), BilibiliPost.parse(play.replace(FILE, overseas)).get(0).urls);
        for (String json : new String[] {play.replace("durl", "dash"), play.replace(file, file + "," + file),
                play.replace(".mp4", ".m4s"), play.replace("\"durl\"", "\"is_preview\":true,\"durl\""),
                play.replace("\"durl\"", "\"is_drm\":1,\"durl\"")}) {
            assertThrows(Problem.class, () -> BilibiliPost.parse(json));
        }
    }

    @Test public void rejectsOtherHostsBeforeConnecting() {
        DownloadClient client = new DownloadClient();
        for (String address : new String[] { "https://video.twimg.com/a.mp4", "https://bilivideo.com.evil/a.mp4",
                "https://a.bilivideo.com@evil.example/a.mp4", "https://a.bilivideo.com:8443/a.mp4",
                "http://a.bilivideo.com/b.mp4", "https://a.bilivideo.com/b.m3u8",
                "https://other.akamaized.net/a.mp4", "https://upos-hz-mirrorakam.akamaized.net.evil/a.mp4" }) {
            assertFalse(BilibiliPost.isVideoUrl(address));
            assertThrows(Problem.class, () -> client.download(PostLink.extract(URL), address,
                    new ByteArrayOutputStream(), (bytes, total) -> {}));
        }
    }
}
