import Foundation
@main struct Checks {
    static func checkBilibili() throws {
        let bv = Source.bilibili("BV17x411w7KC", 2)
        precondition(Source.parse("【示例】 https://b23.tv/Abcd123?share=1") == .biliShort("Abcd123", nil))
        precondition(Source.parse("b23.tv/Abcd123?p=2") == .biliShort("Abcd123", 2))
        precondition(Source.parse("https://m.bilibili.com/video/av170001/") == .bilibili("av170001", 1))
        precondition(Source.parse("bilibili.com/video/BV17x411w7KC/?share=1&p=2&ref=2。 https://x.com/i/status/1") == bv)
        precondition(Source.parse("https://b23.tv.example.com/Abcd123") == nil)
        precondition(Source.parse("bilibili.com/video/av42?p=2&p=1") == nil)
        precondition(Source.parse("bilibili.com/video/av42?p=0") == nil)
        let target = try Source.biliRedirect(URL(string: "https://www.bilibili.com/video/BV17x411w7KC?p=2")!, page: nil)
        precondition(target == bv)
        for address in ["http://bilibili.com/video/av42", "https://example.com/video/av42",
                        "https://www.bilibili.com/other?next=/video/av42", "https://bilibili.com@evil.test/video/av42"] {
            do { _ = try Source.biliRedirect(URL(string: address)!, page: nil); fatalError("bad redirect") }
            catch Failure.unavailable {}
        }

        let view = #"{"code":0,"data":{"bvid":"BV17x411w7KC","aid":170001,"rights":{"download":1},"pages":[{"page":2,"cid":202},{"page":1,"cid":101}]}}"#
        let part = try bv.biliPart(in: Data(view.utf8))
        let first = try Source.bilibili("av170001", 1).biliPart(in: Data(view.utf8))
        precondition(part.bvid == first.bvid && part.cid == 202 && first.cid == 101)
        do { _ = try Source.bilibili("av42", 1).biliPart(in: Data(view.utf8)); fatalError("wrong video") }
        catch Failure.unavailable {}
        do { _ = try Source.bilibili("av170001", 3).biliPart(in: Data(view.utf8)); fatalError("wrong page") }
        catch Failure.noPage {}
        for field in [#""download":0"#, #""download":1,"pay":1"#] {
            let restricted = view.replacingOccurrences(of: #""download":1"#, with: field)
            do { _ = try bv.biliPart(in: Data(restricted.utf8)); fatalError("restricted video") }
            catch Failure.blocked {}
        }
        let play = #"{"code":0,"data":{"durl":[{"url":"https://a.bilivideo.com/main.mp4?x=1","backup_url":["http://a.bilivideo.com/unsafe.mp4","https://a.bilivideo.com.evil.test/a.mp4","https://b.bilivideo.cn/b.mp4"]}]}}"#
        let files = try bv.videos(in: Data(play.utf8))
        precondition(files.count == 1 && files[0].map(\.lastPathComponent) == ["main.mp4", "b.mp4"])
        precondition(bv.accepts(URL(string: "https://upos-hz-mirrorakam.akamaized.net/upgcxcode/main.mp4")!))
        precondition(!bv.accepts(URL(string: "https://other.akamaized.net/main.mp4")!))
        let preview = play.replacingOccurrences(of: #""durl""#, with: #""is_preview":true,"durl""#)
        do { _ = try bv.videos(in: Data(preview.utf8)); fatalError("preview") } catch Failure.blocked {}
        for response in [#"{"code":0,"data":{"dash":{}}}"#,
                         #"{"code":0,"data":{"durl":[{"url":"https://a.bilivideo.com/main.mp4"},{}]}}"#,
                         #"{"code":0,"data":{"durl":[{"url":"https://a.bilivideo.com/main.m4s"}]}}"#] {
            do { _ = try bv.videos(in: Data(response.utf8)); fatalError("partial media") } catch Failure.noMP4 {}
        }
    }

    static func main() async throws {
        try checkBilibili()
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
