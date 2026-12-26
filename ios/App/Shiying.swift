import SwiftUI
import Photos
import AVKit

struct Movie: Identifiable {
    let id: URL
    var name: String { id.lastPathComponent }
    var size: String {
        let bytes = (try? id.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
        return ByteCountFormatter.string(fromByteCount: Int64(bytes), countStyle: .file)
    }
}

@MainActor
final class Library: ObservableObject {
    @Published var recent = [Movie]()
    @Published var feedback = ""
    @Published var progress = ""
    private let client = Downloader()
    private var job: Task<Void, Never>?
    private var hide: Task<Void, Never>?
    private let directory = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("Shiying")

    init() { refresh() }

    private func refresh() {
        let files = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.creationDateKey])) ?? []
        func created(_ url: URL) -> Date { (try? url.resourceValues(forKeys: [.creationDateKey]).creationDate) ?? .distantPast }
        let ordered = files.filter { $0.pathExtension == "mp4" }.sorted { created($0) > created($1) }
        for file in ordered.dropFirst(6) { try? FileManager.default.removeItem(at: file) }
        recent = ordered.prefix(6).map { Movie(id: $0) }
    }

    func show(_ text: String) {
        feedback = text
        hide?.cancel()
        hide = Task {
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            if !Task.isCancelled { feedback = "" }
        }
    }

    func tapped() {
        if let job { job.cancel(); return }
        guard let text = UIPasteboard.general.string else { show(Failure.invalid.rawValue); return }
        feedback = ""
        progress = "正在检测链接…"
        job = Task {
            defer { progress = ""; job = nil }
            do {
                let (source, prefix, entries) = try await client.resolve(text)
                guard !entries.isEmpty else { throw Failure.noVideo }
                var saved = 0, skipped = 0
                for (index, urls) in entries.enumerated() {
                    try Task.checkCancellation()
                    let name = "\(prefix)_\(index + 1).mp4"
                    if FileManager.default.fileExists(atPath: directory.appendingPathComponent(name).path) {
                        skipped += 1
                        continue
                    }
                    progress = "下载中 \(index + 1)/\(entries.count) · 取消"
                    for link in urls {
                        let file: URL
                        do { file = try await client.download(link, source: source) }
                        catch { continue }
                        defer { try? FileManager.default.removeItem(at: file) }
                        try Task.checkCancellation()
                        try await add(file, name: name)
                        saved += 1
                        break
                    }
                }
                try Task.checkCancellation()
                if skipped == entries.count { show("已跳过最近保存过的视频") }
                else if saved == 0 { show("下载失败，请检查网络或重新复制链接") }
                else if saved + skipped < entries.count { show("已保存 \(saved) 个，部分下载失败") }
                else { show("已将 \(saved) 个视频保存到照片") }
            } catch {
                show(Task.isCancelled ? "已取消" : (error as? Failure ?? .network).rawValue)
            }
        }
    }

    func add(_ file: URL, name: String) async throws {
        let permission = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard permission == .authorized || permission == .limited else { throw Failure.denied }
        try Task.checkCancellation()
        do {
            try await PHPhotoLibrary.shared().performChanges {
                let options = PHAssetResourceCreationOptions()
                options.originalFilename = name
                PHAssetCreationRequest.forAsset().addResource(with: .video, fileURL: file, options: options)
            }
        } catch { throw Failure.save }
        // The app cannot read the user's library. Only retain six local preview copies.
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try? FileManager.default.moveItem(at: file, to: directory.appendingPathComponent(name))
        refresh()
    }
}

struct Thumbnail: View {
    let url: URL
    @State private var preview: UIImage?
    var body: some View {
        Color.gray.opacity(0.15).frame(width: 74, height: 54)
            .overlay {
                if let preview { Image(uiImage: preview).resizable().scaledToFill() }
            }
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay { Image(systemName: "play.circle.fill").font(.title2).foregroundStyle(.white).shadow(radius: 3) }
            .task(id: url) {
                let generator = AVAssetImageGenerator(asset: AVURLAsset(url: url))
                generator.appliesPreferredTrackTransform = true
                generator.maximumSize = CGSize(width: 280, height: 280)
                if let frame = try? await generator.image(at: .zero) { preview = UIImage(cgImage: frame.image) }
            }
    }
}

