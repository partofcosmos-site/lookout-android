import AVFoundation
import Combine
import ReplayKit
import SwiftUI
import UIKit

enum CalmPalette {
    static let canvas = Color(red: 16 / 255, green: 17 / 255, blue: 22 / 255)      // #101116
    static let surface = Color(red: 24 / 255, green: 26 / 255, blue: 34 / 255)     // #181A22
    static let elevated = Color(red: 33 / 255, green: 36 / 255, blue: 48 / 255)    // #212430
    static let crimson = Color(red: 236 / 255, green: 55 / 255, blue: 80 / 255)    // #EC3750
    static let mint = Color(red: 34 / 255, green: 197 / 255, blue: 94 / 255)       // #22C55E
    static let textPrimary = Color(red: 243 / 255, green: 244 / 255, blue: 246 / 255)
    static let textSecondary = Color(red: 156 / 255, green: 163 / 255, blue: 175 / 255)
}

@MainActor
final class LookoutStore: ObservableObject {
    @Published var token: String = AppGroup.activeToken
    @Published var intervalSeconds: Int = AppGroup.intervalSeconds
    @Published var frameCount: Int = AppGroup.frameCount
    @Published var uploadedCount: Int = AppGroup.uploadedCount
    @Published var isBroadcastActive: Bool = AppGroup.isBroadcastActive
    @Published var exportedVideoURL: URL?
    @Published var isExporting: Bool = false
    @Published var statusText: String = "Ready"

    private var cancellable: AnyCancellable?

    init() {
        DarwinNotifier.startObserving(AppGroup.frameCapturedNotification)
        DarwinNotifier.startObserving(AppGroup.broadcastStateNotification)

        cancellable = NotificationCenter.default
            .publisher(for: DarwinNotifier.didReceiveNotification)
            .sink { [weak self] _ in
                self?.refreshFromAppGroup()
            }
        refreshFromAppGroup()
    }

    func refreshFromAppGroup() {
        let diskCount = AppGroup.listFrameURLs().count
        frameCount = max(diskCount, AppGroup.frameCount)
        uploadedCount = AppGroup.uploadedCount
        isBroadcastActive = AppGroup.isBroadcastActive
    }

    func updateToken(_ newValue: String) {
        let cleaned = LookoutUploader.extractToken(from: newValue)
        token = cleaned
        AppGroup.activeToken = cleaned
    }

    func updateInterval(_ seconds: Int) {
        intervalSeconds = seconds
        AppGroup.intervalSeconds = seconds
    }

    func clearFrames() {
        AppGroup.clearFrames()
        exportedVideoURL = nil
        refreshFromAppGroup()
        statusText = "Frames cleared"
    }

    func exportMP4() async {
        let frameURLs = AppGroup.listFrameURLs()
        guard !frameURLs.isEmpty, !isExporting else { return }

        isExporting = true
        statusText = "Encoding MP4..."
        defer { isExporting = false }

        do {
            let outputURL = try await Task.detached(priority: .userInitiated) {
                try TimelapseVideoExporter.export(frameURLs: frameURLs, fps: 30)
            }.value
            exportedVideoURL = outputURL
            statusText = "Exported \(frameURLs.count) frames"
        } catch {
            statusText = "Export failed: \(error.localizedDescription)"
        }
    }
}

struct RootTabView: View {
    var body: some View {
        TabView {
            RecordView()
                .tabItem {
                    Label("Record", systemImage: "record.circle")
                }

            LibraryView()
                .tabItem {
                    Label("Library", systemImage: "film.stack")
                }

            SettingsView()
                .tabItem {
                    Label("Settings", systemImage: "slider.horizontal.3")
                }
        }
        .background(CalmPalette.canvas.ignoresSafeArea())
    }
}

enum CaptureMode: String, CaseIterable, Identifiable {
    case screen = "Screen"
    case camera = "Camera"

    var id: String { rawValue }
}

struct RecordView: View {
    @EnvironmentObject private var store: LookoutStore
    @StateObject private var camera = CameraTimelapseController()
    @State private var mode: CaptureMode = .screen

