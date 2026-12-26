package app.shiying.video;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.List;

public class VideoPostTest {
    private static final String CDN = "https://video.twimg.com/";
    private static final String OPEN = "{\"code\":200,\"status\":{\"id\":\"42\",\"type\":\"status\"";
    private static final String ONE = "{\"id\":\"123\",\"type\":\"video\",\"url\":\"" + CDN + "one.mp4\"}";

    private static List<VideoPost.Video> media(String object) throws Problem {
        return VideoPost.parse("42", OPEN + ",\"media\":" + object + "}}");
    }

    @Test public void textPhotoAndGifAreNotVideos() throws Problem {
        assertTrue(VideoPost.parse("42", OPEN + "}}").isEmpty());
        assertTrue(media("null").isEmpty());
        assertTrue(media("{\"all\":[{\"type\":\"photo\"}],\"photos\":[{}]}").isEmpty());
        assertTrue(media("{\"videos\":[{\"type\":\"gif\",\"url\":\"" + CDN + "x.mp4\"}]}").isEmpty());
    }

    @Test public void ignoresOtherStatusesAndQuote() throws Problem {
        String other = "{\"media\":{\"videos\":[" + ONE + "]}}";
        assertTrue(VideoPost.parse("42", OPEN + ",\"quote\":" + other +
                "},\"thread\":[" + other + "]}").isEmpty());
    }

    @Test public void ranksMp4ByBitrateWithOptionalFallback() throws Problem {
        VideoPost.Video v = media("""
                {"videos":[{"type":"video","url":"https://video.twimg.com/tiny.mp4","formats":[
                   {"container":"mp4","bitrate":500,"url":"https://video.twimg.com/tiny.mp4"},
                   {"container":"m3u8","url":"https://video.twimg.com/ts.m3u8"},
                   {"container":"mp4","bitrate":10000,"url":"https://untrusted.example/top.mp4"},
                   {"container":"mp4","bitrate":3200,"url":"https://video.twimg.com/top.mp4?tag=12"},
                   {"container":"mp4","bitrate":1500,"url":"https://video.twimg.com/mid.mp4"}
                ]}]}""").get(0);
        assertEquals(List.of(CDN + "top.mp4?tag=12", CDN + "mid.mp4", CDN + "tiny.mp4"), v.variants().get(0).urls());
    }

    @Test public void allArrayAlsoWorksAndDoesNotDuplicate() throws Problem {
        String mixed = "{\"all\":[{\"type\":\"photo\"}," + ONE + "," + ONE + ","
                + "{\"type\":\"video\",\"url\":\"" + CDN + "two.mp4\"}]}";
        List<VideoPost.Video> videos = media(mixed);
        assertEquals(2, videos.size());
        assertEquals(CDN + "one.mp4", videos.get(0).variants().get(0).urls().get(0));
        assertEquals(CDN + "two.mp4", videos.get(1).variants().get(0).urls().get(0));
        assertEquals(1, media("{\"all\":[" + ONE + "],\"videos\":[" + ONE + "]}").size());
    }

    @Test public void distinguishesMissingMp4FromNoVideo() throws Problem {
        List<VideoPost.Video> item = media("{\"videos\":[{\"type\":\"video\",\"url\":\"" + CDN + "p.m3u8\"}]}");
        assertEquals(1, item.size());
        assertTrue(item.get(0).variants().get(0).urls().isEmpty());
        assertThrows(Problem.class, () -> media("{\"broadcast\":{}}"));
        assertThrows(Problem.class, () -> media("{\"external\":{\"type\":\"video\"}}"));
    }

    @Test public void failsClosedWhenMetadataCannotBeTrusted() {
        for (String json : new String[] {
                "<html>bad gateway</html>", "{}", "{\"code\":404,\"status\":null}",
                "{\"code\":429}", "{\"code\":200,\"status\":null}",
                OPEN + ",\"author\":{\"protected\":true}}}", OPEN + ",\"media\":{\"videos\":false}}}",
                OPEN.replace("42", "43") + "}}"
        }) assertThrows(Problem.class, () -> VideoPost.parse("42", json));
    }

    @Test public void acceptsOnlyHttpsMp4FromXVideoHost() {
        assertTrue(VideoPost.isVideoUrl(CDN + "a/b.mp4?tag=1&v=3"));
        assertFalse(VideoPost.isVideoUrl(null));
        for (String address : new String[] {"http://video.twimg.com/x.mp4", CDN + "playlist.m3u8?f=.mp4",
                "https://video.twimg.com.evil.org/vid.mp4", "https://video.twimg.com@evil.org/v.mp4",
                "https://bad@video.twimg.com/v.mp4", "https://video.twimg.com:9443/v.mp4",
                "https://video.twimg.com:443/a.mp4", "https://video.twimg.com\\@example.com/a.mp4",
                "file:///video.mp4", "https://127.0.0.1/video.mp4", "not a url"}) {
            assertFalse(address, VideoPost.isVideoUrl(address));
        }
    }
}
