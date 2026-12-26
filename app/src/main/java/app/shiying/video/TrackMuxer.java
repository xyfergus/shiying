package app.shiying.video;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Interleave the original compressed samples without decoding or re-encoding them. */
final class TrackMuxer {
    private static final int MAX_SAMPLE = 32 * 1024 * 1024;

    static void merge(File picture, File sound, FileDescriptor output, DownloadClient client) throws IOException {
        MediaExtractor video = new MediaExtractor();
        MediaExtractor audio = new MediaExtractor();
        MediaMuxer muxer = null;
        try {
            client.checkCancelled();
            MediaFormat videoFormat = open(video, picture, "video/");
            MediaFormat audioFormat = open(audio, sound, "audio/");
            muxer = new MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            if (videoFormat.containsKey(MediaFormat.KEY_ROTATION)) {
                muxer.setOrientationHint(videoFormat.getInteger(MediaFormat.KEY_ROTATION));
            }
            int videoIndex = muxer.addTrack(videoFormat);
            int audioIndex = muxer.addTrack(audioFormat);
            muxer.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            ByteBuffer buffer = ByteBuffer.allocateDirect(256 * 1024);
            long videoEnd = -1, audioEnd = -1;
            while (video.getSampleTrackIndex() >= 0 || audio.getSampleTrackIndex() >= 0) {
                client.checkCancelled();
                boolean isVideo = audio.getSampleTrackIndex() < 0 || (video.getSampleTrackIndex() >= 0
                        && video.getSampleTime() <= audio.getSampleTime());
                MediaExtractor input = isVideo ? video : audio;
                long size = input.getSampleSize();
                int flags = input.getSampleFlags();
                if (size <= 0 || size > MAX_SAMPLE || (flags & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0) {
                    throw new Problem("无法读取音视频轨道。");
                }
                if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect((int) size);
                buffer.clear();
                int read = input.readSampleData(buffer, 0);
                if (read != size) throw new Problem("音视频轨道不完整。");
                long time = input.getSampleTime();
                int keyFrame = (flags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                info.set(0, read, time, keyFrame);
                muxer.writeSampleData(isVideo ? videoIndex : audioIndex, buffer, info);
                if (isVideo) videoEnd = Math.max(videoEnd, time);
                else audioEnd = Math.max(audioEnd, time);
                input.advance();
            }
            if (videoEnd < 0 || audioEnd < 0 || Math.abs(videoEnd - audioEnd) > 2_000_000L) {
                throw new Problem("音视频轨道时长不匹配。");
            }
            muxer.stop();
        } catch (RuntimeException e) {
            throw new IOException("无法合并音视频轨道", e);
        } finally {
            video.release();
            audio.release();
            if (muxer != null) {
                try { muxer.release(); } catch (RuntimeException ignored) { /* Failed or cancelled before stop. */ }
            }
        }
    }

    private static MediaFormat open(MediaExtractor extractor, File file, String prefix) throws IOException {
        extractor.setDataSource(file.getAbsolutePath());
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            MediaFormat format = extractor.getTrackFormat(i);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) {
                extractor.selectTrack(i);
                return format;
            }
        }
        throw new Problem("缺少可合并的音视频轨道。");
    }

    private TrackMuxer() {}
}