    private let intervals = [2, 5, 10, 30]

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    Picker("Capture Mode", selection: $mode) {
                        ForEach(CaptureMode.allCases) { item in
                            Text(item.rawValue).tag(item)
                        }
                    }
                    .pickerStyle(.segmented)

                    if mode == .screen {
                        screenBroadcastCard
                    } else {
                        cameraCard
                    }

                    speedCard
                    tokenCard
                    statsStrip
                }
                .padding(16)
            }
            .background(CalmPalette.canvas.ignoresSafeArea())
            .navigationTitle("Lookout")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                store.refreshFromAppGroup()
            }
            .onChange(of: mode) { newMode in
                if newMode == .camera {
                    camera.startPreview()
                } else {
                    camera.stopTimelapse()
                    camera.stopPreview()
                }
            }
        }
    }

    private var screenBroadcastCard: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Circle()
                    .fill(store.isBroadcastActive ? CalmPalette.crimson : CalmPalette.textSecondary.opacity(0.4))
                    .frame(width: 10, height: 10)
                Text(store.isBroadcastActive ? "System Broadcast Active" : "System-Wide Screen Recording")
                    .font(.headline)
                    .foregroundColor(CalmPalette.textPrimary)
                Spacer()
            }

            Text("Tap the broadcast control below to record any app on iOS using ReplayKit. Frames are sampled every \(store.intervalSeconds)s in the App Group container.")
                .font(.footnote)
                .foregroundColor(CalmPalette.textSecondary)

            HStack {
                Spacer()
                BroadcastPickerRepresentable(preferredExtension: AppGroup.broadcastBundleIdentifier)
                    .frame(width: 64, height: 64)
                    .background(CalmPalette.crimson)
                    .clipShape(Circle())
                Spacer()
            }
            .padding(.vertical, 8)
        }
        .padding(16)
        .background(CalmPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var cameraCard: some View {
        VStack(spacing: 12) {
            ZStack(alignment: .topTrailing) {
                CameraPreviewRepresentable(session: camera.session)
                    .frame(height: 240)
                    .background(Color.black)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))

                Button {
                    camera.flipCamera()
                } label: {
                    Image(systemName: "arrow.triangle.2.circlepath.camera")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(CalmPalette.textPrimary)
                        .padding(10)
                        .background(CalmPalette.canvas.opacity(0.8))
                        .clipShape(Circle())
                }
                .padding(10)
            }

            Button {
                if camera.isRecording {
                    camera.stopTimelapse()
                } else {
                    camera.startTimelapse(
                        intervalSeconds: store.intervalSeconds,
                        token: store.token
                    ) {
                        Task { @MainActor in
                            store.refreshFromAppGroup()
                        }
                    }
                }
            } label: {
                Text(camera.isRecording ? "Stop Camera Timelapse" : "Start Camera Timelapse")
                    .font(.headline)
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .frame(height: 48)
                    .background(CalmPalette.crimson)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
        }
        .padding(16)
        .background(CalmPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var speedCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("Timelapse Speed")
                    .font(.subheadline.weight(.medium))
                    .foregroundColor(CalmPalette.textSecondary)
                Spacer()
                Text("1 frame / \(store.intervalSeconds)s")
                    .font(.footnote.monospacedDigit())
                    .foregroundColor(CalmPalette.textSecondary)
            }

            HStack(spacing: 8) {
                ForEach(intervals, id: \.self) { sec in
                    Button {
                        store.updateInterval(sec)
                    } label: {
                        Text("\(sec)s")
                            .font(.subheadline.weight(.semibold).monospacedDigit())
                            .frame(maxWidth: .infinity)
                            .frame(height: 38)
                            .background(store.intervalSeconds == sec ? CalmPalette.elevated : CalmPalette.canvas)
                            .foregroundColor(store.intervalSeconds == sec ? CalmPalette.textPrimary : CalmPalette.textSecondary)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                }
            }
        }
        .padding(16)
        .background(CalmPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var tokenCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Hack Club Lookout Token")
                    .font(.subheadline.weight(.medium))
                    .foregroundColor(CalmPalette.textSecondary)
                Spacer()
                Text(store.token.isEmpty ? "Offline only" : "Synced \(store.uploadedCount)")
                    .font(.footnote.monospacedDigit())
                    .foregroundColor(CalmPalette.textSecondary)
            }

            TextField("Optional session token or URL", text: Binding(
                get: { store.token },
                set: { store.updateToken($0) }
            ))
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .padding(12)
            .background(CalmPalette.canvas)
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .padding(16)
        .background(CalmPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private var statsStrip: some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text("Captured Frames")
                    .font(.caption)
                    .foregroundColor(CalmPalette.textSecondary)
                Text("\(store.frameCount)")
                    .font(.title3.weight(.semibold).monospacedDigit())
                    .foregroundColor(CalmPalette.textPrimary)
            }
            Spacer()
            VStack(alignment: .trailing, spacing: 2) {
                Text("Output @ 30fps")
                    .font(.caption)
                    .foregroundColor(CalmPalette.textSecondary)
                Text(String(format: "%.1fs", Double(store.frameCount) / 30.0))
                    .font(.title3.weight(.semibold).monospacedDigit())
                    .foregroundColor(CalmPalette.textPrimary)
            }
        }
        .padding(16)
        .background(CalmPalette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

struct LibraryView: View {
    @EnvironmentObject private var store: LookoutStore

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                VStack(alignment: .leading, spacing: 10) {
                    Text("Current Session")
                        .font(.headline)
                        .foregroundColor(CalmPalette.textPrimary)

                    Text("\(store.frameCount) frames stored in App Group container.")
                        .font(.subheadline.monospacedDigit())
                        .foregroundColor(CalmPalette.textSecondary)

                    Button {
                        Task { await store.exportMP4() }
                    } label: {
                        Text(store.isExporting ? "Exporting..." : "Export 30fps MP4")
                            .font(.headline)
                            .foregroundColor(Color(red: 6 / 255, green: 40 / 255, blue: 18 / 255))
                            .frame(maxWidth: .infinity)
                            .frame(height: 48)
                            .background(CalmPalette.mint)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .disabled(store.frameCount == 0 || store.isExporting)

                    if let videoURL = store.exportedVideoURL {
                        ShareLink(item: videoURL) {
                            Label("Share or Save Video", systemImage: "square.and.arrow.up")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .frame(height: 44)
                                .background(CalmPalette.elevated)
                                .foregroundColor(CalmPalette.textPrimary)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                    }

                    Button(role: .destructive) {
                        store.clearFrames()
                    } label: {
                        Text("Clear Captured Frames")
                            .font(.subheadline)
                            .frame(maxWidth: .infinity)
                            .frame(height: 40)
                    }
                    .disabled(store.frameCount == 0 || store.isBroadcastActive)
                }
                .padding(16)
                .background(CalmPalette.surface)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))

                Text(store.statusText)
                    .font(.footnote)
                    .foregroundColor(CalmPalette.textSecondary)

                Spacer()
            }
            .padding(16)
            .background(CalmPalette.canvas.ignoresSafeArea())
            .navigationTitle("Library")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { store.refreshFromAppGroup() }
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject private var store: LookoutStore
    @State private var showLegalSheet = false

    var body: some View {
        NavigationStack {
            List {
                Section("App Group") {
                    LabeledContent("Container", value: AppGroup.identifier)
                    LabeledContent("Frames on Disk", value: "\(store.frameCount)")
                }
                .listRowBackground(CalmPalette.surface)

                Section("Legal") {
                    Button("Privacy Policy & Terms") {
                        showLegalSheet = true
                    }
                    .foregroundColor(CalmPalette.textPrimary)
                }
                .listRowBackground(CalmPalette.surface)
            }
            .scrollContentBackground(.hidden)
            .background(CalmPalette.canvas.ignoresSafeArea())
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .sheet(isPresented: $showLegalSheet) {
                LegalSheetView()
            }
        }
    }
}

