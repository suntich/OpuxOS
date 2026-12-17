import Foundation
import CryptoKit
import os
import Darwin

extension RemoteFileBrowserClient {
    func processPullChunkOnIOQueue(_ chunk: FilePullChunkPayload, pull: PendingPull) {
        let stillActive: Bool = state.withLock { s in
            guard let current = s.activePulls[pull.transferId], current === pull, !current.isFinished else {
                return false
            }
            return true
        }
        guard stillActive else { return }

        if let required = pull.requiredTotal, !chunk.chunkFlags.contains(.abort), chunk.totalSize != required {
            Self.cleanupPullFileOnIOQueue(pull)
            completePull(transferId: pull.transferId, result: .failure(RemoteFileBrowserError.invalidResponse("File invitation size changed")))
            return
        }

        if pull.resumeOffset > 0 && (!pull.resumeConfirmed || chunk.totalSize != pull.resumeTotal) && !chunk.chunkFlags.contains(.abort) {
            Self.cleanupPullFileOnIOQueue(pull)
            completePull(transferId: pull.transferId, result: .failure(RemoteFileBrowserError.invalidResponse("Resume confirmation missing or size changed")))
            return
        }

        if chunk.chunkFlags.contains(.abort) {
            let reason = chunk.abortErrorMessage ?? "远端中止文件传输"
            Self.cleanupPullFileOnIOQueue(pull)
            completePull(transferId: pull.transferId, result: .failure(RemoteFileBrowserError.transferAborted(
                transferId: pull.transferId,
                reason: reason
            )))
            return
        }

        if chunk.chunkFlags.contains(.start) {
            if chunk.totalSize >= 0 {
                pull.expectedTotalSize = chunk.totalSize
            }
            if pull.expectedTotalSize > Self.maxPullFileBytes {
                Self.cleanupPullFileOnIOQueue(pull)
                completePull(transferId: pull.transferId, result: .failure(RemoteFileBrowserError.invalidResponse(
                    "文件大小超过安全上限（\(pull.expectedTotalSize) 字节）"
                )))
                return
            }
            do {
                try ensurePartFileOpenOnIOQueue(pull)
            } catch {
                Self.cleanupPullFileOnIOQueue(pull)
                completePull(transferId: pull.transferId, result: .failure(RemoteFileBrowserError.localFileError(
                    error.localizedDescription
                )))
                return
            }
        }

        if chunk.chunkFlags.contains(.data) || (!chunk.data.isEmpty && !chunk.chunkFlags.contains(.abort)) {
            if !chunk.data.isEmpty {
                let projected = pull.receivedBytes + Int64(chunk.data.count)
                if projected > Self.maxPullFileBytes
                    || (pull.expectedTotalSize >= 0 && projected > pull.expectedTotalSize)
                {
                    Self.cleanupPullFileOnIOQueue(pull)
                    completePull(transferId: pull.transferId, result: .failure(RemoteFileBrowserError.invalidResponse(
                        "接收字节数（\(projected)）超过声明的文件大小（\(pull.expectedTotalSize)）"
                    )))
                    return
                }
                do {
                    try ensurePartFileOpenOnIOQueue(pull)
                    try pull.fileHandle?.write(contentsOf: chunk.data)
                    pull.receivedBytes = projected
                    if !chunk.chunkFlags.contains(.end) {
                        _ = sendPullControl(pull, op: .pullCredit, bytes: chunk.data.count)
                    }
                } catch {
                    Self.cleanupPullFileOnIOQueue(pull)
                    completePull(transferId: pull.transferId, result: .failure(RemoteFileBrowserError.localFileError(
                        error.localizedDescription
                    )))
                    return
                }

                let reportedTotal = pull.expectedTotalSize >= 0 ? pull.expectedTotalSize : pull.receivedBytes
                pull.onProgress?(RemoteFilePullProgress(
                    transferId: pull.transferId,
                    remotePath: pull.remotePath,
                    localURL: pull.destinationURL,
                    totalBytes: reportedTotal,
                    receivedBytes: pull.receivedBytes
                ))
            }
        }

        if chunk.chunkFlags.contains(.end) {
            do {
                try ensurePartFileOpenOnIOQueue(pull)
                if let handle = pull.fileHandle {
                    do {
                        try handle.synchronize()
                    } catch {
                        Self.logger.warning("fsync warning on \(pull.partURL.lastPathComponent, privacy: .public): \(error.localizedDescription, privacy: .public)")
                    }
                    try handle.close()
                    pull.fileHandle = nil
                }

                if pull.expectedTotalSize >= 0 && pull.receivedBytes != pull.expectedTotalSize {
                    Self.cleanupPullFileOnIOQueue(pull)
                    completePull(transferId: pull.transferId, result: .failure(RemoteFileBrowserError.invalidResponse(
                        "文件大小不匹配：预期 \(pull.expectedTotalSize) 字节，实际接收 \(pull.receivedBytes) 字节"
                    )))
                    return
                }

                // Claim completion before publishing the destination, so a
                // racing timeout/disconnect cannot report failure after rename.
                guard let finished = takeFinishedPull(transferId: pull.transferId) else { return }
                let cont = finished.continuation
                finished.continuation = nil
                do {
                    try Self.publish(pull)
                    _ = sendPullControl(pull, op: .pullComplete)
                    let finalSize = max(pull.expectedTotalSize, pull.receivedBytes)
                    pull.onProgress?(RemoteFilePullProgress(
                        transferId: pull.transferId, remotePath: pull.remotePath,
                        localURL: pull.destinationURL, totalBytes: finalSize, receivedBytes: finalSize))
                    cont?.resume(returning: pull.destinationURL)
                } catch {
                    Self.cleanupPullFileOnIOQueue(pull)
                    _ = sendPullControl(pull, op: .pullCancel)
                    cont?.resume(throwing: RemoteFileBrowserError.localFileError(error.localizedDescription))
                }
            } catch {
                Self.cleanupPullFileOnIOQueue(pull)
                completePull(transferId: pull.transferId, result: .failure(RemoteFileBrowserError.localFileError(
                    error.localizedDescription
                )))
            }
        }
    }

