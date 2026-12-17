package io.github.lengsukq.opaldesk.diagnostics

/** The public code lookup path is deliberately separate from installation-bound responses. */
internal object FeedbackSync {
    data class Response(
        val verified: Map<String, FeedbackRemoteItem> = emptyMap(),
        val publicItems: Map<String, FeedbackRemoteItem> = emptyMap(),
        val error: String = "",
    ) {
        val outcome: FeedbackRefreshOutcome get() {
            val count = verified.size + publicItems.size
            return FeedbackRefreshOutcome(error.isEmpty() || count > 0, count, message = error)
        }

        fun applyTo(current: List<FeedbackRecord>, now: Long): List<FeedbackRecord> {
            var next = FeedbackHistoryLogic.mergeRemoteStatuses(current, verified, now)
            for ((key, item) in publicItems) {
                // A lookup removed while the request was running must not be resurrected.
                if (next.any { it.eventId == key && !it.owned }) {
                    next = FeedbackHistoryLogic.upsertLookedUpRecord(next, item, now)
                }
            }
            return next
        }
    }

    fun fetch(
        endpoint: String,
        records: List<FeedbackRecord>,
        force: Boolean,
        installationId: () -> String,
        allowLocalhostForTests: Boolean = false,
    ): Response {
        val targets = if (force) records.filter { it.owned } else FeedbackHistoryLogic.pending(records)
        val verified = mutableMapOf<String, FeedbackRemoteItem>()
        val publicItems = mutableMapOf<String, FeedbackRemoteItem>()
        var error = ""
        for (chunk in targets.chunked(FeedbackHistoryLogic.MAX_BATCH_QUERY_IDS)) {
            val ids = FeedbackHistoryLogic.selectEventIdsForBatchQuery(chunk)
            when (val result = FeedbackStatusClient.fetchBatchStatuses(
                endpoint, installationId(), ids, allowLocalhostForTests,
            )) {
                is FeedbackBatchSyncResult.Success -> verified.putAll(result.items)
                is FeedbackBatchSyncResult.Failure -> {
                    error = result.reason
                    break
                }
            }
        }
        if (force && error.isEmpty()) {
            for (record in records.filterNot { it.owned }.take(5)) {
                when (val result = FeedbackStatusClient.lookupByShortCode(
                    endpoint, record.shortCode, allowLocalhostForTests,
                )) {
                    is FeedbackLookupSyncResult.Found -> publicItems[record.eventId] = result.item
                    is FeedbackLookupSyncResult.Failure -> error = result.reason
                    FeedbackLookupSyncResult.NotFound -> Unit
                }
            }
        }
        return Response(verified, publicItems, error)
    }
}