struct LegalSheetView: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("Local-First Storage")
                        .font(.headline)
                    Text("Captured camera and ReplayKit screen frames are written only to your device's shared App Group container. Lookout contains no analytics or third-party tracking.")
                        .foregroundColor(CalmPalette.textSecondary)

                    Text("Optional Hack Club Lookout Cloud Sync")
                        .font(.headline)
                    Text("Frames are uploaded only when you enter a Hack Club Lookout session token. Uploads go directly from your device to lookout.hackclub.com and its presigned storage URLs.")
                        .foregroundColor(CalmPalette.textSecondary)

                    Text("Terms of Use")
                        .font(.headline)
                    Text("Lookout is open-source software provided as-is. You are responsible for ensuring you have permission to record any screen content or physical workspace.")
                        .foregroundColor(CalmPalette.textSecondary)
                }
                .padding(20)
            }
            .background(CalmPalette.canvas.ignoresSafeArea())
            .navigationTitle("Privacy Policy & Terms")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

// MARK: - ReplayKit System Broadcast Picker

struct BroadcastPickerRepresentable: UIViewRepresentable {
    let preferredExtension: String

    func makeUIView(context: Context) -> RPSystemBroadcastPickerView {
        let picker = RPSystemBroadcastPickerView(frame: CGRect(x: 0, y: 0, width: 64, height: 64))
        picker.preferredExtension = preferredExtension
        picker.showsMicrophoneButton = false
        for subview in picker.subviews {
            if let button = subview as? UIButton {
                button.imageView?.tintColor = .white
            }
        }
        return picker
    }

