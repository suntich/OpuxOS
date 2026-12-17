// Static dialog markup must exist before the app binds controls or translates labels.
export const castDialogs = String.raw`
  <!-- Desktop Companion TOFU Certificate Fingerprint Verification Modal -->
  <div id="tofuModalOverlay" class="stage-overlay" hidden>
    <div class="overlay-card glass-surface tofu-card">
      <h2 id="tofuModalTitle" data-i18n="tofu.titleFirst">Verify Phone Certificate Fingerprint</h2>
      <p id="tofuModalDesc">Verify the SHA-256 fingerprint below matches your phone.</p>
      <div id="tofuMdnsBadge" class="status-pill mono" hidden></div>
      <div class="tofu-fp-box">
        <span class="tofu-fp-label" data-i18n="tofu.fpLabel">SHA-256 Certificate Fingerprint</span>
        <code id="tofuShortFp" class="tofu-short-code mono">----</code>
        <code id="tofuFullFp" class="tofu-full-code mono"></code>
      </div>
      <div class="cta-row tofu-actions">
        <button id="tofuApproveBtn" type="button" class="primary-btn" data-i18n="tofu.approveBtn">Trust &amp; Connect</button>
        <button id="tofuRejectBtn" type="button" class="ghost-btn" data-i18n="common.cancel">Cancel</button>
      </div>
    </div>
  </div>

  <!-- Lobby Remote App Picker Modal (Lightweight app_catalog, no full desktop needed) -->
  <div id="lobbyAppsModalOverlay" class="stage-overlay" hidden>
    <div class="overlay-card glass-surface modal-wide">
      <div class="pop-head">
        <div class="standalone-history-title-group">
          <strong id="lobbyAppsModalTitle" data-i18n="standalone.modalTitle">Select Standalone Window App</strong>
          <span id="lobbyAppsQuotaBadge" class="status-pill mono">0/3</span>
        </div>
        <div class="standalone-history-actions">
          <button id="lobbyAppsSortBtn" type="button" class="mini-btn" data-i18n="standalone.sortRecent">Recent</button>
          <button id="closeLobbyAppsModalBtn" type="button" class="mini-btn" data-i18n="common.close">Close</button>
        </div>
      </div>
      <p id="lobbyAppsStatusText" class="hint-text modal-status-line" data-i18n="standalone.modalStatusLoading">Connecting to phone to load app list…</p>
      <div id="lobbyAppsHistoryWrap" class="pop-history-wrap" hidden>
        <div class="pop-history-head" data-i18n="standalone.historyTitle">Recent Standalone Windows</div>
        <div id="lobbyAppsHistoryList" class="pop-history-chips"></div>
      </div>
      <input id="lobbyAppSearchInput" type="search" class="diag-search-input" data-i18n-placeholder="standalone.searchPlaceholder" placeholder="Search app name or package…" autocomplete="off" />
      <div id="lobbyAppsList" class="apps-list modal-apps-list"></div>
    </div>
  </div>

  <!-- Secondary Confirmation Modal when Standalone App Window is Already Open -->
  <div id="reloadStandaloneModalOverlay" class="stage-overlay" hidden>
    <div class="overlay-card glass-surface reload-card">
      <h2 id="reloadModalTitle" data-i18n="standalone.reloadTitle">Standalone Window Already Open</h2>
      <p id="reloadModalDesc" data-i18n="standalone.reloadDesc">This app is already running in a Standalone Window. Reload the window and app, or focus the existing window.</p>
      <div class="reload-actions">
        <button id="reloadConfirmBtn" type="button" class="primary-btn full" data-i18n="standalone.reloadConfirmBtn">Reload Window + App</button>
        <button id="reloadFocusBtn" type="button" class="ghost-btn full" data-i18n="standalone.reloadFocusBtn">Focus Existing Window</button>
        <button id="reloadCancelBtn" type="button" class="text-btn" data-i18n="common.cancel">Cancel</button>
      </div>
    </div>
  </div>

  <!-- Manual Issue / Feature Request Feedback Modal -->
  <div id="feedbackModalOverlay" class="stage-overlay" hidden>
    <div class="overlay-card glass-surface modal-wide feedback-modal-card">
      <div class="pop-head">
        <strong id="fbModalTitle" data-i18n="diag.modalTitle">Report Issue / Feature Request</strong>
        <span id="fbModalQuotaPill" class="status-pill mono">5/5</span>
      </div>

      <div class="segmented-bar compact-seg" role="tablist">
        <button id="fbKindBugBtn" type="button" class="seg-btn active" role="tab" aria-selected="true" data-i18n="diag.kindBug">Report Issue</button>
        <button id="fbKindFeatureBtn" type="button" class="seg-btn" role="tab" aria-selected="false" data-i18n="diag.kindFeature">Feature Request</button>
      </div>

      <div id="fbConfigWarnBox" class="alert-banner warn" hidden></div>

      <div class="fb-form-fields">
        <label class="field">
          <span data-i18n="diag.reporterLabel">Name / Nickname (Optional)</span>
          <input id="fbReporterInput" type="text" maxlength="64" data-i18n-placeholder="diag.reporterPlaceholder" placeholder="e.g. your handle for follow-up" autocomplete="off" />
        </label>
        <label class="field">
          <span id="fbDescLabel" data-i18n="diag.descBugLabel">Issue Description &amp; Steps</span>
          <textarea id="fbDescInput" rows="4" maxlength="2000" data-i18n-placeholder="diag.descBugPlaceholder" placeholder="Describe the issue, phone model, connection type (Wi-Fi / USB), and steps to reproduce…"></textarea>
        </label>
        <label class="switch-row">
          <input id="fbIncludeLogsCheck" type="checkbox" checked />
          <span id="fbIncludeLogsLabel" data-i18n="diag.includeLogsLabel">Attach sanitized client logs (GZIP compressed, no screenshots; unchecking keeps local logs)</span>
        </label>
      </div>

      <div id="fbModalErrorBox" class="alert-banner danger" hidden></div>

      <div id="fbSuccessBox" class="alert-banner info fb-success-box" hidden>
        <div class="banner-body">
          <strong id="fbSuccessTitle"></strong>
          <p id="fbSuccessDetail"></p>
        </div>
        <button id="fbCopyCodeBtn" type="button" class="primary-btn compact" data-i18n="diag.copyCodeBtn">Copy Code</button>
      </div>

      <div class="cta-row modal-footer-actions">
        <button id="fbCancelBtn" type="button" class="ghost-btn" data-i18n="common.close">Close</button>
        <button id="fbSubmitBtn" type="button" class="primary-btn" data-i18n="diag.submitBtn">Submit Feedback</button>
      </div>
    </div>
  </div>

  <!-- Bidirectional File Manager, 3-Tab Storage Analyzer & Wireless APK Installer Modal -->
  <div id="fileManagerOverlay" class="stage-overlay" hidden>
    <div class="overlay-card glass-surface fm-modal-card">
      <div class="pop-head">
        <div class="standalone-history-title-group">
          <strong data-i18n="fm.modalTitle">Phone Files, Storage Analyzer &amp; Wireless APK</strong>
          <span id="fmDeviceLabel" class="hint-text"></span>
        </div>
        <div class="standalone-history-actions">
          <button id="fmTransfersBtn" type="button" class="mini-btn" data-i18n="fm.taskTitle">Transfers</button>
          <button id="closeFileManagerBtn" type="button" class="mini-btn" data-i18n="common.close">Close</button>
        </div>
      </div>

      <div class="segmented-bar three-tabs compact-seg" role="tablist">
        <button id="fmTabFilesBtn" type="button" class="seg-btn active" role="tab" data-i18n="fm.tabFiles">Phone Files</button>
        <button id="fmTabStorageBtn" type="button" class="seg-btn" role="tab" data-i18n="fm.tabStorage">Storage Analyzer</button>
        <button id="fmTabApkBtn" type="button" class="seg-btn" role="tab" data-i18n="fm.tabApk">Wireless APK</button>
      </div>

      <div id="fmStatusBanner" class="fm-status-banner" hidden></div>

      <!-- Sub-pane 1: Remote File Explorer -->
      <div id="fmFilesPane" class="fm-pane">
        <div class="fm-toolbar">
          <div id="fmQuickNavList" class="fm-quick-nav"></div>
          <div class="fm-path-bar">
            <button id="fmUpBtn" type="button" class="mini-btn" data-i18n="fm.upBtn" data-i18n-title="fm.upTitle" title="Parent directory">↑ Up</button>
            <div id="fmBreadcrumbs" class="fm-breadcrumbs"></div>
          </div>
          <div class="fm-controls-row">
            <input id="fmSearchInput" type="search" class="fm-search-input" data-i18n-placeholder="fm.searchPlaceholder" placeholder="Filter current folder…" autocomplete="off" />
            <select id="fmSortSelect" class="fm-sort-select">
              <option value="name:asc" data-i18n="fm.sortNameAsc">Name ↑</option>
              <option value="size:desc" data-i18n="fm.sortSizeDesc">Size ↓</option>
              <option value="modified:desc" data-i18n="fm.sortModDesc">Modified ↓</option>
            </select>
            <select id="fmDirectOpenSelect" class="fm-sort-select" data-i18n-title="fm.directOpenTitle" title="Direct-open small files size threshold"></select>
            <button id="fmViewToggleBtn" type="button" class="mini-btn" data-i18n="fm.viewGrid">Grid</button>
            <button id="fmUploadBtn" type="button" class="mini-btn" data-i18n="fm.uploadBtn">Upload</button>
            <button id="fmMkdirBtn" type="button" class="mini-btn" data-i18n="fm.mkdirBtn">New Folder</button>
            <button id="fmRefreshBtn" type="button" class="mini-btn" data-i18n="fm.refreshBtn">Refresh</button>
            <input id="fmUploadInput" type="file" multiple hidden />
          </div>
          <div id="fmBatchBar" class="fm-batch-bar" hidden>
            <span id="fmSelectedCount" class="small-muted">0 selected</span>
            <div class="standalone-history-actions">
              <button id="fmBatchDownloadBtn" type="button" class="btn-pill small primary" data-i18n="fm.batchDownloadBtn">Download Selected</button>
              <button id="fmBatchDeleteBtn" type="button" class="btn-pill small danger-ghost" data-i18n="fm.batchDeleteBtn">Delete Selected</button>
            </div>
          </div>
        </div>
        <div id="fmEntriesWrap" class="fm-entries-wrap"></div>
      </div>

      <!-- Sub-pane 2: 3-Tab Storage Space Analyzer -->
      <div id="fmStoragePane" class="fm-pane" hidden>
        <div class="fm-storage-top">
          <div id="fmStorageOverview" class="fm-storage-overview"></div>
          <button id="fmRescanStorageBtn" type="button" class="mini-btn" data-i18n="fm.rescanBtn">Rescan</button>
        </div>
        <div class="segmented-bar three-tabs compact-seg">
          <button id="fmSubCategoriesBtn" type="button" class="seg-btn active" data-i18n="fm.subCategories">Categories &amp; Large Files</button>
          <button id="fmSubFoldersBtn" type="button" class="seg-btn" data-i18n="fm.subFolders">Top 25 Folders</button>
          <button id="fmSubAppsBtn" type="button" class="seg-btn" data-i18n="fm.subApps">App Storage</button>
        </div>
        <div id="fmStorageBody" class="fm-storage-body"></div>
      </div>

      <!-- Sub-pane 3: Wireless APK Installer -->
      <div id="fmApkPane" class="fm-pane" hidden>
        <div id="fmApkDropzone" class="fm-apk-dropzone">
          <div class="fm-apk-icon">📦</div>
          <strong data-i18n="fm.apkDropTitle">Drop APK package here, or click below to choose a file</strong>
          <p class="hint-text" data-i18n="fm.apkDropHint">Supports standard .apk and split bundles (.apks / .apkm / .xapk) via encrypted direct upload &amp; silent install.</p>
          <div class="fm-apk-options">
            <label class="switch-row compact-switch">
              <input id="fmApkReplaceCheck" type="checkbox" checked />
              <span data-i18n="fm.apkReplaceLabel">Replace existing app (-r)</span>
            </label>
            <label class="switch-row compact-switch">
              <input id="fmApkDowngradeCheck" type="checkbox" />
              <span data-i18n="fm.apkDowngradeLabel">Allow downgrade (-d)</span>
            </label>
          </div>
          <button id="fmPickApkBtn" type="button" class="primary-btn compact" data-i18n="fm.apkPickBtn">Choose APK / APKS / XAPK</button>
          <input id="fmApkFileInput" type="file" accept=".apk,.apks,.apkm,.xapk" hidden />
        </div>
        <div id="fmApkProgressCard" class="fm-apk-progress-card" hidden>
          <div class="fm-apk-stage" id="fmApkStageText" data-i18n="fm.apkPreparing">Preparing…</div>
          <div class="fm-storage-bar-track">
            <div id="fmApkProgressFill" class="fm-storage-bar-fill" style="width:0%"></div>
          </div>
          <div class="small-muted mono" id="fmApkDetailText"></div>
        </div>
      </div>
    </div>
  </div>

  <!-- File Image Preview Lightbox -->
  <dialog id="companionClipboardDialog" class="glass-surface fm-transfer-dialog">
    <div class="pop-head">
      <strong id="companionClipboardName"></strong>
      <button id="companionClipboardClose" type="button" class="mini-btn" data-i18n="common.close">Close</button>
    </div>
    <p class="hint-text" data-i18n="companion.clipboardHint">Text is copied or sent only when you choose an action.</p>
    <textarea id="companionClipboardText" rows="6" maxlength="262144" style="width:100%;box-sizing:border-box"></textarea>
    <div class="standalone-history-actions">
      <button id="companionClipboardReceive" type="button" class="mini-btn" data-i18n="companion.clipboardReceive">Copy remote text</button>
      <button id="companionClipboardSend" type="button" class="mini-btn" data-i18n="companion.clipboardSend">Send text</button>
      <button id="companionClipboardReceiveImage" type="button" class="mini-btn" data-i18n="companion.clipboardReceiveImage">Copy remote PNG</button>
      <button id="companionClipboardSendImage" type="button" class="mini-btn" data-i18n="companion.clipboardSendImage">Select PNG to send</button>
      <input id="companionClipboardImageInput" type="file" accept="image/png" hidden />
    </div>
  </dialog>
  <dialog id="feedbackReplyDialog" class="glass-surface fm-transfer-dialog" aria-labelledby="feedbackReplyTitle">
    <div class="pop-head">
      <strong id="feedbackReplyTitle"></strong>
      <form method="dialog"><button type="submit" class="mini-btn" data-i18n="common.close">Close</button></form>
    </div>
    <p id="feedbackReplySummary" class="fb-record-summary"></p>
    <div id="feedbackReplyNote" class="fb-reply-callout"></div>
  </dialog>
  <dialog id="fmTransferDialog" class="glass-surface fm-transfer-dialog">
    <div class="pop-head">
      <strong data-i18n="fm.taskTitle">Transfers</strong>
      <button id="fmTransferDialogClose" type="button" class="mini-btn" data-i18n="common.close">Close</button>
    </div>
    <p class="hint-text" data-i18n="fm.taskHint">Reconnect the original device to retry. For uploads, select the original file. Removing a record does not delete files.</p>
    <div id="fmTransferList" class="fm-transfer-list"></div>
    <input id="fmTransferRetryInput" type="file" hidden />
  </dialog>

  <div id="fmPreviewOverlay" class="stage-overlay" hidden>
    <div class="overlay-card glass-surface fm-preview-card">
      <div class="pop-head">
        <strong id="fmPreviewTitle" data-i18n="fm.previewTitle">Image Preview</strong>
        <button id="fmPreviewCloseBtn" type="button" class="mini-btn" data-i18n="common.close">Close</button>
      </div>
      <img id="fmPreviewImg" class="fm-preview-img" alt="preview" />
    </div>
  </div>

  <!-- T9 Quick Dialer Modal -->
  <div id="dialerModalOverlay" class="stage-overlay" hidden>
    <div class="overlay-card glass-surface dialer-card">
      <div class="pop-head">
        <strong data-i18n="companion.dialerTitle">Quick Dialer</strong>
        <button id="closeDialerModalBtn" type="button" class="mini-btn" data-i18n="common.close">Close</button>
      </div>
      <p id="dialerDeviceScope" class="hint-text" hidden></p>
      <div class="dialer-input-row">
        <input id="dialerNumberInput" type="tel" class="dialer-input mono" data-i18n-placeholder="companion.dialerPlaceholder" placeholder="Enter number or tap keypad" autocomplete="off" />
        <button id="dialerBackspaceBtn" type="button" class="mini-btn" data-i18n-title="companion.dialerBackspaceTitle" title="Backspace">⌫</button>
      </div>
      <div id="dialerKeypadGrid" class="dialer-keypad-grid"></div>
      <button id="dialerCallBtn" type="button" class="primary-btn full" data-i18n="companion.dialerCallBtn">Dial on Phone</button>
    </div>
  </div>

  <!-- Web Browser Fallback Floating Call Control HUD (Tauri uses native non-focus-stealing call-hud window) -->
  <div id="webCallHud" class="web-call-hud glass-surface" hidden>
    <div class="web-call-hud-top">
      <div>
        <strong id="webCallHudCaller" data-i18n="call.incoming">Call</strong>
        <div id="webCallHudSub" class="small-muted mono" data-i18n="call.ringing">Incoming Call</div>
      </div>
      <button id="webCallHudDismissBtn" type="button" class="mini-btn" data-i18n="call.dismissBtn" data-i18n-title="call.dismissTitle" title="Temporarily hide Call HUD without hanging up">Hide</button>
    </div>
    <div class="web-call-hud-actions">
      <button id="webCallHudAnswerBtn" type="button" class="btn-pill small emerald" data-i18n="call.answerBtn">Answer</button>
      <button id="webCallHudRejectBtn" type="button" class="btn-pill small danger" data-i18n="call.rejectBtn">Decline</button>
      <button id="webCallHudMuteBtn" type="button" class="btn-pill small" data-i18n="call.muteBtn" hidden>Mute</button>
      <button id="webCallHudSpeakerBtn" type="button" class="btn-pill small" data-i18n="call.speakerBtn" hidden>Speaker</button>
      <button id="webCallHudHangupBtn" type="button" class="btn-pill small danger" data-i18n="call.hangupBtn" hidden>Hang Up</button>
    </div>
  </div>
`;

// The entry point imports this module first, before workspace observers run.
if (typeof document !== 'undefined') {
  document.body.insertAdjacentHTML('beforeend', castDialogs);
}
