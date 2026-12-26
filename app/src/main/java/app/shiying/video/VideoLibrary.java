package app.shiying.video;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.MediaStore.Video.Media;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.util.Size;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Scoped storage. Each output stays private until writing and validation both succeed. */
final class VideoLibrary {
    static final String FOLDER = Environment.DIRECTORY_MOVIES + "/拾影/";
    private static final Uri COLLECTION = Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    private static final String OUR_FOLDER = Media.RELATIVE_PATH + "=? AND " +
            Media.OWNER_PACKAGE_NAME + "=? AND " + Media.IS_PENDING + "=0";

    private final ContentResolver resolver;
    private final String packageName;
    private final File cache;

    VideoLibrary(Context context) {
        resolver = context.getContentResolver();
        packageName = context.getPackageName();
        cache = context.getCacheDir();
    }

    static final class Entry {
        final Uri uri;
        final String name;
        final long bytes;
        final long duration;
        final long added;
        final Bitmap thumb;

        Entry(Cursor cursor, ContentResolver resolver, int thumbnailSize) {
            uri = ContentUris.withAppendedId(COLLECTION, cursor.getLong(0));
            name = cursor.getString(1);
            bytes = cursor.getLong(2);
            duration = cursor.getLong(3);
            added = cursor.getLong(4) * 1000;
            Bitmap bitmap = null;
            try {
                bitmap = resolver.loadThumbnail(uri, new Size(thumbnailSize, thumbnailSize), null);
            } catch (IOException | RuntimeException ignored) {
                // Some gallery providers don't generate a thumbnail immediately.
            }
            thumb = bitmap;
        }
    }

    List<Entry> recent(int thumbnailSize) {
        String[] projection = {Media._ID, Media.DISPLAY_NAME, Media.SIZE, Media.DURATION, Media.DATE_ADDED};
        List<Entry> entries = new ArrayList<>();
        try (Cursor cursor = resolver.query(COLLECTION, projection, OUR_FOLDER,
                new String[] {FOLDER, packageName}, Media.DATE_ADDED + " DESC, " + Media._ID + " DESC")) {
            while (cursor != null && entries.size() < 6 && cursor.moveToNext()) {
                if (Thread.currentThread().isInterrupted()) break;
                entries.add(new Entry(cursor, resolver, thumbnailSize));
            }
        }
        return entries;
    }

    private boolean exists(String name) {
        try (Cursor cursor = resolver.query(COLLECTION, new String[] {Media._ID},
                OUR_FOLDER + " AND " + Media.DISPLAY_NAME + "=? AND " + Media.SIZE + ">0",
                new String[] {FOLDER, packageName, name}, null)) {
            return cursor != null && cursor.moveToFirst();
        }
    }

    interface Progress {
        void update(String stage, long bytes, long total);
    }

    record SaveResult(boolean downloaded, String dimensions) {}

    SaveResult save(PostLink post, int number, VideoPost.Video video, DownloadClient client,
                    Progress progress) throws IOException {
        String name = post.fileName(number);
        if (exists(name)) return new SaveResult(false, "");
        if (video.variants().isEmpty()) throw new Problem("找到了视频，但没有可以保存的 MP4 版本。");

        ContentValues values = new ContentValues();
        values.put(Media.DISPLAY_NAME, name);
        values.put(Media.MIME_TYPE, "video/mp4");
        values.put(Media.RELATIVE_PATH, FOLDER);
        values.put(Media.IS_PENDING, 1);
        Uri pending = resolver.insert(COLLECTION, values);
        if (pending == null) throw new Problem("无法创建视频文件，请检查手机存储空间。");

        boolean published = false;
        try {
            String dimensions = writeBest(pending, post, video, client, progress);
            client.checkCancelled();
            values.clear();
            values.put(Media.IS_PENDING, 0);
            if (resolver.update(pending, values, null, null) != 1) {
                throw new Problem("无法将文件保存到相册。");
            }
            published = true;
            return new SaveResult(true, dimensions);
        } finally {
            if (!published) {
                try {
                    resolver.delete(pending, null, null);
                } catch (RuntimeException ignored) {
                    // The provider also expires abandoned, unpublished media items.
                }
            }
        }
    }