    func updateUIView(_ uiView: RPSystemBroadcastPickerView, context: Context) {
        uiView.preferredExtension = preferredExtension
    }
}

// MARK: - Camera Timelapse Controller

final class CameraTimelapseController: NSObject, ObservableObject, AVCapturePhotoCaptureDelegate {
    let session = AVCaptureSession()
    @Published var isRecording = false

    private let photoOutput = AVCapturePhotoOutput()
    private let sessionQueue = DispatchQueue(label: "com.partofcosmos.lookout.camera")
    private var currentPosition: AVCaptureDevice.Position = .back
    private var timer: Timer?
    private var activeToken: String = ""
    private var onFrameSaved: (() -> Void)?
    private var isConfigured = false

    func startPreview() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            if !self.isConfigured {
                self.configureSession(position: self.currentPosition)
            }
            if !self.session.isRunning {
                self.session.startRunning()
            }
        }
    }

    func stopPreview() {
        sessionQueue.async { [weak self] in
            if self?.session.isRunning == true {
                self?.session.stopRunning()
            }
        }
    }

    func flipCamera() {
        currentPosition = (currentPosition == .back) ? .front : .back
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.configureSession(position: self.currentPosition)
        }
    }

    func startTimelapse(intervalSeconds: Int, token: String, onFrameSaved: @escaping () -> Void) {
        self.activeToken = token
        self.onFrameSaved = onFrameSaved
        startPreview()

        DispatchQueue.main.async {
            self.isRecording = true
            self.captureSingleFrame()
            self.timer?.invalidate()
            self.timer = Timer.scheduledTimer(withTimeInterval: Double(intervalSeconds), repeats: true) { [weak self] _ in
                self?.captureSingleFrame()
            }
        }
    }

    func stopTimelapse() {
        DispatchQueue.main.async {
            self.timer?.invalidate()
            self.timer = nil
            self.isRecording = false
        }
    }

    private func configureSession(position: AVCaptureDevice.Position) {
        session.beginConfiguration()
        session.sessionPreset = .hd1280x720

        for input in session.inputs {
            session.removeInput(input)
        }

        if let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position),
           let input = try? AVCaptureDeviceInput(device: device),
           session.canAddInput(input) {
            session.addInput(input)
        }

        if !session.outputs.contains(photoOutput), session.canAddOutput(photoOutput) {
            session.addOutput(photoOutput)
        }

        session.commitConfiguration()
        isConfigured = true
    }

    private func captureSingleFrame() {
        sessionQueue.async { [weak self] in
            guard let self, self.session.isRunning else { return }
            let settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
            self.photoOutput.capturePhoto(with: settings, delegate: self)
        }
    }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: Error?) {
        guard error == nil, let data = photo.fileDataRepresentation() else { return }
        let timestampMs = Int64(Date().timeIntervalSince1970 * 1000)
        let fileURL = AppGroup.framesDirectoryURL.appendingPathComponent("frame_\(timestampMs).jpg")
        try? data.write(to: fileURL, options: .atomic)
        AppGroup.frameCount += 1
        onFrameSaved?()

        let token = activeToken
        if !token.isEmpty {
            Task {
                try? await LookoutUploader.shared.uploadFrame(
                    jpegData: data,
                    rawToken: token,
                    capturedAtMs: timestampMs,
                    isFinal: false
                )
                self.onFrameSaved?()
            }
        }
    }
}

