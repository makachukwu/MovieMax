import AVFoundation
import Foundation
import ObjectiveC

/// Streams MovieBox progressive MP4 through AVPlayer with CDN headers and
/// Apple's required HEVC fourCC (`hvc1` / `dvh1`).
///
/// MovieBox/Lookr tags HEVC as `hev1`. ExoPlayer and MediaKit play that;
/// AVPlayer plays AAC and leaves the picture black. FFmpeg's equivalent is
/// `-c copy -tag:v hvc1`. We rewrite the fourCC in-flight so playback can
/// start without buffering the whole file (the old completion-handler loader
/// did that and never started).
enum HeaderAwarePlayerItem {
    private static var loaderKey: UInt8 = 0

    static func make(url: URL, headers: [String: String]) -> AVPlayerItem {
        guard var components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              let scheme = components.scheme?.lowercased(),
              scheme == "http" || scheme == "https"
        else {
            var options: [String: Any] = [:]
            if !headers.isEmpty {
                options["AVURLAssetHTTPHeaderFieldsKey"] = headers
            }
            return AVPlayerItem(asset: AVURLAsset(url: url, options: options))
        }

        let originalScheme = scheme
        components.scheme = "moviemax-\(originalScheme)"
        guard let proxyURL = components.url else {
            return AVPlayerItem(asset: AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": headers]))
        }

        let loader = HeaderInjectingResourceLoader(headers: headers, originalScheme: originalScheme)
        let asset = AVURLAsset(url: proxyURL)
        asset.resourceLoader.setDelegate(loader, queue: DispatchQueue(label: "moviemax.resource-loader"))
        let item = AVPlayerItem(asset: asset)
        objc_setAssociatedObject(item, &loaderKey, loader, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        return item
    }
}

/// Rewrites HEVC sample-entry tags to the Apple-required fourCC.
/// `hev1`/`hvc1` and `dvhe`/`dvh1` are the same length, so Content-Length stays valid.
struct HevcFourCCPatcher {
    private var pending = Data()

    mutating func consume(_ data: Data, flush: Bool) -> Data {
        var buffer = pending
        buffer.append(data)
        pending = Data()
        guard !buffer.isEmpty else { return Data() }

        var output = Data()
        output.reserveCapacity(buffer.count)
        let bytes = [UInt8](buffer)
        var index = 0

        func equals(_ offset: Int, _ pattern: [UInt8]) -> Bool {
            bytes[offset] == pattern[0]
                && bytes[offset + 1] == pattern[1]
                && bytes[offset + 2] == pattern[2]
                && bytes[offset + 3] == pattern[3]
        }

        let hev1: [UInt8] = [0x68, 0x65, 0x76, 0x31]
        let hvc1: [UInt8] = [0x68, 0x76, 0x63, 0x31]
        let dvhe: [UInt8] = [0x64, 0x76, 0x68, 0x65]
        let dvh1: [UInt8] = [0x64, 0x76, 0x68, 0x31]

        while index + 4 <= bytes.count {
            if equals(index, hev1) {
                output.append(contentsOf: hvc1)
                index += 4
            } else if equals(index, dvhe) {
                output.append(contentsOf: dvh1)
                index += 4
            } else {
                output.append(bytes[index])
                index += 1
            }
        }

        if flush {
            if index < bytes.count {
                output.append(contentsOf: bytes[index...])
            }
        } else if index < bytes.count {
            pending = Data(bytes[index...])
        }
        return output
    }
}

private final class HeaderInjectingResourceLoader: NSObject, AVAssetResourceLoaderDelegate, URLSessionDataDelegate {
    private let headers: [String: String]
    private let originalScheme: String
    private var session: URLSession!
    private var jobs: [Int: Job] = [:]
    private var tasksByRequest: [ObjectIdentifier: URLSessionDataTask] = [:]
    private let lock = NSLock()

    private final class Job {
        let loadingRequest: AVAssetResourceLoadingRequest
        var skip = 0
        var received = 0
        var limit: Int?
        var patcher = HevcFourCCPatcher()
        var finished = false

        init(loadingRequest: AVAssetResourceLoadingRequest) {
            self.loadingRequest = loadingRequest
        }
    }

    init(headers: [String: String], originalScheme: String) {
        self.headers = headers
        self.originalScheme = originalScheme
        super.init()
        let config = URLSessionConfiguration.ephemeral
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = 30
        config.timeoutIntervalForResource = 120
        config.httpShouldUsePipelining = true
        session = URLSession(
            configuration: config,
            delegate: self,
            delegateQueue: OperationQueue()
        )
    }

    deinit {
        session.invalidateAndCancel()
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        var redirected = request
        for (key, value) in headers {
            redirected.setValue(value, forHTTPHeaderField: key)
        }
        completionHandler(redirected)
    }

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource loadingRequest: AVAssetResourceLoadingRequest
    ) -> Bool {
        guard let requestURL = loadingRequest.request.url,
              let realURL = restoredURL(from: requestURL)
        else {
            loadingRequest.finishLoading(with: Self.error("invalid_url"))
            return false
        }

        var request = URLRequest(url: realURL)
        request.httpMethod = "GET"
        request.cachePolicy = .reloadIgnoringLocalCacheData
        for (key, value) in headers {
            request.setValue(value, forHTTPHeaderField: key)
        }

        let job = Job(loadingRequest: loadingRequest)
        if let dataRequest = loadingRequest.dataRequest {
            let start = dataRequest.currentOffset
            if dataRequest.requestsAllDataToEndOfResource {
                request.setValue("bytes=\(start)-", forHTTPHeaderField: "Range")
            } else {
                let remaining = Int64(dataRequest.requestedLength) - (start - dataRequest.requestedOffset)
                let end = start + max(remaining, 1) - 1
                request.setValue("bytes=\(start)-\(end)", forHTTPHeaderField: "Range")
                job.limit = Int(max(remaining, 0))
            }
        } else {
            request.setValue("bytes=0-0", forHTTPHeaderField: "Range")
            job.limit = 0
        }

        let task = session.dataTask(with: request)
        lock.lock()
        jobs[task.taskIdentifier] = job
        tasksByRequest[ObjectIdentifier(loadingRequest)] = task
        lock.unlock()
        task.resume()
        return true
    }

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        shouldWaitForRenewalOfRequestedResource renewalRequest: AVAssetResourceRenewalRequest
    ) -> Bool {
        self.resourceLoader(resourceLoader, shouldWaitForLoadingOfRequestedResource: renewalRequest)
    }

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        didCancel loadingRequest: AVAssetResourceLoadingRequest
    ) {
        lock.lock()
        let task = tasksByRequest.removeValue(forKey: ObjectIdentifier(loadingRequest))
        if let task {
            jobs.removeValue(forKey: task.taskIdentifier)
        }
        lock.unlock()
        task?.cancel()
    }

    func urlSession(
        _ session: URLSession,
        dataTask: URLSessionDataTask,
        didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        lock.lock()
        let job = jobs[dataTask.taskIdentifier]
        lock.unlock()
        guard let job, !job.finished else {
            completionHandler(.cancel)
            return
        }
        if job.loadingRequest.isCancelled {
            finish(job, task: dataTask, error: nil)
            completionHandler(.cancel)
            return
        }
        guard let http = response as? HTTPURLResponse else {
            finish(job, task: dataTask, error: Self.error("bad_response"))
            completionHandler(.cancel)
            return
        }
        guard (200...299).contains(http.statusCode) else {
            finish(job, task: dataTask, error: Self.error("http_\(http.statusCode)"))
            completionHandler(.cancel)
            return
        }

        fillContentInfo(job.loadingRequest, response: http)

        if http.statusCode == 200, let offset = job.loadingRequest.dataRequest?.currentOffset, offset > 0 {
            job.skip = Int(offset)
        }
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        lock.lock()
        let job = jobs[dataTask.taskIdentifier]
        lock.unlock()
        guard let job, !job.finished, !job.loadingRequest.isCancelled else { return }
        guard let dataRequest = job.loadingRequest.dataRequest else { return }

        var chunk = data
        if job.skip > 0 {
            if chunk.count <= job.skip {
                job.skip -= chunk.count
                return
            }
            chunk = chunk.dropFirst(job.skip)
            job.skip = 0
        }
        if let limit = job.limit {
            let remaining = limit - job.received
            if remaining <= 0 {
                finish(job, task: dataTask, error: nil)
                dataTask.cancel()
                return
            }
            if chunk.count > remaining {
                chunk = chunk.prefix(remaining)
            }
        }
        job.received += chunk.count
        let patched = job.patcher.consume(Data(chunk), flush: false)
        if !patched.isEmpty {
            dataRequest.respond(with: patched)
        }
        if let limit = job.limit, job.received >= limit {
            let tail = job.patcher.consume(Data(), flush: true)
            if !tail.isEmpty {
                dataRequest.respond(with: tail)
            }
            finish(job, task: dataTask, error: nil)
            dataTask.cancel()
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        lock.lock()
        let job = jobs[task.taskIdentifier]
        lock.unlock()
        guard let job, !job.finished else { return }
        if let error, (error as NSError).code != NSURLErrorCancelled {
            finish(job, task: task, error: error)
            return
        }
        if let dataRequest = job.loadingRequest.dataRequest {
            let tail = job.patcher.consume(Data(), flush: true)
            if !tail.isEmpty {
                dataRequest.respond(with: tail)
            }
        }
        finish(job, task: task, error: nil)
    }

    private func finish(_ job: Job, task: URLSessionTask, error: Error?) {
        lock.lock()
        guard !job.finished else {
            lock.unlock()
            return
        }
        job.finished = true
        jobs.removeValue(forKey: task.taskIdentifier)
        tasksByRequest.removeValue(forKey: ObjectIdentifier(job.loadingRequest))
        lock.unlock()
        if job.loadingRequest.isCancelled { return }
        if let error {
            job.loadingRequest.finishLoading(with: error)
        } else {
            job.loadingRequest.finishLoading()
        }
    }

    private func restoredURL(from proxyURL: URL) -> URL? {
        var components = URLComponents(url: proxyURL, resolvingAgainstBaseURL: false)
        let scheme = components?.scheme?.lowercased() ?? ""
        if scheme == "moviemax-https" {
            components?.scheme = "https"
        } else if scheme == "moviemax-http" {
            components?.scheme = "http"
        } else {
            components?.scheme = originalScheme
        }
        return components?.url
    }

    private func fillContentInfo(_ loadingRequest: AVAssetResourceLoadingRequest, response: HTTPURLResponse) {
        guard let info = loadingRequest.contentInformationRequest else { return }
        // AVPlayer rejects MIME strings like video/mp4 here — it needs the UTI.
        info.contentType = AVFileType.mp4.rawValue
        info.isByteRangeAccessSupported = true
        if let range = response.value(forHTTPHeaderField: "Content-Range"),
           let total = parseContentRangeTotal(range) {
            info.contentLength = total
        } else if response.expectedContentLength > 0 {
            info.contentLength = response.expectedContentLength
        }
    }

    private func parseContentRangeTotal(_ header: String) -> Int64? {
        guard let slash = header.split(separator: "/").last,
              slash != "*",
              let total = Int64(slash)
        else { return nil }
        return total
    }

    private static func error(_ code: String) -> NSError {
        NSError(domain: "HeaderInjectingResourceLoader", code: 1, userInfo: [
            NSLocalizedDescriptionKey: "Stream load failed (\(code))",
        ])
    }
}