    private String writeBest(Uri pending, PostLink post, VideoPost.Video video, DownloadClient client,
                             Progress progress) throws IOException {
        File sound = null;
        boolean audioFailed = false;
        IOException failure = new Problem("找到了视频，但没有可以保存的 MP4 版本。");
        try {
            for (VideoPost.Variant variant : video.variants()) {
                client.checkCancelled();
                if (variant.separate()) {
                    if (audioFailed) continue;
                    if (sound == null) {
                        try {
                            sound = fetchTrack(variant.audio(), client, progress, "正在下载音频");
                        } catch (IOException e) {
                            checkFailure(client, e);
                            audioFailed = true;
                            failure = e;
                            continue;
                        }
                    }
                    File picture = null;
                    try {
                        picture = fetchTrack(variant.urls(), client, progress, "正在下载画面");
                        progress.update("正在合并音画", 0, -1);
                        try (var fd = resolver.openFileDescriptor(pending, "rwt")) {
                            if (fd == null) throw new Problem("暂时无法写入相册。");
                            TrackMuxer.merge(picture, sound, fd.getFileDescriptor(), client);
                        }
                        return verify(pending, true);
                    } catch (IOException e) {
                        checkFailure(client, e);
                        failure = e instanceof Problem ? e : new Problem("音画下载或合并失败，请重试。");
                    } finally {
                        if (picture != null) picture.delete();
                    }
                } else {
                    for (String url : variant.urls()) {
                        client.checkCancelled();
                        try {
                            try (OutputStream output = resolver.openOutputStream(pending, "wt")) {
                                if (output == null) throw new Problem("暂时无法写入相册。");
                                client.download(post, url, output, (bytes, total) -> progress.update("", bytes, total));
                            }
                            client.checkCancelled();
                            return verify(pending, false);
                        } catch (IOException e) {
                            checkFailure(client, e);
                            failure = e;
                        }
                    }
                }
            }
            throw failure;
        } finally {
            if (sound != null) sound.delete();
        }
    }

    private File fetchTrack(List<String> urls, DownloadClient client, Progress progress, String stage)
            throws IOException {
        progress.update(stage, 0, -1);
        IOException failure = new Problem("缺少音视频轨道地址。");
        for (String url : urls) {
            client.checkCancelled();
            File file = File.createTempFile("shiying-", ".m4s", cache);
            try (OutputStream output = new FileOutputStream(file)) {
                client.downloadTrack(url, output, (bytes, total) -> progress.update(stage, bytes, total));
                return file;
            } catch (IOException e) {
                file.delete();
                checkFailure(client, e);
                failure = e;
            }
        }
        throw failure;
    }

    private static void checkFailure(DownloadClient client, IOException e) throws IOException {
        client.checkCancelled();
        if (outOfSpace(e)) throw new Problem("手机空间不足，请清理后重试。");
    }

    private String verify(Uri uri, boolean requireAudio) throws IOException {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try (var fd = resolver.openFileDescriptor(uri, "r")) {
            if (fd == null) throw new Problem("无法读取下载的文件。");
            reader.setDataSource(fd.getFileDescriptor());
            String hasVideo = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
            if (requireAudio && !"yes".equals(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))) {
                throw new Problem("合并后没有可播放的音轨。");
            }
            String duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (!"yes".equals(hasVideo) || duration == null || Long.parseLong(duration) <= 0) {
                throw new Problem("文件中没有可播放的视频。");
            }
            String width = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String height = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            return width == null || height == null ? "" : width + "×" + height;
        } catch (RuntimeException e) {
            throw new Problem("无法验证视频完整性，请重试。");
        } finally {
            reader.release();
        }
    }

    private static boolean outOfSpace(IOException error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof ErrnoException errno && errno.errno == OsConstants.ENOSPC) return true;
            if (t.getMessage() != null && t.getMessage().contains("ENOSPC")) return true;
        }
        return false;
    }
}
