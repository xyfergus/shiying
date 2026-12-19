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

    private func request(_ url: URL) -> URLRequest {
        var req = URLRequest(url: url)
        req.setValue("Shiying/1.2 (iOS; Mobile)", forHTTPHeaderField: "User-Agent")
        return req
    }

    func resolve(_ text: String) async throws -> (Source, String, [[URL]]) {
        guard var source = Source.parse(text) else { throw Failure.invalid }
        if case .short(let code) = source {
            let (_, response) = try await session.bytes(for: request(URL(string: "https://v.douyin.com/\(code)/")!))
            guard let http = response as? HTTPURLResponse, (300...399).contains(http.statusCode),
                  let raw = http.value(forHTTPHeaderField: "Location"), let redirect = URL(string: raw) else { throw Failure.unavailable }
            source = try Source.redirect(redirect)
        }
        let address: String, prefix: String
        switch source {
        case .douyin(let id):
            address = "https://www.iesdouyin.com/share/video/\(id)/"
            prefix = "Douyin_" + id
        case .x(let id):
            address = "https://api.fxtwitter.com/2/status/" + id
            prefix = "X_" + id
        default: throw Failure.noVideo
        }

        let (bytes, response) = try await session.bytes(for: request(URL(string: address)!))
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw Failure.unavailable }
        var data = Data()
        for try await byte in bytes {
            guard data.count < 4 * 1024 * 1024 else { throw Failure.unavailable }
            data.append(byte)
        }
        return (source, prefix, try source.videos(in: data))
    }

    func download(_ initial: URL, source: Source) async throws -> URL {
        var url = initial
        for _ in 0...4 {
            try Task.checkCancellation()
            guard source.accepts(url) else { throw Failure.unavailable }
            var req = request(url)
            req.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
            if case .douyin = source { req.setValue("https://www.iesdouyin.com/", forHTTPHeaderField: "Referer") }
            let (file, response) = try await session.download(for: req)
            defer { try? FileManager.default.removeItem(at: file) }
            guard let http = response as? HTTPURLResponse else { throw Failure.unavailable }
            if case .douyin = source, (300...399).contains(http.statusCode),
               let raw = http.value(forHTTPHeaderField: "Location"), let next = URL(string: raw) {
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
