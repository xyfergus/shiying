package app.shiying.video;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.List;

public class DouyinPostTest {
    private static final String ID = "7000000000000000001";
    private static final String SHORT = "https://v.douyin.com/Example123A/";
    private static final String PAGE = "https://www.iesdouyin.com/share/video/" + ID + "/";
    private static final String VIDEO = "https://www.douyin.com/video/" + ID;
    private static final String PLAY = "https://aweme.snssdk.com/aweme/v1/playwm/?video_id=test&ratio=720p";
    private static final String CDN = "https://v9-chc.douyinvod.com/stream/folder/video/?a=1&tag=2";
    private static final String STREAM = "\"video\":{\"play_addr\":{\"url_list\":[\"" + PLAY + "\"]}}";

    private static String wrap(String itemList) {
        return "<html><script>window._ROUTER_DATA = {\"loaderData\":{\"video_layout\":null,"
                + "\"video_(id)\\u002Fpage\":{\"videoInfoRes\":{\"status_code\":0,"
                + "\"item_list\":[" + itemList + "]}}},\"errors\":null};</script></html>";
    }

    private static String item(String fields) {
        return "{\"aweme_id\":\"" + ID + "\"," + fields + "}";
    }

    @Test public void extractsShortCodeFromMixedChineseShareText() {
        String text = "4.35 复制打开抖音，看看【示例的作品】文案里… " + SHORT + " OkP:/ 01/03 o@d.nD :5pm";
        PostLink link = PostLink.extract(text);
        assertEquals(PostLink.Kind.DOUYIN_SHORT, link.kind);
        assertEquals(SHORT, link.url());
        assertEquals(SHORT, PostLink.extract("【" + SHORT + "?param=test】").url());
        assertEquals("https://v.douyin.com/Abc_12-34/", PostLink.extract("v.douyin.com/Abc_12-34").url());
        assertEquals(SHORT, PostLink.extract(SHORT + " https://x.com/i/status/20").url());
        assertEquals(PostLink.Kind.X, PostLink.extract("x.com/i/status/20 " + SHORT).kind);
        assertThrows(IllegalStateException.class, () -> link.fileName(1));
    }

    @Test public void directShortAndDesktopUseSameFileName() throws Exception {
        PostLink resolved = PostLink.fromRedirect(PAGE + "?long_share_parameter=ignored");
        assertEquals(VIDEO, resolved.url());
        assertEquals("Douyin_" + ID + "_1.mp4", resolved.fileName(1));
        for (String address : new String[] {VIDEO, PAGE, VIDEO + "?share=ignored",
                "https://www.douyin.com/?modal_id=" + ID,
                "https://www.douyin.com/discover?other=1&modal_id=" + ID + "&extra=test",
                "https://m.douyin.com/share/video/" + ID + "/"}) {
            PostLink link = PostLink.extract(address);
            assertEquals(address, PostLink.Kind.DOUYIN, link.kind);
            assertEquals(address, resolved.fileName(1), link.fileName(1));
        }
        assertNotEquals(resolved.fileName(1), PostLink.extract("x.com/i/status/" + ID).fileName(1));
    }

    @Test public void invalidSharesAndRedirectsAreNeverFetched() {
        for (String value : new String[] {
                "https://v.douyin.com.example/Abcd/",
                "https://example.org/v.douyin.com/Abcd/",
                "https://v.douyin.com@untrusted.example/foo",
                "https://www.douyin.com/video/1abcd",
                "https://www.douyin.com/video/0",
                "https://anything.douyin.com/video/123",
                "https://v.douyin.com/m@il", "https://live.douyin.com/12345",
                "4.35 复制打开抖音，看看【作者的作品】 OkP:/ 01/03 o@d.nD :5pm"
        }) assertNull(value, PostLink.extract(value));

        for (String location : new String[] {
                null, "", "http://www.iesdouyin.com/share/video/123/",
                "https://www.iesdouyin.com.evil.example/share/video/123",
                "https://untrusted@www.douyin.com/video/123",
                "https://www.douyin.com:123/video/123",
                "https://www.douyin.com/user/123", "https://x.com/i/status/20",
                "https://www.douyin.com/video/123/more", "https://example.com/?q=" + PAGE
        }) assertThrows(Problem.class, () -> PostLink.fromRedirect(location));
    }

