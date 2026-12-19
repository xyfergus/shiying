import Foundation
@main struct Checks {
    static func main() async throws {
        precondition(Source.parse("4.35 复制打开抖音，看看【示例】 https://v.douyin.com/Example123A/ abc") == .short("Example123A"))
        precondition(Source.parse("https://www.douyin.com/video/42?share=1") == .douyin("42"))
        precondition(Source.parse("https://mobile.twitter.com/i/web/status/42/video/1") == .x("42"))
        precondition(Source.parse("https://x.com.evil.example/i/status/42") == nil)
        let dy = Source.douyin("42")
        let html = #"<script>window._ROUTER_DATA = {"loaderData":{"video_(id)/page":{"videoInfoRes":{"item_list":[{"aweme_id":"42","video":{"play_addr":{"url_list":["https://aweme.snssdk.com/aweme/v1/playwm/?video_id=test"]}}}]}}}};</script>"#
        let urls = try dy.videos(in: Data(html.utf8))
        precondition(urls.first?.first?.path.contains("playwm") == true)
        let denied = html.replacingOccurrences(of: #""aweme_id""#, with: #""allow_download":false,"aweme_id""#)
        do { _ = try dy.videos(in: Data(denied.utf8)); fatalError("restricted video") } catch Failure.blocked {}
        let response = #"{"code":200,"status":{"id":"42","type":"status","media":{"videos":[{"type":"video","formats":[{"url":"https://video.twimg.com/s.mp4","bitrate":20},{"url":"https://video.twimg.com/h.mp4","bitrate":50},{"url":"https://example.org/a.mp4","bitrate":999}]}]}}}"#
        let choices = try Source.x("42").videos(in: Data(response.utf8))
        precondition(choices[0].map(\.lastPathComponent) == ["h.mp4","s.mp4"])
        print("Offline parser checks passed")
        for text in CommandLine.arguments.dropFirst() {
            do {
                let client = Downloader()
                let (source, prefix, list) = try await client.resolve(text)
                guard let url = list.first?.first else { throw Failure.noVideo }
                let file = try await client.download(url, source: source)
                defer { try? FileManager.default.removeItem(at: file) }
                let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
                print("Verified video \(prefix), \(size) bytes")
            } catch {
                print("Live check failed: \(error.localizedDescription)")
                exit(1)
            }
        }
    }
}
