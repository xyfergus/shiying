import Foundation

enum Failure: String, LocalizedError {
    case invalid = "请先复制 X、抖音或 B 站视频链接"
    case noMP4 = "该 B 站视频暂无可保存的完整 MP4"
    case noPage = "找不到指定的分 P，请重新复制 B 站视频链接"
    case unavailable = "作品暂时不可用，请检查链接或稍后再试"
    case blocked = "这条作品不允许下载"
    case noVideo = "这条作品没有可保存的视频"
    case network = "连接失败，请检查网络后重试"
    case denied = "请在系统设置里允许拾影添加照片"
    case invalidFile = "文件不完整或不支持播放"
    case save = "保存失败，请检查手机存储空间"

    var errorDescription: String? { rawValue }
}

enum Source: Equatable {
    case x(String), short(String), douyin(String), note
    case biliShort(String, Int?), bilibili(String, Int)

    static func parse(_ text: String) -> Source? {
        let pattern = #"(?i)(?:^|[\s\p{Z}（(【\[<「“"'：，。】])(?:https?://)?(?:"#
            + #"(?:(?:www|mobile|m)\.)?(?:x|twitter)\.com/(?:(?:[a-z0-9_]{1,15}|i/web)/)?status(?:es)?/([1-9][0-9]{0,19})"#
            + #"|v\.douyin\.com/([a-z0-9_-]{4,64})"#
            + #"|(?:www\.|m\.)?(?:ies)?douyin\.com/(?:share/)?(video|note|slides)/([1-9][0-9]{0,19})"#
            + #"|(?:www\.)?douyin\.com/[a-z0-9_/-]*\?(?:[^\s&#?]+&){0,32}modal_id=([1-9][0-9]{0,19})"#
            + #"|(?:(?:(?:www|m)\.)?bilibili\.com/video/(BV[a-z0-9]{10}|av[1-9][0-9]{0,18})|b23\.tv/([a-z0-9]{3,64}))"#
            + #"/?(?:\?([^\s#。、，！；：）】」”'"<>),;!\]]*))?"#
            + #")(?=$|[/?&#\s\p{Z}。、，！；：）】」”'"<>),;!\]]|\.(?:\s|$))"#
        let input = String(text.prefix(8192)) as NSString
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let match = regex.firstMatch(in: input as String, range: NSRange(location: 0, length: input.length)) else { return nil }
        func field(_ index: Int) -> String? {
            let range = match.range(at: index)
            return range.location == NSNotFound ? nil : input.substring(with: range)
        }
        if let id = field(1) { return .x(id) }
        if let code = field(2) { return .short(code) }
        if let modal = field(5) { return .douyin(modal) }
        if field(6) != nil || field(7) != nil {
            var page: Int?
            for item in (field(8) ?? "").split(separator: "&") where item.hasPrefix("p=") {
                let digits = String(item.dropFirst(2))
                guard page == nil, digits.range(of: #"^[1-9][0-9]{0,5}$"#, options: .regularExpression) != nil,
                      let number = Int(digits) else { return nil }
                page = number
            }
            if let code = field(7) { return .biliShort(code, page) }
            guard let id = field(6) else { return nil }
            let prefix = id.lowercased().hasPrefix("av") ? "av" : "BV"
            return .bilibili(prefix + String(id.dropFirst(2)), page ?? 1)
        }
        if field(3)?.lowercased() == "video", let id = field(4) { return .douyin(id) }
        return .note
    }

    static func biliRedirect(_ url: URL, page: Int?) throws -> Source {
        guard trustedHTTPS(url), let host = url.host?.lowercased(),
              ["www.bilibili.com", "bilibili.com", "m.bilibili.com"].contains(host),
              url.path.range(of: #"(?i)^/video/(BV[a-z0-9]{10}|av[1-9][0-9]{0,18})/?$"#, options: .regularExpression) != nil,
              case let .bilibili(id, targetPage)? = parse(url.absoluteString) else { throw Failure.unavailable }
        return .bilibili(id, page ?? targetPage)
    }

    static func redirect(_ url: URL) throws -> Source {
        guard trustedHTTPS(url), let host = url.host?.lowercased(),
              ["www.douyin.com", "douyin.com", "m.douyin.com", "www.iesdouyin.com", "iesdouyin.com"].contains(host),
              url.path.range(of: #"^/(share/)?(video|note|slides)/[1-9][0-9]{0,19}/?$"#, options: .regularExpression) != nil,
              let target = parse("https://" + host + url.path) else { throw Failure.unavailable }
        return target
    }

    static func trustedHTTPS(_ url: URL) -> Bool {
        url.scheme?.lowercased() == "https" && url.user == nil && url.password == nil &&
        url.port == nil && url.fragment == nil && url.absoluteString.utf8.count <= 8192
    }

    func accepts(_ url: URL) -> Bool {
        guard Self.trustedHTTPS(url), let host = url.host?.lowercased(), url.path.count > 1 else { return false }
        switch self {
        case .x: return host == "video.twimg.com" && url.pathExtension.lowercased() == "mp4"
        case .bilibili:
            return (host.hasSuffix(".bilivideo.com") || host.hasSuffix(".bilivideo.cn") ||
                    host == "upos-hz-mirrorakam.akamaized.net") &&
                url.pathExtension.lowercased() == "mp4"
        case .douyin:
            if host.hasSuffix(".douyinvod.com") { return url.pathExtension.lowercased() != "m3u8" }
            return ["aweme.snssdk.com", "www.iesdouyin.com", "www.douyin.com"].contains(host) &&
                url.path.range(of: #"^/aweme/v1/play(wm)?/?$"#, options: .regularExpression) != nil && url.query != nil
        default: return false
        }
    }

    typealias Object = [String: Any]

    private func biliData(_ data: Data) throws -> Object {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? Object,
              root["code"] as? Int == 0, let info = root["data"] as? Object else { throw Failure.unavailable }
        return info
    }

    func biliPart(in data: Data) throws -> (bvid: String, cid: Int) {
        let info = try biliData(data)
        guard case let .bilibili(id, page) = self,
              let bvid = info["bvid"] as? String,
              bvid.range(of: #"^BV[a-zA-Z0-9]{10}$"#, options: .regularExpression) != nil,
              id == bvid || id == "av" + String(info["aid"] as? Int ?? 0) else { throw Failure.unavailable }
        guard (info["state"] as? Int ?? 0) == 0, (info["redirect_url"] as? String ?? "").isEmpty,
              let rights = info["rights"] as? Object,
              rights["download"] as? Int == 1,
              !["pay", "ugc_pay", "ugc_pay_preview", "arc_pay", "is_stein_gate"].contains(where: { enabled(rights[$0]) })
        else { throw Failure.blocked }
        guard let pages = info["pages"] as? [Object],
              let part = pages.first(where: { $0["page"] as? Int == page }),
              let cid = part["cid"] as? Int, cid > 0 else { throw Failure.noPage }
        return (bvid, cid)
    }

    func videos(in data: Data) throws -> [[URL]] {
        switch self {
        case .bilibili:
            let info = try biliData(data)
            if enabled(info["is_preview"]) || enabled(info["is_pay_preview"]) || enabled(info["is_drm"]) { throw Failure.blocked }
            #if os(macOS)
            // Command-line media checks only. Never log paths, query strings or share text.
            let segments = info["durl"] as? [Object] ?? []
            let primary = URL(string: segments.first?["url"] as? String ?? "")
            print("Bilibili segments \(segments.count), source \(primary?.scheme ?? "-") \(primary?.host ?? "-"), format \(primary?.pathExtension ?? "-")")
            #endif
            guard let parts = info["durl"] as? [Object], parts.count == 1 else { throw Failure.noMP4 }
            let part = parts[0]
            let links = candidates([part["url"] as? String ?? ""] + (part["backup_url"] as? [String] ?? []))
            guard !links.isEmpty else { throw Failure.noMP4 }
            return [links]
        case .x(let id):
            guard let envelope = try? JSONSerialization.jsonObject(with: data) as? Object,
                  envelope["code"] as? Int == 200, let post = envelope["status"] as? Object,
                  post["type"] as? String == "status", post["id"] as? String == id else { throw Failure.unavailable }
            if (post["author"] as? Object)?["protected"] as? Bool == true { throw Failure.blocked }
            let media = post["media"] as? Object
            let items = media?["videos"] as? [Object] ?? media?["all"] as? [Object] ?? []
            var seen = Set<String>()
            var result = [[URL]]()
            for item in items where item["type"] as? String == "video" {
                if let key = item["id"] as? String, !key.isEmpty, !seen.insert(key).inserted { continue }
                let formats = item["formats"] as? [Object] ?? []
                let sorted = formats.sorted { ($0["bitrate"] as? Int ?? 0) > ($1["bitrate"] as? Int ?? 0) }
                var links = sorted.compactMap { $0["url"] as? String }
                if let primary = item["url"] as? String {
                    if (sorted.first?["bitrate"] as? Int ?? 0) == 0 { links.insert(primary, at: 0) }
                    else { links.append(primary) }
                }
                result.append(candidates(links))
            }
            return result
        case .douyin(let id):
            let html = String(decoding: data, as: UTF8.self)
            guard let start = html.range(of: #"window\s*\.\s*_ROUTER_DATA\s*=\s*(?=\{)"#, options: .regularExpression),
                  let end = html[start.upperBound...].range(of: "</script>", options: .caseInsensitive) else { throw Failure.unavailable }
            let json = html[start.upperBound..<end.lowerBound].trimmingCharacters(in: .whitespacesAndNewlines.union(CharacterSet(charactersIn: ";")))
            guard let root = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? Object,
                  let loaders = root["loaderData"] as? Object else { throw Failure.unavailable }
            for case let page as Object in loaders.values {
                guard let info = page["videoInfoRes"] as? Object, (info["status_code"] as? Int ?? 0) == 0,
                      let items = info["item_list"] as? [Object],
                      let item = items.first(where: { String(describing: $0["aweme_id"] ?? "") == id }) else { continue }
                let status = item["status"] as? Object ?? [:]
                let risk = item["risk_infos"] as? Object ?? [:]
                let video = item["video"] as? Object ?? [:]
                if enabled(status["is_private"]) || enabled(status["is_delete"]) || enabled(item["is_private"]) ||
                    enabled(risk["reflow_unplayable"]) { throw Failure.blocked }
                for fields in [item, status, video, item["video_control"] as? Object ?? [:], item["aweme_control"] as? Object ?? [:]] {
                    if enabled(fields["prevent_download"]) { throw Failure.blocked }
                    for key in ["allow_download", "can_download"] where fields[key] != nil && !enabled(fields[key]) { throw Failure.blocked }
                }
                if let images = item["images"] as? [Any], !images.isEmpty { return [] }
                let links = ["download_addr", "play_addr"].flatMap { (video[$0] as? Object)?["url_list"] as? [String] ?? [] }
                return [candidates(links)]
            }
            throw Failure.unavailable
        default: throw Failure.invalid
        }
    }

    private func enabled(_ value: Any?) -> Bool {
        if let number = value as? NSNumber { return number.boolValue }
        return ["true","1"].contains(value as? String ?? "")
    }

    private func candidates(_ links: [String]) -> [URL] {
        var seen = Set<URL>()
        return Array(links.compactMap { URL(string: $0) }.filter { accepts($0) && seen.insert($0).inserted }.prefix(4))
    }
}
