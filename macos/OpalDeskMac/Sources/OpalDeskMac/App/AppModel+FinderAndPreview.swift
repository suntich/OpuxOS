import AppKit
import CryptoKit
import Foundation
import OpalDeskCore
import os

extension AppModel {
    // MARK: - Native Finder WebDAV Volume Mount

    public func toggleFinderMount() {
        ensureFileDeviceSelection()
        guard let id = fileDeviceFingerprint, !finderUnmountingDevices.contains(id) else { return }
        if finderMountState.isMounted {
            Task { await unmountFinderDevice(id, showToastOnSuccess: true) }
            return
        }
        guard finderMountState != .mounting else { return }
        guard let channel = deviceFileChannel, channel.isConnected,
              channel.fingerprint == id, let manager = deviceFinderMounts.manager(for: id),
              finderMountTasks[id] == nil else {
            let msg = OpalL10n.text("app.files.mount_disconnected")
            fileBrowserError = msg
            showToast(msg)
            return
        }

        let targetDeviceName = channel.deviceName
        let browserClient = channel.client
        let backend = CompanionRemoteFileSystemBackend(browserClient: browserClient) { [weak self] localURL, toRemoteDirectory, remoteFileName in
            guard let self else { throw RemoteFileSystemError.ioError(OpalL10n.text("app.files.session_closed")) }
            guard let remotePath = FileBrowserPresentation.joining(base: toRemoteDirectory, name: remoteFileName) else {
                throw RemoteFileSystemError.invalidPath("\(toRemoteDirectory)/\(remoteFileName)")
            }
            _ = try await self.uploadFileAwaitingAck(
                url: localURL,
                remoteFileNameOverride: remotePath,
                channel: channel,
                trackAsApkUpload: false,
                onProgress: { _ in }
            )
        }

        finderMountChannels[id] = channel
        finderMountState = .mounting
        manager.setOnStateChanged { [weak self] _ in
            Task { @MainActor [weak self] in
                guard self?.fileDeviceFingerprint == id else { return }
                self?.refreshSelectedFinderMountState()
            }
        }
        finderMountTasks[id] = Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                self.finderMountTasks.removeValue(forKey: id)
                if !manager.currentState.isMounted, self.finderMountChannels[id] === channel {
                    self.finderMountChannels.removeValue(forKey: id)
                }
                self.refreshSelectedFinderMountState()
            }
            do {
                await self.finderRecoveryTask?.value
                try Task.checkCancellation()
                guard channel.isConnected else { throw RemoteFileBrowserError.notConnected }
                let mountPoint = try await manager.mount(
                    deviceName: targetDeviceName,
                    backend: backend,
                    rootPath: "/sdcard"
                )
                guard !Task.isCancelled, channel.isConnected else {
                    await manager.unmount()
                    return
                }
                guard self.fileDeviceFingerprint == id else { return }
                NSWorkspace.shared.selectFile(nil, inFileViewerRootedAtPath: mountPoint.path)
                self.showToast(
                    OpalL10n.format("app.files.mounted_fmt", targetDeviceName),
                    durationSeconds: 5.0,
                    actionTitle: OpalL10n.text("common.open_finder"),
                    revealURL: mountPoint
                )
            } catch is CancellationError {
                // The device-scoped unmount operation owns cleanup.
            } catch {
                OpalDeskLog.file.error("Finder WebDAV mount failed: \(error.localizedDescription, privacy: .public)")
                if self.fileDeviceFingerprint == id {
                    self.fileBrowserError = error.localizedDescription
                    self.showToast(error.localizedDescription)
                }
            }
        }
    }

    public func openMountedFinderVolume() {
        guard let id = fileDeviceFingerprint,
              let mountPoint = deviceFinderMounts.existing(id)?.currentState.mountPoint else { return }
        NSWorkspace.shared.selectFile(nil, inFileViewerRootedAtPath: mountPoint.path)
    }

    public func unmountFinderIfNeeded(showToastOnSuccess: Bool = false) async {
        guard let id = fileDeviceFingerprint else { return }
        await unmountFinderDevice(id, showToastOnSuccess: showToastOnSuccess)
    }

    func refreshSelectedFinderMountState() {
        guard let id = fileDeviceFingerprint else {
            finderMountState = .unmounted
            return
        }
        if finderUnmountingDevices.contains(id) || finderMountTasks[id] != nil {
            finderMountState = .mounting
        } else {
            finderMountState = deviceFinderMounts.existing(id)?.currentState ?? .unmounted
        }
    }

    func retireDisconnectedFinderMounts() {
        for (id, channel) in finderMountChannels where !channel.isConnected {
            guard !finderUnmountingDevices.contains(id) else { continue }
            Task { @MainActor [weak self] in
                guard let self, self.finderMountChannels[id] === channel, !channel.isConnected else { return }
                await self.unmountFinderDevice(id, showToastOnSuccess: false)
            }
        }
    }

    private func unmountFinderDevice(_ id: String, showToastOnSuccess: Bool) async {
        guard let manager = deviceFinderMounts.existing(id),
              finderUnmountingDevices.insert(id).inserted else { return }
        refreshSelectedFinderMountState()
        let task = finderMountTasks[id]
        task?.cancel()
        await task?.value
        await manager.unmount()
        finderMountChannels.removeValue(forKey: id)
        finderUnmountingDevices.remove(id)
        refreshSelectedFinderMountState()
        if showToastOnSuccess && fileDeviceFingerprint == id {
            showToast(OpalL10n.text("app.files.unmounted"))
        }
    }

    /// Non-blocking unmount invoked during `cleanupOnTerminate()` so `@MainActor` never stalls on exit,
    /// covering both `.mounted` and in-flight `.mounting` states.
    func detachFinderUnmountIfNeeded() {
        finderMountState = .unmounted
        for task in finderMountTasks.values { task.cancel() }
        deviceFinderMounts.detachAll()
    }

    // MARK: - Quick Look Bounded Temp Cache & Preview

    /// Downloads a remote non-directory file into a bounded temporary cache (`OpalDeskQuickLook`) keyed by
    /// `device + path + sizeBytes + modifiedAtMs` so repeated Spacebar Quick Look previews open instantaneously.
    public func downloadForQuickLook(_ item: RemoteFileItem) async throws -> URL {
        guard let channel = deviceFileChannel else { throw RemoteFileBrowserError.notConnected }
        return try await downloadForQuickLook(item, channel: channel)
    }

    private func downloadForQuickLook(_ item: RemoteFileItem, channel: DeviceFileChannel) async throws -> URL {
        guard !item.isDirectory else {
            throw RemoteFileBrowserError.localFileError(OpalL10n.text("app.files.quicklook_folder"))
        }
        try Task.checkCancellation()
        guard channel.isConnected, !channel.fingerprint.isEmpty else {
            throw RemoteFileBrowserError.notConnected
        }

        let cacheRoot = Self.quickLookCacheRootURL()
        let keyHash = Self.quickLookCacheKey(for: item, device: channel.fingerprint)
        let entryDir = cacheRoot.appendingPathComponent(keyHash, isDirectory: true)
        let safeName = RemoteFilePromiseDelegate.sanitizedFileName(item.name)
        let destinationURL = entryDir.appendingPathComponent(safeName)

        let fm = FileManager.default
        if fm.fileExists(atPath: destinationURL.path) {
            let existingSize = Int64((try? destinationURL.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? -1)
            if item.sizeBytes <= 0 || existingSize == item.sizeBytes {
                try? fm.setAttributes([.modificationDate: Date()], ofItemAtPath: entryDir.path)
                return destinationURL
            }
        }

        try fm.createDirectory(at: entryDir, withIntermediateDirectories: true)
        let savedURL = try await channel.client.pullFile(
            remotePath: item.path,
            toLocalURL: destinationURL
        )
        try? fm.setAttributes([.modificationDate: Date()], ofItemAtPath: entryDir.path)
        Task.detached(priority: .utility) {
            AppModel.pruneQuickLookCacheIfNeeded(cacheRoot: cacheRoot, keepingDirName: keyHash)
        }
        return savedURL
    }

    public func previewRemoteItemWithQuickLook(_ item: RemoteFileItem) {
        guard !item.isDirectory, let channel = deviceFileChannel, channel.isConnected else { return }
        quickLookDownloadTask?.cancel()
        let requestID = UUID()
        quickLookRequestID = requestID
        quickLookLoadingPath = item.path

        quickLookDownloadTask = Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                if self.quickLookRequestID == requestID {
                    self.quickLookRequestID = nil
                    self.quickLookLoadingPath = nil
                }
            }
            do {
                try Task.checkCancellation()
                guard self.deviceFileChannel === channel else { return }
                let localURL = try await self.downloadForQuickLook(item, channel: channel)
                guard !Task.isCancelled, self.quickLookRequestID == requestID,
                      self.deviceFileChannel === channel else { return }
                self.quickLookCoordinator.togglePreview(url: localURL)
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.quickLookRequestID == requestID else { return }
                OpalDeskLog.file.warning("Quick Look download failed for \(item.path, privacy: .public): \(error.localizedDescription, privacy: .public)")
                self.showToast(OpalL10n.format("app.files.quicklook_failed_fmt", error.localizedDescription))
            }
        }
    }

    /// Streams a remote file into the bounded LRU temp cache (instant hit on repeat opens) and launches
    /// it directly with macOS's default application without cluttering the user's Downloads folder.
    public func openRemoteItemDirectly(_ item: RemoteFileItem) {
        guard !item.isDirectory, let channel = deviceFileChannel, channel.isConnected else { return }
        quickLookDownloadTask?.cancel()
        let requestID = UUID()
        quickLookRequestID = requestID
        quickLookLoadingPath = item.path

        quickLookDownloadTask = Task { @MainActor [weak self] in
            guard let self else { return }
            defer {
                if self.quickLookRequestID == requestID {
                    self.quickLookRequestID = nil
                    self.quickLookLoadingPath = nil
                }
            }
            do {
                try Task.checkCancellation()
                guard self.deviceFileChannel === channel else { return }
                let localURL = try await self.downloadForQuickLook(item, channel: channel)
                guard !Task.isCancelled, self.quickLookRequestID == requestID,
                      self.deviceFileChannel === channel else { return }
                let opened = NSWorkspace.shared.open(localURL)
                if !opened {
                    self.quickLookCoordinator.togglePreview(url: localURL)
                }
                self.showToast(OpalL10n.format("app.files.direct_opened_fmt", item.name), revealURL: localURL)
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.quickLookRequestID == requestID else { return }
                OpalDeskLog.file.warning("Direct open failed for \(item.path, privacy: .public): \(error.localizedDescription, privacy: .public)")
                self.showToast(OpalL10n.format("app.files.direct_open_failed_fmt", error.localizedDescription))
            }
        }
    }

    static func purgeQuickLookCache() {
        let root = quickLookCacheRootURL()
        if FileManager.default.fileExists(atPath: root.path) {
            try? FileManager.default.removeItem(at: root)
        }
    }

    private nonisolated static func quickLookCacheRootURL() -> URL {
        FileManager.default.temporaryDirectory
            .appendingPathComponent("OpalDeskQuickLook", isDirectory: true)
    }

    private static func quickLookCacheKey(for item: RemoteFileItem, device: String) -> String {
        let raw = "\(device)|\(item.path)|\(item.sizeBytes)|\(item.modifiedAtMs)"
        let digest = SHA256.hash(data: Data(raw.utf8))
        return digest.prefix(8).map { String(format: "%02x", $0) }.joined()
    }

    private nonisolated static func pruneQuickLookCacheIfNeeded(cacheRoot: URL, keepingDirName: String) {
        let fm = FileManager.default
        guard let entries = try? fm.contentsOfDirectory(
            at: cacheRoot,
            includingPropertiesForKeys: [.isDirectoryKey, .contentModificationDateKey],
            options: []
        ) else { return }

        struct EntryStat {
            let url: URL
            let modifiedAt: Date
            let bytes: Int64
        }

        var stats: [EntryStat] = []
        var totalBytes: Int64 = 0
        for entry in entries {
            let modDate = (try? entry.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
            var dirBytes: Int64 = 0
            if let children = try? fm.contentsOfDirectory(at: entry, includingPropertiesForKeys: [.fileSizeKey], options: []) {
                for child in children {
                    dirBytes += Int64((try? child.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
                }
            }
            totalBytes += dirBytes
            stats.append(EntryStat(url: entry, modifiedAt: modDate, bytes: dirBytes))
        }

        guard stats.count > FileBrowserTuning.maxQuickLookCacheEntries
            || totalBytes > FileBrowserTuning.maxQuickLookCacheBytes
        else {
            return
        }

        let sortedOldestFirst = stats.sorted { $0.modifiedAt < $1.modifiedAt }
        var remainingCount = stats.count
        var remainingBytes = totalBytes
        for stat in sortedOldestFirst {
            if stat.url.lastPathComponent == keepingDirName { continue }
            if remainingCount <= FileBrowserTuning.maxQuickLookCacheEntries
                && remainingBytes <= FileBrowserTuning.maxQuickLookCacheBytes
            {
                break
            }
            try? fm.removeItem(at: stat.url)
            remainingCount -= 1
            remainingBytes -= stat.bytes
        }
    }
}
