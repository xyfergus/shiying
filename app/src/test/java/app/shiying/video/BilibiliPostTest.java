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
        assertTrue(part.playUrl(false).contains("bvid=BV17x411w7KC&cid=32049596637&qn=127&"));
        assertTrue(part.playUrl(true).contains("fnval=4048&fourk=1"));
        assertFalse(part.playUrl(true).contains("platform=html5"));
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
        assertEquals(List.of(FILE, backup), BilibiliPost.parse(play, null).get(0).variants().get(0).urls());
        String overseas = "https://upos-hz-mirrorakam.akamaized.net/upgcxcode/main.mp4?foo=1";
        assertEquals(List.of(overseas, backup), BilibiliPost.parse(play.replace(FILE, overseas), null).get(0).variants().get(0).urls());
        for (String json : new String[] {play.replace("durl", "dash"), play.replace(file, file + "," + file),
                play.replace(".mp4", ".m4s"), play.replace("\"durl\"", "\"is_preview\":true,\"durl\""),
                play.replace("\"durl\"", "\"is_drm\":1,\"durl\"")}) {
            assertThrows(Problem.class, () -> BilibiliPost.parse(json, null));
        }
    }

    private static final String MP4 = """
            {"code":0,"data":{"quality":64,"accept_quality":[127,120,80,64],
            "durl":[{"url":"https://a.bilivideo.com/one.mp4"}]}}
            """;
    private static final String DASH = """
            {"code":0,"data":{"quality":127,"dash":{"video":[
              {"id":32,"mimeType":"video/mp4","codecs":"avc1.56","baseUrl":"https://a.bilivideo.com/low.m4s"},
              {"id":120,"mimeType":"video/mp4","codecs":"hev1","baseUrl":"https://wrong.example/file.m4s"},
              {"id":80,"mime_type":"video/mp4","codecs":"avc1","base_url":"https://a.bilivideo.com/high.m4s",
               "backup_url":["https://b.bilivideo.cn/backup.m4s","https://a.bilivideo.com/high.m4s"]}],
            "audio":[
              {"mime_type":"audio/mp4","codecs":"mp4a.40.2","bandwidth":64000,"base_url":"https://a.bilivideo.com/a.m4s"},
              {"mimeType":"audio/mp4","codecs":"mp4a.40.2","bandwidth":192000,"baseUrl":"https://a.bilivideo.com/b.m4s"}]}}}
            """;

    @Test public void ranksRealStreamsAndPairsBestAudioWithMirrors() throws Problem {
        var choices = BilibiliPost.parse(MP4, DASH).get(0).variants();
        assertEquals(3, choices.size());
        assertEquals(80, choices.get(0).quality());
        assertEquals(List.of("https://a.bilivideo.com/high.m4s", "https://b.bilivideo.cn/backup.m4s"),
                choices.get(0).urls());
        assertEquals(List.of("https://a.bilivideo.com/b.m4s", "https://a.bilivideo.com/a.m4s"), choices.get(0).audio());
        assertFalse(choices.get(1).separate());
        assertEquals(32, choices.get(2).quality());
        assertEquals(80, BilibiliPost.parse(null, DASH).get(0).variants().get(0).quality());
        assertEquals(64, BilibiliPost.parse(MP4, "bad").get(0).variants().get(0).quality());
    }

    @Test public void prefersProgressiveOnTieAndNeverSavesUnpairedVideo() throws Problem {
        for (int id : new int[]{80, 120}) {
            var choices = BilibiliPost.parse(MP4.replace(":64", ":" + id), DASH).get(0).variants();
            assertFalse(choices.get(0).separate());
        }
        for (String bad : new String[]{DASH.replace("mp4a", "flac"), DASH.replace("video/mp4", "video/webm"),
                DASH.replace(".m4s", ".mp4"), DASH.replace("https:", "http:")}) {
            assertThrows(Problem.class, () -> BilibiliPost.parse(null, bad));
            assertEquals(1, BilibiliPost.parse(MP4, bad).get(0).variants().size());
        }
        for (String flag : new String[]{"is_drm", "is_preview", "is_pay_preview"}) {
            String denied = DASH.replace("\"dash\"", "\"" + flag + "\":true,\"dash\"");
            assertThrows(Problem.class, () -> BilibiliPost.parse(MP4, denied));
        }
    }

    @Test public void requiresCompleteRangeAndSeparatesSources() throws Problem {
        assertEquals(100, DownloadClient.rangeTotal("bytes 0-99/100", -1, 0, -1));
        long chunk = DownloadClient.TRACK_CHUNK;
        String first = "bytes 0-" + (chunk - 1) + "/" + (chunk + 100);
        String second = "bytes " + chunk + "-" + (chunk + 99) + "/" + (chunk + 100);
        assertEquals(chunk + 100, DownloadClient.rangeTotal(first, chunk, 0, -1));
        assertEquals(chunk + 100, DownloadClient.rangeTotal(second, 100, chunk, chunk + 100));
        assertThrows(Problem.class, () -> DownloadClient.rangeTotal(second, 100, chunk, chunk + 110));
        assertThrows(Problem.class, () -> DownloadClient.rangeTotal(first, chunk, chunk, chunk + 100));
        for (String value : new String[]{"bytes 1-99/100", "bytes 0-49/100", "bytes 0-99/*", null}) {
            assertThrows(Problem.class, () -> DownloadClient.rangeTotal(value, 100, 0, -1));
        }
        assertThrows(Problem.class, () -> DownloadClient.rangeTotal("bytes 0-99/100", 90, 0, -1));
        assertFalse(BilibiliPost.isMediaUrl(FILE, true));
        assertFalse(BilibiliPost.isVideoUrl("https://a.bilivideo.com/v.m4s"));
        assertFalse(BilibiliPost.isMediaUrl("https://other.akamaized.net/v.m4s", true));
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
