package io.github.lengsukq.opaldesk.daemon.stream;

import java.util.Collections;
import java.util.concurrent.Executor;

/** A queued request retains its original session and never resolves a replacement by ID. */
final class RemoteFileRequests {
    private final RemoteStreamServer server;
    private final RemoteFileManager fileManager;
    private final HostShareOffers hostShareOffers;
    private final Executor fileIoWorker;

    RemoteFileRequests(RemoteStreamServer server, RemoteFileManager files, HostShareOffers offers, Executor worker) {
        this.server = server;
        this.fileManager = files;
        this.hostShareOffers = offers;
        this.fileIoWorker = worker;
    }

    void dispatch(ActiveRemoteSession s, OpalCastProtocol.FileOpRequestMsg msg) {
        if (s == null || s.closed || msg == null) return;
        int sessionId = s.sessionId;
        if ("pull_credit".equals(msg.op) || "pull_cancel".equals(msg.op) || "pull_complete".equals(msg.op)) {
            if ("pull_credit".equals(msg.op)) {
                try { fileManager.creditPull(sessionId, msg.transferId, Integer.parseInt(msg.newPath)); }
                catch (NumberFormatException ignored) { }
            } else if ("pull_complete".equals(msg.op)) fileManager.completePull(sessionId, msg.transferId);
            else fileManager.cancelPull(sessionId, msg.transferId);
            return;
        }
        if ("pull".equals(msg.op) || "pull_resume".equals(msg.op)) {
            int transferId = msg.transferId != 0 ? msg.transferId : msg.requestId;
            RemoteFileManager.PullLease lease = fileManager.acquirePull(sessionId, transferId, server.authenticatedFileOwner(sessionId));
            if (lease == null) { rejectFileRequest(sessionId, msg, "File transfer limit reached"); return; }
            HostShareOffers.Offer offer = msg.path.startsWith(HostShareOffers.PREFIX) && s.companion
                    ? hostShareOffers.acquire(sessionId, msg.path) : null;
            if (msg.path.startsWith(HostShareOffers.PREFIX) && offer == null) {
                fileManager.releasePull(lease);
                rejectFileRequest(sessionId, msg, "File invitation unavailable"); return;
            }
            try {
                fileIoWorker.execute(() -> {
                    try {
                        if (offer == null) fileManager.pullPath(msg,
                                resp -> server.sendFileOpResponse(sessionId, resp),
                                chunk -> !s.closed && server.sendFilePullChunk(sessionId, chunk),
                                () -> s.closed, lease);
                        else fileManager.pullSource(msg, msg.path, offer.name, offer.size, offer.source::open,
                                () -> !offer.cancelled, resp -> server.sendFileOpResponse(sessionId, resp),
                                chunk -> !s.closed && server.sendFilePullChunk(sessionId, chunk),
                                () -> s.closed || offer.cancelled, lease);
                    } finally {
                        releasePull(offer, lease);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                releasePull(offer, lease);
                rejectFileRequest(sessionId, msg, "File service unavailable");
            }
            return;
        }
        if (msg.path.startsWith(HostShareOffers.PREFIX)) {
            rejectFileRequest(sessionId, msg, "File invitation is read-only"); return;
        }
        try {
            if ("upload_prepare".equals(msg.op)) {
                FileTransferReceiver receiver = s.fileReceiver;
                if (receiver == null) { rejectFileRequest(sessionId, msg, "File service unavailable"); return; }
                if (!receiver.registerPreparation(msg)) { rejectFileRequest(sessionId, msg, "Upload preparation busy"); return; }
                try {
                    fileIoWorker.execute(() -> {
                        try {
                            if (!s.closed) server.sendFileOpResponse(sessionId, receiver.prepareRegisteredUpload(msg));
                        } finally { receiver.abandonPreparation(msg); }
                    });
                } catch (java.util.concurrent.RejectedExecutionException rejected) {
                    receiver.abandonPreparation(msg);
                    throw rejected;
                }
                return;
            }
            fileIoWorker.execute(() -> fileManager.executeRequest(
                    msg,
                    resp -> server.sendFileOpResponse(sessionId, resp),
                    chunk -> !s.closed && server.sendFilePullChunk(sessionId, chunk),
                    () -> s.closed));
        } catch (java.util.concurrent.RejectedExecutionException e) {
            rejectFileRequest(sessionId, msg, "File service busy");
        }
    }

    private void releasePull(HostShareOffers.Offer offer, RemoteFileManager.PullLease lease) {
        try {
            if (offer != null) hostShareOffers.release(offer);
        } finally {
            fileManager.releasePull(lease);
        }
    }

    private void rejectFileRequest(int sessionId, OpalCastProtocol.FileOpRequestMsg msg, String reason) {
        server.sendFileOpResponse(sessionId, new OpalCastProtocol.FileOpResponseMsg(msg.requestId,
                msg.op, false, reason, msg.path, Collections.emptyList(), null, 0L, ""));
    }
}