final class CameraPreviewUIView: UIView {
    override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    var previewLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
}

struct CameraPreviewRepresentable: UIViewRepresentable {
    let session: AVCaptureSession

    func makeUIView(context: Context) -> CameraPreviewUIView {
        let view = CameraPreviewUIView()
        view.previewLayer.session = session
        view.previewLayer.videoGravity = .resizeAspect
        return view
    }

    func updateUIView(_ uiView: CameraPreviewUIView, context: Context) {
        uiView.previewLayer.session = session
    }
}

// MARK: - Offline MP4 Exporter

enum TimelapseVideoExporter {
    static func export(frameURLs: [URL], fps: Int32) throws -> URL {
        guard let firstURL = frameURLs.first,
              let firstImage = UIImage(contentsOfFile: firstURL.path) else {
            throw NSError(domain: "LookoutExporter", code: 1, userInfo: [NSLocalizedDescriptionKey: "No readable frames."])
        }

        let width = Int(firstImage.size.width / 2) * 2
        let height = Int(firstImage.size.height / 2) * 2
        let outputURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("lookout-\(Int(Date().timeIntervalSince1970)).mp4")
        try? FileManager.default.removeItem(at: outputURL)

        let writer = try AVAssetWriter(outputURL: outputURL, fileType: .mp4)
        let settings: [String: Any] = [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height
        ]
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: settings)
        input.expectsMediaDataInRealTime = false

        let pixelAttrs: [String: Any] = [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32ARGB,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height
        ]
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(
            assetWriterInput: input,
            sourcePixelBufferAttributes: pixelAttrs
        )

        writer.add(input)
        writer.startWriting()
        writer.startSession(atSourceTime: .zero)

        let colorSpace = CGColorSpaceCreateDeviceRGB()
        for (index, url) in frameURLs.enumerated() {
            autoreleasepool {
                guard let image = UIImage(contentsOfFile: url.path),
                      let cgImage = image.cgImage,
                      let pool = adaptor.pixelBufferPool else { return }

                while !input.isReadyForMoreMediaData {
                    Thread.sleep(forTimeInterval: 0.005)
                }

                var buffer: CVPixelBuffer?
                CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &buffer)
                guard let pixelBuffer = buffer else { return }

                CVPixelBufferLockBaseAddress(pixelBuffer, [])
                if let ctx = CGContext(
                    data: CVPixelBufferGetBaseAddress(pixelBuffer),
                    width: width,
                    height: height,
                    bitsPerComponent: 8,
                    bytesPerRow: CVPixelBufferGetBytesPerRow(pixelBuffer),
                    space: colorSpace,
                    bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue
                ) {
                    ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
                }
                CVPixelBufferUnlockBaseAddress(pixelBuffer, [])

                let pts = CMTime(value: Int64(index), timescale: fps)
                adaptor.append(pixelBuffer, withPresentationTime: pts)
            }
        }

        input.markAsFinished()
        let semaphore = DispatchSemaphore(value: 0)
        writer.finishWriting { semaphore.signal() }
        semaphore.wait()

        if let error = writer.error {
            throw error
        }
        return outputURL
    }
}
