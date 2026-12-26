import Foundation
import AVFoundation

final class Downloader: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private lazy var session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.urlCache = nil
        config.timeoutIntervalForRequest = 25
        return URLSession(configuration: config, delegate: self, delegateQueue: nil)
    }()

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }

    private func request(_ url: URL, source: Source) -> URLRequest {
        var req = URLRequest(url: url)
        req.setValue("Shiying/1.3 (iOS; Mobile)", forHTTPHeaderField: "User-Agent")
        if case .bilibili = source { req.setValue("https://www.bilibili.com/", forHTTPHeaderField: "Referer") }
        return req
    }

    private func expand(_ address: String, source: Source) async throws -> URL {
        guard let url = URL(string: address) else { throw Failure.invalid }
        let (_, response) = try await session.bytes(for: request(url, source: source))
        guard let http = response as? HTTPURLResponse, [301, 302, 303, 307, 308].contains(http.statusCode),
              let raw = http.value(forHTTPHeaderField: "Location"), let redirect = URL(string: raw) else { throw Failure.unavailable }
        return redirect
    }

    func resolve(_ text: String) async throws -> (Source, String, [[URL]]) {
        guard var source = Source.parse(text) else { throw Failure.invalid }
        switch source {
        case .short(let code):
            let redirect = try await expand("https://v.douyin.com/\(code)/", source: source)
            source = try Source.redirect(redirect)
        case .biliShort(let code, let page):
            let redirect = try await expand("https://b23.tv/\(code)", source: source)
            source = try Source.biliRedirect(redirect, page: page)
        default: break
        }
        let address: String, prefix: String
        switch source {
        case .bilibili(let id, let page):
            let query = id.hasPrefix("av") ? "aid=" + String(id.dropFirst(2)) : "bvid=" + id
            let view = try await metadata("https://api.bilibili.com/x/web-interface/view?" + query, source: source)
            let part = try source.biliPart(in: view)
            address = "https://api.bilibili.com/x/player/playurl?bvid=\(part.bvid)&cid=\(part.cid)&qn=64&fnval=1&fnver=0&platform=html5&high_quality=1"
            prefix = "Bilibili_\(part.bvid)_P\(page)"
        case .douyin(let id):
            address = "https://www.iesdouyin.com/share/video/\(id)/"
            prefix = "Douyin_" + id
        case .x(let id):
            address = "https://api.fxtwitter.com/2/status/" + id
            prefix = "X_" + id
        default: throw Failure.noVideo
        }

        let data = try await metadata(address, source: source)
        return (source, prefix, try source.videos(in: data))
    }

    private func metadata(_ address: String, source: Source) async throws -> Data {
        guard let url = URL(string: address) else { throw Failure.invalid }
        let (bytes, response) = try await session.bytes(for: request(url, source: source))
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw Failure.unavailable }
        var data = Data()
        for try await byte in bytes {
            guard data.count < 4 * 1024 * 1024 else { throw Failure.unavailable }
            data.append(byte)
        }
        return data
    }

    func download(_ initial: URL, source: Source) async throws -> URL {
        var url = initial
        for _ in 0...4 {
            try Task.checkCancellation()
            guard source.accepts(url) else { throw Failure.unavailable }
            var req = request(url, source: source)
            req.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
            if case .douyin = source { req.setValue("https://www.iesdouyin.com/", forHTTPHeaderField: "Referer") }
            let (file, response) = try await session.download(for: req)
            defer { try? FileManager.default.removeItem(at: file) }
            guard let http = response as? HTTPURLResponse else { throw Failure.unavailable }
            if [301, 302, 303, 307, 308].contains(http.statusCode),
               let raw = http.value(forHTTPHeaderField: "Location"), let next = URL(string: raw) {
                if case .x = source { throw Failure.unavailable }
                url = next
                continue
            }
            guard http.statusCode == 200 else { throw Failure.unavailable }
            let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard response.expectedContentLength < 0 || Int64(size) == response.expectedContentLength else { throw Failure.invalidFile }
            let output = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".mp4")
            try FileManager.default.moveItem(at: file, to: output)
            do {
                try await Self.verify(output)
                return output
            } catch {
                try? FileManager.default.removeItem(at: output)
                throw error
            }
        }
        throw Failure.unavailable
    }

    static func verify(_ url: URL) async throws {
        let stream = try FileHandle(forReadingFrom: url)
        defer { try? stream.close() }
        guard let header = try stream.read(upToCount: 12), header.count == 12,
              header[4..<8] == Data("ftyp".utf8) else { throw Failure.invalidFile }
        let asset = AVURLAsset(url: url)
        let duration = try await asset.load(.duration)
        let tracks = try await asset.loadTracks(withMediaType: .video)
        guard duration.seconds.isFinite, duration.seconds > 0, !tracks.isEmpty else { throw Failure.invalidFile }
    }
}
