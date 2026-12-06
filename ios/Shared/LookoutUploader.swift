import Foundation

enum LookoutUploadError: Error, LocalizedError {
    case missingToken
    case invalidURL
    case sessionEnded
    case invalidResponse(Int)
    case missingUploadURL

    var errorDescription: String? {
        switch self {
        case .missingToken: return "No Lookout session token configured."
        case .invalidURL: return "Invalid Lookout API URL."
        case .sessionEnded: return "Lookout session has already ended (409)."
        case .invalidResponse(let code): return "Unexpected HTTP status \(code)."
        case .missingUploadURL: return "Server response did not include an upload URL."
        }
    }
}

final class LookoutUploader {
    static let shared = LookoutUploader()

    private let baseURL = "https://lookout.hackclub.com/api/sessions"
    private let session: URLSession

    private init() {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 20
        config.timeoutIntervalForResource = 30
        config.urlCache = nil
        self.session = URLSession(configuration: config)
    }

    static func extractToken(from raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        if let components = URLComponents(string: trimmed) {
            if let param = components.queryItems?.first(where: { $0.name == "token" })?.value,
               !param.isEmpty {
                return param.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            let parts = components.path.split(separator: "/")
            if let idx = parts.firstIndex(of: "sessions"), parts.indices.contains(idx + 1) {
                return String(parts[idx + 1])
            }
        }
        return trimmed
    }

    func uploadFrame(
        jpegData: Data,
        rawToken: String,
        capturedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        isFinal: Bool = false
    ) async throws {
        let token = Self.extractToken(from: rawToken)
        guard !token.isEmpty else { throw LookoutUploadError.missingToken }
        guard let encodedToken = token.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) else {
            throw LookoutUploadError.invalidURL
        }

        // 1. Request presigned upload URL
        guard let presignURL = URL(string: "\(baseURL)/\(encodedToken)/upload-url?capturedAt=\(capturedAtMs)") else {
            throw LookoutUploadError.invalidURL
        }

        let (presignData, presignResponse) = try await session.data(from: presignURL)
        try validateHTTP(presignResponse)

        let meta = try JSONDecoder().decode(UploadURLResponse.self, from: presignData)
        guard let targetString = meta.uploadUrl ?? meta.url,
              let putURL = URL(string: targetString) else {
            throw LookoutUploadError.missingUploadURL
        }

        // 2. PUT JPEG directly to presigned R2 URL
        var putRequest = URLRequest(url: putURL)
        putRequest.httpMethod = "PUT"
        putRequest.setValue("image/jpeg", forHTTPHeaderField: "Content-Type")
        putRequest.httpBody = jpegData

        let (_, putResponse) = try await session.data(for: putRequest)
        try validateHTTP(putResponse)

        // 3. Confirm screenshot in Lookout Credit Mode
        guard let confirmURL = URL(string: "\(baseURL)/\(encodedToken)/screenshots") else {
            throw LookoutUploadError.invalidURL
        }

        var confirmRequest = URLRequest(url: confirmURL)
        confirmRequest.httpMethod = "POST"
        confirmRequest.setValue("application/json", forHTTPHeaderField: "Content-Type")

        let payload = ConfirmScreenshotPayload(
            key: meta.key ?? meta.objectKey ?? meta.screenshotKey,
            capturedAt: capturedAtMs,
            final: isFinal
        )
        confirmRequest.httpBody = try JSONEncoder().encode(payload)

        let (_, confirmResponse) = try await session.data(for: confirmRequest)
        try validateHTTP(confirmResponse)

        AppGroup.uploadedCount += 1
    }

    private func validateHTTP(_ response: URLResponse) throws {
        guard let http = response as? HTTPURLResponse else {
            throw LookoutUploadError.invalidResponse(-1)
        }
        if http.statusCode == 409 {
            throw LookoutUploadError.sessionEnded
        }
        guard (200...299).contains(http.statusCode) else {
            throw LookoutUploadError.invalidResponse(http.statusCode)
        }
    }
}

private struct UploadURLResponse: Decodable {
    let uploadUrl: String?
    let url: String?
    let key: String?
    let objectKey: String?
    let screenshotKey: String?
}

private struct ConfirmScreenshotPayload: Encodable {
    let key: String?
    let capturedAt: Int64
    let final: Bool
}