    @Test public void extractsOnlyTheMatchingWorkAndKeepsWatermarkedAddress() throws Exception {
        String recommended = "{\"aweme_id\":\"111\"," + STREAM.replace(PLAY, CDN) + "}";
        String script = wrap(recommended + "," + item(STREAM)).replace("https://", "https:\\u002F\\u002F");
        List<VideoPost.Video> videos = DouyinPost.parse(ID, script);
        assertEquals(1, videos.size());
        assertEquals(List.of(PLAY), videos.get(0).variants().get(0).urls());
        assertThrows(Problem.class, () -> DouyinPost.parse(ID, wrap(recommended)));
    }

    @Test public void filtersUnsafeMediaAndPrefersDownloadAddress() throws Exception {
        String body = wrap(item("\"video\":{\"download_addr\":{\"url_list\":[\"" + CDN
                + "\"]},\"play_addr\":{\"url_list\":[\"http://example.com/video\",\"" + PLAY
                + "\",\"" + CDN + "\"]}}"));
        assertEquals(List.of(CDN, PLAY), DouyinPost.parse(ID, body).get(0).variants().get(0).urls());
        assertTrue(DouyinPost.isVideoUrl(PLAY));
        assertTrue(DouyinPost.isVideoUrl(CDN));
        for (String address : new String[] {
                null, "https://v9.douyinvod.com.evil.example/movie.mp4",
                "http://v9.douyinvod.com/video", "https://user@v9.douyinvod.com/video",
                "https://127.0.0.1/a.mp4", "https://aweme.snssdk.com/unrelated/path",
                "https://aweme.snssdk.com/aweme/v1/playwm/", "https://v9.douyinvod.com/p.m3u8",
                "https://v9.douyinvod.com:80/video", "file:///tmp/video.mp4", "data:text/plain,hi"
        }) assertFalse(address, DouyinPost.isVideoUrl(address));
    }

    @Test public void respectsExplicitAvailabilityAndSaveFlags() {
        for (String field : new String[] {"\"allow_download\":false", "\"prevent_download\":1",
                "\"video_control\":{\"allow_download\":0}", "\"aweme_control\":{\"can_download\":false}",
                "\"risk_infos\":{\"reflow_unplayable\":1}", "\"status\":{\"is_delete\":true}",
                "\"status\":{\"is_private\":true}"}) {
            assertThrows(Problem.class, () -> DouyinPost.parse(ID, wrap(item(field + "," + STREAM))));
        }
    }

    @Test public void notesAndPhotosAreNotVideos() throws Exception {
        PostLink note = PostLink.fromRedirect("https://www.iesdouyin.com/share/slides/" + ID + "/");
        assertEquals(PostLink.Kind.NOTE, note.kind);
        assertTrue(new DownloadClient().resolve(note).videos().isEmpty());
        assertEquals(PostLink.Kind.NOTE, PostLink.extract("https://www.douyin.com/note/" + ID).kind);
        assertTrue(DouyinPost.parse(ID, wrap(item("\"images\":[{}]," + STREAM))).isEmpty());
    }

    @Test public void missingOrUnexpectedDataDoesNotMasqueradeAsNoVideo() {
        for (String html : new String[] {"", "<html>not a work</html>",
                "window._ROUTER_DATA = {bad", wrap(""), wrap(item("\"video\":{}")),
                wrap(item(STREAM)).replace("\"status_code\":0", "\"status_code\":1")}) {
            assertThrows(Problem.class, () -> DouyinPost.parse(ID, html));
        }
    }
}
