package app.shiying.video;

import java.io.IOException;

/** A controlled failure with a message suitable for displaying to the user. */
final class Problem extends IOException {
    Problem(String message) {
        super(message);
    }

    static Problem postError(int code) {
        return switch (code) {
            case 401, 403 -> new Problem("无法读取这条帖子，可能需要登录或没有访问权限。");
            case 404, 410 -> new Problem("找不到帖子，请检查链接，或确认帖子仍然公开。");
            case 429 -> new Problem("查询太频繁，请稍后再试。");
            default -> new Problem("暂时无法读取帖子，请稍后重试。");
        };
    }
}