    private func ensurePartFileOpenOnIOQueue(_ pull: PendingPull) throws {
        if pull.fileHandle != nil { return }
        let fm = FileManager.default
        let parentDir = pull.partURL.deletingLastPathComponent()
        try fm.createDirectory(at: parentDir, withIntermediateDirectories: true)
        if pull.resumeOffset > 0 {
            let values = try pull.partURL.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .fileSizeKey])
            guard values.isRegularFile == true, values.isSymbolicLink != true,
                  Int64(values.fileSize ?? -1) == pull.resumeOffset else {
                throw RemoteFileBrowserError.localFileError("Checkpoint changed")
            }
            let handle = try FileHandle(forWritingTo: pull.partURL)
            try handle.seek(toOffset: UInt64(pull.resumeOffset))
            pull.fileHandle = handle
            return
        }
        if fm.fileExists(atPath: pull.partURL.path) {
            try fm.removeItem(at: pull.partURL)
        }
        guard fm.createFile(atPath: pull.partURL.path, contents: nil) else {
            throw RemoteFileBrowserError.localFileError("无法创建临时文件：\(pull.partURL.lastPathComponent)")
        }
        pull.hasCreatedPartFile = true
        pull.fileHandle = try FileHandle(forWritingTo: pull.partURL)
    }

    private func sendPullControl(_ pull: PendingPull, op: FileOpKind, bytes: Int = 0) -> Bool {
        guard let frame = try? OpalCastFrame.fileOpRequest(.init(requestId: 0, op: op, path: "", newPath: String(bytes), transferId: Int(pull.transferId))) else { return false }
        return pull.sender(frame)
    }

    func failPull(transferId: UInt32, error: RemoteFileBrowserError) {
        let removed: PendingPull? = state.withLock { s in
            guard let pull = s.activePulls.removeValue(forKey: transferId), !pull.isFinished else {
                return nil
            }
            pull.isFinished = true
            s.pullRequestToTransfer.removeValue(forKey: pull.requestId)
            return pull
        }
        guard let removed else { return }
        _ = sendPullControl(removed, op: .pullCancel)
        removed.watchdogTask?.cancel()
        let cont = removed.continuation
        removed.continuation = nil
        pullIOQueue.async {
            let preserve: Bool
            switch error {
            case .notConnected, .requestTimedOut: preserve = removed.resumable
            default: preserve = false
            }
            Self.cleanupPullFileOnIOQueue(removed, preserve: preserve)
            cont?.resume(throwing: error)
        }
    }

    private func completePull(transferId: UInt32, result: Result<URL, Error>) {
        guard let removed = takeFinishedPull(transferId: transferId) else { return }
        if case .failure = result { _ = sendPullControl(removed, op: .pullCancel) }
        let cont = removed.continuation
        removed.continuation = nil
        cont?.resume(with: result)
    }

    private func takeFinishedPull(transferId: UInt32) -> PendingPull? {
        let removed: PendingPull? = state.withLock { s in
            guard let pull = s.activePulls.removeValue(forKey: transferId), !pull.isFinished else {
                return nil
            }
            pull.isFinished = true
            s.pullRequestToTransfer.removeValue(forKey: pull.requestId)
            return pull
        }
        removed?.watchdogTask?.cancel()
        return removed
    }

    static func cleanupPullFileOnIOQueue(_ pull: PendingPull, preserve: Bool = false) {
        if let handle = pull.fileHandle {
            do {
                try handle.close()
            } catch {
                logger.warning("Failed to close pull temp handle: \(error.localizedDescription, privacy: .public)")
            }
            pull.fileHandle = nil
        }
        if (!preserve || pull.receivedBytes == 0), pull.hasCreatedPartFile, FileManager.default.fileExists(atPath: pull.partURL.path) {
            do {
                try FileManager.default.removeItem(at: pull.partURL)
            } catch {
                logger.warning("Failed to remove pull temp file \(pull.partURL.lastPathComponent, privacy: .public): \(error.localizedDescription, privacy: .public)")
            }
        }
    }
}
