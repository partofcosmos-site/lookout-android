import CoreImage
import CoreVideo
import Foundation
import ImageIO
import ReplayKit

final class SampleHandler: RPBroadcastSampleHandler {
    private static let maxDimension: CGFloat = 1280
    private static let jpegQuality: CGFloat = 0.80

    private let ciContext = CIContext(options: [
        .useSoftwareRenderer: false,
        .cacheIntermediates: false
    ])
    private let colorSpace = CGColorSpaceCreateDeviceRGB()
    private let stateLock = NSLock()

    private var lastCaptureTimestamp: CFAbsoluteTime = 0
    private var isProcessingFrame = false
    private var sessionEnded = false

    override func broadcastStarted(withSetupInfo setupInfo: [String: NSObject]?) {
        lastCaptureTimestamp = 0
        sessionEnded = false
        AppGroup.isBroadcastActive = true
        DarwinNotifier.post(AppGroup.broadcastStateNotification)
    }

    override func broadcastPaused() {
        AppGroup.isBroadcastActive = false
        DarwinNotifier.post(AppGroup.broadcastStateNotification)
    }

    override func broadcastResumed() {
        AppGroup.isBroadcastActive = true
        DarwinNotifier.post(AppGroup.broadcastStateNotification)
    }

    override func broadcastFinished() {
        AppGroup.isBroadcastActive = false
        DarwinNotifier.post(AppGroup.broadcastStateNotification)
    }

    override func processSampleBuffer(_ sampleBuffer: CMSampleBuffer, with sampleBufferType: RPSampleBufferType) {
        guard sampleBufferType == .video else { return }

        let now = CFAbsoluteTimeGetCurrent()
        let interval = Double(AppGroup.intervalSeconds)

        stateLock.lock()
        let shouldCapture = !isProcessingFrame && (lastCaptureTimestamp == 0 || (now - lastCaptureTimestamp) >= interval)
        if shouldCapture {
            isProcessingFrame = true
            lastCaptureTimestamp = now
        }
        stateLock.unlock()

        guard shouldCapture else { return }

        defer {
            stateLock.lock()
            isProcessingFrame = false
            stateLock.unlock()
        }

        autoreleasepool {
            guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
            let width = CGFloat(CVPixelBufferGetWidth(pixelBuffer))
            let height = CGFloat(CVPixelBufferGetHeight(pixelBuffer))
            guard width > 0, height > 0 else { return }

            let scale = min(1.0, Self.maxDimension / max(width, height))
            var image = CIImage(cvPixelBuffer: pixelBuffer)
            if scale < 1.0 {
                image = image.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
            }

            let options: [CIImageRepresentationOption: Any] = [
                kCGImageDestinationLossyCompressionQuality as CIImageRepresentationOption: Self.jpegQuality
            ]
            guard let jpegData = ciContext.jpegRepresentation(
                of: image,
                colorSpace: colorSpace,
                options: options
            ) else {
                return
            }

            let timestampMs = Int64(Date().timeIntervalSince1970 * 1000)
            let fileURL = AppGroup.framesDirectoryURL.appendingPathComponent("frame_\(timestampMs).jpg")
            do {
                try jpegData.write(to: fileURL, options: .atomic)
                AppGroup.frameCount += 1
                DarwinNotifier.post(AppGroup.frameCapturedNotification)
            } catch {
                return
            }

            let token = AppGroup.activeToken
            if !token.isEmpty && !sessionEnded {
                Task { [weak self] in
                    do {
                        try await LookoutUploader.shared.uploadFrame(
                            jpegData: jpegData,
                            rawToken: token,
                            capturedAtMs: timestampMs,
                            isFinal: false
                        )
                    } catch LookoutUploadError.sessionEnded {
                        self?.sessionEnded = true
                    } catch {
                        // Frame remains saved in App Group container for offline export
                    }
                }
            }
        }
    }
}