struct Home: View {
    @StateObject private var library = Library()
    @State private var selected: Movie?
    @State private var help = false
    @Environment(\.colorScheme) private var scheme
    private let green = Color(red: 0, green: 0.42, blue: 0.33)

    var body: some View {
        GeometryReader { geometry in
            let compact = geometry.size.height < 470
            VStack(spacing: 0) {
                VStack(spacing: compact ? 3 : 12) {
                    HStack(spacing: 10) {
                        Image("Brand").resizable().frame(width: 34, height: 34)
                        Text("拾影").font(.title2.bold())
                        Spacer()
                        Button { help = true } label: {
                            Image(systemName: "questionmark.circle").font(.title2).frame(width: 44, height: 44)
                        }.accessibilityLabel("使用说明")
                    }
                    if !compact {
                        Image("Hero").resizable().scaledToFit().frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    Button { library.tapped() } label: {
                        Label(library.progress.isEmpty ? "下载复制链接的视频" : library.progress,
                              systemImage: library.progress.isEmpty ? "arrow.down.to.line" : "xmark")
                            .font(.headline).lineLimit(1).minimumScaleFactor(0.7)
                            .frame(maxWidth: .infinity, minHeight: compact ? 44 : 56)
                            .background(green, in: RoundedRectangle(cornerRadius: 16)).foregroundStyle(.white)
                    }
                    Text("最近保存").font(.headline).frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, compact ? 0 : 6)
                }
                .frame(height: compact ? 128 : geometry.size.height * 0.5)
                ScrollView {
                    LazyVStack(spacing: 12) {
                        if library.recent.isEmpty {
                            Label("保存的视频会显示在这里", systemImage: "film").foregroundStyle(.secondary).padding(.top, 48)
                        }
                        ForEach(library.recent) { movie in
                            HStack {
                                Button { selected = movie } label: {
                                    HStack {
                                        Thumbnail(url: movie.id)
                                        VStack(alignment: .leading, spacing: 6) {
                                            Text(movie.name).lineLimit(1).truncationMode(.middle).font(.subheadline.bold())
                                            Text(movie.size).font(.caption).foregroundStyle(.secondary)
                                        }
                                        Spacer()
                                    }
                                }.buttonStyle(.plain)
                                ShareLink(item: movie.id) { Image(systemName: "square.and.arrow.up").frame(width: 42, height: 48) }
                            }
                            .padding(12).background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 16))
                        }
                    }.padding(.vertical, 6)
                }
            }
            .padding(.horizontal, 22).frame(maxWidth: 540).frame(maxWidth: .infinity)
            .overlay(alignment: .top) {
                if !library.feedback.isEmpty {
                    Text(library.feedback).font(.subheadline.weight(.medium)).padding(.horizontal, 20).padding(.vertical, 13)
                        .background(.regularMaterial, in: Capsule()).shadow(radius: 6)
                        .padding(.top, 46).allowsHitTesting(false)
                }
            }
        }
        .background(Color(uiColor: .systemGroupedBackground).ignoresSafeArea())
        .tint(scheme == .dark ? .mint : green)
        .alert("使用说明", isPresented: $help) { Button("知道了") {} } message: {
            Text("复制 X、抖音或 B 站的视频链接或分享文案，回到拾影点下载按钮。保存后在「照片」中查看。")
        }
        .sheet(item: $selected) { movie in Player(url: movie.id) }
        #if DEBUG && targetEnvironment(simulator)
        .task { await smokeTest() }
        #endif
    }

    #if DEBUG && targetEnvironment(simulator)
    @MainActor private func smokeTest() async {
        guard CommandLine.arguments.contains("--test-save") else { return }
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        do {
            let sample = docs.appendingPathComponent("fixture.mp4")
            try await Downloader.verify(sample)
            try await library.add(sample, name: "X_42_1.mp4")
            guard !library.recent.isEmpty else { throw Failure.save }
            library.show("已保存到照片")
            try Data("ok".utf8).write(to: docs.appendingPathComponent("passed"))
        } catch { try? Data(error.localizedDescription.utf8).write(to: docs.appendingPathComponent("failed")) }
    }
    #endif
}

struct Player: View {
    @State private var player: AVPlayer
    init(url: URL) { _player = State(initialValue: AVPlayer(url: url)) }
    var body: some View {
        VideoPlayer(player: player).onAppear { player.play() }.onDisappear { player.pause() }
    }
}

@main struct ShiyingApp: App {
    var body: some Scene { WindowGroup { Home() } }
}
