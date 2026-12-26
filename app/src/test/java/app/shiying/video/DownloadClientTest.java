package app.shiying.video;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import javax.net.ssl.SSLHandshakeException;

public class DownloadClientTest {
    private final DownloadClient client = new DownloadClient();
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final byte[] sample = "....ftypisom........moov....mdat....".getBytes(StandardCharsets.US_ASCII);
    private final DownloadClient.Progress idle = (bytes, total) -> {};

    @Test public void checksBeforeNetworkAccess() {
        PostLink x = PostLink.extract("https://x.com/i/status/20");
        PostLink douyin = PostLink.extract("https://www.douyin.com/video/72");
        assertThrows(Problem.class, () -> client.resolve(PostLink.extract("not-an-id")));
        assertThrows(Problem.class, () -> client.download(x, "https://other.com/test.mp4", out, idle));
        assertThrows(Problem.class, () -> client.download(douyin, "https://video.twimg.com/a.mp4", out, idle));
        assertThrows(Problem.class, () -> client.download(x, "https://v1.douyinvod.com/test", out, idle));
    }

    @Test public void retriesOneTransientFailureOnlyBeforeCancellation() {
        SSLHandshakeException closed = new SSLHandshakeException("peer closed");
        closed.initCause(new EOFException());
        SSLHandshakeException badCert = new SSLHandshakeException("not trusted");
        badCert.initCause(new CertificateException());
        assertTrue(client.canRetry(0, closed));
        assertTrue(client.canRetry(0, new SocketTimeoutException()));
        assertFalse(client.canRetry(0, badCert));
        assertFalse(client.canRetry(0, Problem.postError(403)));
        assertFalse(client.canRetry(1, closed));
        client.cancel();
        assertFalse(client.canRetry(0, closed));
    }

    @Test public void reportsProgressAndCopiesWithoutChanges() throws IOException {
        long[] current = {0};
        long received = client.copyMp4(new ByteArrayInputStream(sample), sample.length, out, (bytes, total) -> {
            assertEquals(sample.length, total);
            assertTrue(bytes >= current[0]);
            current[0] = bytes;
        });
        assertEquals(sample.length, received);
        assertEquals(received, current[0]);
        assertArrayEquals(sample, out.toByteArray());
    }

    @Test public void supportsChunkedTransfers() throws IOException {
        assertEquals(sample.length, client.copyMp4(new ByteArrayInputStream(sample), -1, out, idle));
    }

    @Test public void joinsConsecutiveRangesWithoutRequiringAnotherHeader() throws IOException {
        int split = sample.length - 3;
        assertEquals(split, client.copyPart(new ByteArrayInputStream(sample, 0, split), out, idle,
                0, split, sample.length));
        assertEquals(sample.length, client.copyPart(new ByteArrayInputStream(sample, split, 3), out, idle,
                split, sample.length, sample.length));
        assertArrayEquals(sample, out.toByteArray());
        assertThrows(Problem.class, () -> client.copyPart(new ByteArrayInputStream(sample, split, 2), out,
                idle, split, sample.length, sample.length));
    }

    @Test public void rejectsHtmlAndTruncatedDownloads() {
        byte[] html = "<html>login</html>".getBytes(StandardCharsets.UTF_8);
        assertThrows(Problem.class, () -> client.copyMp4(new ByteArrayInputStream(html), -1, out, idle));
        assertEquals(0, out.size());
        assertThrows(Problem.class, () -> client.copyMp4(new ByteArrayInputStream(sample), 100, out, idle));
        assertThrows(IOException.class, () -> client.copyMp4(new ByteArrayInputStream(new byte[5]), 5, out, idle));
    }

    @Test public void cancelsDuringTransfer() {
        assertThrows(InterruptedIOException.class, () ->
                client.copyMp4(new ByteArrayInputStream(sample), -1, out, (done, size) -> client.cancel()));
        assertTrue(out.size() < sample.length);
        assertTrue(client.isCancelled());
    }
}
