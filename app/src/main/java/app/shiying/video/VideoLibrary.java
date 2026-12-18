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

    VideoLibrary(Context context) {
        resolver = context.getContentResolver();
        packageName = context.getPackageName();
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

    /** Returns false if this exact item was already saved by this application. */
    boolean save(PostLink post, int number, VideoPost.Video video, DownloadClient client,
                 DownloadClient.Progress progress) throws IOException {
        String name = post.fileName(number);
        if (exists(name)) return false;
        if (video.urls.isEmpty()) throw new Problem("找到了视频，但没有可以保存的 MP4 版本。");

        ContentValues values = new ContentValues();
        values.put(Media.DISPLAY_NAME, name);
        values.put(Media.MIME_TYPE, "video/mp4");
        values.put(Media.RELATIVE_PATH, FOLDER);
        values.put(Media.IS_PENDING, 1);
        Uri pending = resolver.insert(COLLECTION, values);
        if (pending == null) throw new Problem("无法创建视频文件，请检查手机存储空间。");

        boolean published = false;
        try {
            for (int i = 0; i < video.urls.size(); i++) {
                client.checkCancelled();
                try {
                    // Truncate the pending file before falling back to another bitrate.
                    try (OutputStream output = resolver.openOutputStream(pending, "wt")) {
                        if (output == null) throw new Problem("暂时无法写入相册。");
                        client.download(post, video.urls.get(i), output, progress);
                    }
                    client.checkCancelled();
                    verify(pending);
                    break;
                } catch (IOException e) {
                    if (outOfSpace(e)) throw new Problem("手机空间不足，请清理后重试。");
                    if (client.isCancelled() || i == video.urls.size() - 1) throw e;
                }
            }
            client.checkCancelled();
            values.clear();
            values.put(Media.IS_PENDING, 0);
            if (resolver.update(pending, values, null, null) != 1) {
                throw new Problem("无法将文件保存到相册。");
            }
            published = true;
            return true;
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

    private void verify(Uri uri) throws IOException {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try (var fd = resolver.openFileDescriptor(uri, "r")) {
            if (fd == null) throw new Problem("无法读取下载的文件。");
            reader.setDataSource(fd.getFileDescriptor());
            String hasVideo = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
            String duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (!"yes".equals(hasVideo) || duration == null || Long.parseLong(duration) <= 0) {
                throw new Problem("文件中没有可播放的视频。");
            }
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
