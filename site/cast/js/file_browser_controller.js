/**
 * OpalDesk Remote File Manager, 3-Tab Storage Analyzer & Wireless APK Installer UI Controller.
 * Shared across Windows Tauri Desktop (streaming disk writes + Explorer reveal + local quick preview)
 * and Web browsers (Blob download + inline image preview).
 */

import {
  DEFAULT_REMOTE_ROOT,
  DEFAULT_DIRECT_OPEN_MAX_MB,
  normalizeRemotePath,
  getParentRemotePath,
  formatBytes,
  sanitizeDirectOpenMaxMb,
  sortRemoteEntries,
} from './file_browser_client.js';
import { TransferTaskStore, taskRoute } from './transfer_task_store.js';
import { TransferConcurrency } from './transfer_concurrency.js';
import { NativeFileWorkspaceHub } from './native_file_workspace.js';
import { t } from './i18n.js';
import {
  renderDirectOpenSelect,
  renderStatusBanner,
  renderQuickNavList,
  renderBreadcrumbsBar,
  renderEntriesList,
} from './file_browser_view.js';
import { FileBrowserOperations, UPLOAD_TTL } from './file_browser_operations.js';

const STORAGE_DIRECT_OPEN_MAX_MB = 'opaldesk-direct-open-max-mb-v1';
const UPLOAD_JOBS_KEY = 'opalcast-upload-jobs-v2';

const $ = (id) => document.getElementById(id);

export class OpalFileBrowserController extends FileBrowserOperations {
  constructor({ app, client, scope = null, shared = null }) {
    super();
    this.scope = scope;
    this.el = id => scope ? scope.querySelector(`[data-file-control="${id}"]`) : $(id);
    this.deviceWindows = scope ? null : new Map();
    this.windowOwner = shared;
    this.app = app;
    this.client = client;

    this.activeTab = 'files'; // 'files' | 'storage' | 'apk'
    this.storageSubTab = 'categories'; // 'categories' | 'folders' | 'apps'
    this.currentPath = DEFAULT_REMOTE_ROOT;
    this.entries = [];
    this.selectedPaths = new Set();
    this.sortBy = 'name';
    this.sortDir = 'asc';
    this.viewMode = 'list'; // 'list' | 'grid'
    this.searchQuery = '';
    this.loading = false;

    this.storageSummary = null;
    this.storageLoading = false;
    this.thumbnailCache = new Map();
    this.tempOpenCache = new Map(); // cacheKey -> local temp path (desktop)
    this.directOpenMaxMb = this._loadLocalDirectOpenMaxMb();
    this.activeTransferNote = '';
    this.apkInstallBusy = false;
    this.route = null;
    this.activeOperations = 0;
    this.downloadCheckpoints = shared?.downloadCheckpoints ?? new Map();
    this.uploadCheckpoints = shared?.uploadCheckpoints ?? this.loadUploadCheckpoints();
    this.directoryGeneration = 0;
    this.transferTasks = shared?.transferTasks ?? new TransferTaskStore({ onChange: () => this.renderTransferTasks() });
    this.transferConcurrency = shared?.transferConcurrency ?? new TransferConcurrency();
    this.nativeFileHub = scope ? null : new NativeFileWorkspaceHub({
      app,
      tasks: fingerprint => this.transferTasks.list().filter(row => row.fingerprint === fingerprint),
      transfer: (method, route, value, directory, status, retryTask) =>
        this.runNativeFileOperation(method, route, value, directory, status, retryTask),
    });
    // A multi-step operation (e.g. upload then install) keeps its client for
    // the entire lifetime, including native file dialogs and batch gaps.
    for (const name of [
      'refreshCurrentDir', '_populateGridThumbnail', 'previewImage', 'openEntryDirectly',
      'downloadEntry', 'downloadSelectedEntries', 'deleteSelectedEntries', 'uploadFiles',
      'promptMkdir', 'promptRename', 'confirmDelete', 'scanStorage', 'uploadAndInstallApk',
      'installRemoteApk',
    ]) {
      const operation = this[name].bind(this);
      this[name] = async (...args) => {
        if (this.scope && name !== 'refreshCurrentDir' && !this.route?.isOnline()) {
          this.setStatusBanner(t('fm.notConnectedBanner'), 'warn');
          return;
        }
        const bulk = ['downloadEntry', 'uploadFiles', 'uploadAndInstallApk'].includes(name) ||
          (name === 'openEntryDirectly' && this.app.desktop?.enabled);
        const device = this.route?.fingerprint || this.client;
        const release = bulk ? this.transferConcurrency.acquire(device) : null;
        if (bulk && !release) {
          this.setStatusBanner(t('fm.transferConcurrencyBusy'), 'warn');
          this.app.showToast(t('fm.transferConcurrencyBusy'));
          return;
        }
        this.activeOperations++;
        try { return await operation(...args); }
        finally {
          release?.();
          this.activeOperations--;
          if (!this.activeOperations && this.scope && !this.route?.isOnline()) {
            const routes = this.app.companion.fileRoutes();
            this.windowOwner?.syncDeviceWindows(routes);
          }
        }
      };
    }
  }

  async openNativeDeviceWindow(route) {
    return await this.nativeFileHub?.open(route) === true;
  }

  async receiveHostInvitation(route, invitation) {
    if (!route?.isOnline()) throw new Error(t('fm.notConnectedBanner'));
    await this.runNativeFileOperation('downloadEntry', route, {
      path: invitation.path, name: invitation.name, size: invitation.size,
      modifiedMs: 0, isDir: false, invitation: true,
    }, DEFAULT_REMOTE_ROOT, () => {});
    const task = this.transferTasks.list().find(row => row.fingerprint === route.fingerprint.toLowerCase()
      && row.direction === 'download' && row.path === invitation.path && row.total === invitation.size);
    if (task?.state !== 'completed') throw new Error(task?.error || 'File invitation download not completed');
    return true;
  }

  async runNativeFileOperation(method, route, value, directory, status, retryTask = null) {
    if (!route?.isOnline()) throw new Error(t('fm.notConnectedBanner'));
    // Transfer controllers have no visible DOM. They reuse the same task
    // store and global bulk-transfer leases as in-app workspaces.
    let failure = '';
    let last = 0;
    const report = (message, tone = '') => {
      if (tone === 'error' || tone === 'warn') failure = message;
      if (tone || Date.now() - last >= 150) {
        last = Date.now();
        status({ message, tone });
      }
    };
    const worker = new OpalFileBrowserController({
      app: { desktop: this.app.desktop, companion: this.app.companion,
        showToast: (message) => report(message) },
      client: route.client, scope: {querySelector:()=>null}, shared: this,
    });
    worker.route = route;
    worker.currentPath = directory || DEFAULT_REMOTE_ROOT;
    worker.setStatusBanner = report;
    worker.refreshCurrentDir = async () => {};
    worker._renderApkProgress = opts => report(opts.stageLabel + ' · ' + (opts.detail || ''), opts.tone);
    if (method === 'uploadFiles') await worker.uploadFiles(value,retryTask);
    else await worker[method](value);
    if (failure) throw new Error(failure);
    return true;
  }

  loadUploadCheckpoints() {
    const jobs = new Map();
    try {
      for (const [key, job] of JSON.parse(globalThis.localStorage.getItem(UPLOAD_JOBS_KEY) || '[]')) {
        const [fp, path, size, hash] = JSON.parse(key);
        if (/^[a-f0-9]{64}$/.test(fp) && typeof path === 'string' &&
            path.startsWith('/') && Number.isSafeInteger(size) && size >= 0 &&
            size <= 4 * 1024 ** 3 && /^[a-f0-9]{64}$/.test(hash) &&
            job.hash === hash && /^[a-f0-9]{64}$/.test(job.token) &&
            Date.now() - job.updated < UPLOAD_TTL && job.updated <= Date.now()) {
          jobs.set(key, { ...job, busy: false });
        }
        if (jobs.size >= 8) break;
      }
    } catch { /* unavailable or corrupt storage: use session-only recovery */ }
    return jobs;
  }

  saveUploadCheckpoints() {
    try {
      globalThis.localStorage.setItem(UPLOAD_JOBS_KEY, JSON.stringify(
        [...this.uploadCheckpoints].map(([key, job]) => [key, { ...job, busy: false }])
      ));
    } catch { /* session-only fallback */ }
  }

  _loadLocalDirectOpenMaxMb() {
    try {
      const raw = window.localStorage.getItem(STORAGE_DIRECT_OPEN_MAX_MB);
      return sanitizeDirectOpenMaxMb(raw, DEFAULT_DIRECT_OPEN_MAX_MB);
    } catch {
      return DEFAULT_DIRECT_OPEN_MAX_MB;
    }
  }

  _saveLocalDirectOpenMaxMb(mb) {
    try {
      window.localStorage.setItem(STORAGE_DIRECT_OPEN_MAX_MB, String(mb));
    } catch {
      // Ignore storage restriction
    }
  }

  syncDirectOpenThresholdUi() {
    const desktopPref = this.app.desktop?.clientPrefs?.directOpenMaxMb;
    if (desktopPref !== undefined && desktopPref !== null) {
      this.directOpenMaxMb = sanitizeDirectOpenMaxMb(desktopPref, DEFAULT_DIRECT_OPEN_MAX_MB);
      this._saveLocalDirectOpenMaxMb(this.directOpenMaxMb);
    }
    renderDirectOpenSelect(this.el('fmDirectOpenSelect'), this.directOpenMaxMb);
  }

  bindEvents() {
    this.el('fmTransfersBtn')?.addEventListener('click', () => (this.windowOwner || this).showTransferTasks());
    if (!this.scope) {
      $('companionTransfersBtn')?.addEventListener('click', () => this.showTransferTasks());
      $('fmTransferDialogClose')?.addEventListener('click', () => $('fmTransferDialog')?.close());
      $('fmTransferRetryInput')?.addEventListener('change', event => {
        const file = event.target.files?.[0];
        const request = this.pendingUploadRetry;
        this.pendingUploadRetry = null;
        event.target.value = '';
        if (file && request) void this.retryTransfer(request.id, file);
      });
    }
    this.el('closeFileManagerBtn')?.addEventListener('click', () => this.close());
    this.el('fileManagerOverlay')?.addEventListener('click', (e) => {
      if (e.target === this.el('fileManagerOverlay')) this.close();
    });

    // Main tabs
    this.el('fmTabFilesBtn')?.addEventListener('click', () => this.selectTab('files'));
    this.el('fmTabStorageBtn')?.addEventListener('click', () => this.selectTab('storage'));
    this.el('fmTabApkBtn')?.addEventListener('click', () => this.selectTab('apk'));

    // File explorer controls
    this.el('fmUpBtn')?.addEventListener('click', () => this.navigate(getParentRemotePath(this.currentPath)));
    this.el('fmRefreshBtn')?.addEventListener('click', () => this.refreshCurrentDir());
    this.el('fmMkdirBtn')?.addEventListener('click', () => this.promptMkdir());
    this.el('fmUploadBtn')?.addEventListener('click', () => this.el('fmUploadInput')?.click());
    this.el('fmUploadInput')?.addEventListener('change', (e) => {
      const files = Array.from(e.target.files || []);
      e.target.value = '';
      if (files.length) void this.uploadFiles(files);
    });
    this.el('fmSearchInput')?.addEventListener('input', (e) => {
      this.searchQuery = String(e.target.value || '').trim().toLowerCase();
      this.renderEntries();
    });
    this.el('fmSortSelect')?.addEventListener('change', (e) => {
      const [by, dir] = String(e.target.value || 'name:asc').split(':');
      this.sortBy = by || 'name';
      this.sortDir = dir || 'asc';
      this.renderEntries();
    });
    this.el('fmDirectOpenSelect')?.addEventListener('change', (e) => {
      const nextMb = sanitizeDirectOpenMaxMb(e.target.value, DEFAULT_DIRECT_OPEN_MAX_MB);
      this.directOpenMaxMb = nextMb;
      this._saveLocalDirectOpenMaxMb(nextMb);
      if (this.app.desktop?.enabled) {
        void this.app.desktop.updateClientPrefs({ directOpenMaxMb: nextMb });
      }
    });
    this.syncDirectOpenThresholdUi();
    this.el('fmViewToggleBtn')?.addEventListener('click', () => {
      this.viewMode = this.viewMode === 'list' ? 'grid' : 'list';
      this.el('fmViewToggleBtn').textContent = this.viewMode === 'list' ? t('fm.viewGrid') : t('fm.viewList');
      this.renderEntries();
    });
    this.el('fmBatchDownloadBtn')?.addEventListener('click', () => void this.downloadSelectedEntries());
    this.el('fmBatchDeleteBtn')?.addEventListener('click', () => void this.deleteSelectedEntries());

    // Drag & drop upload onto file explorer
    const dropHost = this.el('fmEntriesWrap');
    if (dropHost) {
      dropHost.addEventListener('dragover', (e) => {
        e.preventDefault();
        dropHost.classList.add('drag-over');
      });
      dropHost.addEventListener('dragleave', () => dropHost.classList.remove('drag-over'));
      dropHost.addEventListener('drop', (e) => {
        e.preventDefault();
        dropHost.classList.remove('drag-over');
        const files = Array.from(e.dataTransfer?.files || []);
        if (files.length) void this.uploadFiles(files);
      });
    }

    // Quick sidebar shortcuts
    this.renderQuickNav();

    // Storage sub-tabs
    this.el('fmSubCategoriesBtn')?.addEventListener('click', () => this.selectStorageSubTab('categories'));
    this.el('fmSubFoldersBtn')?.addEventListener('click', () => this.selectStorageSubTab('folders'));
    this.el('fmSubAppsBtn')?.addEventListener('click', () => this.selectStorageSubTab('apps'));
    this.el('fmRescanStorageBtn')?.addEventListener('click', () => void this.scanStorage(true));

    // Wireless APK installer
    this.el('fmPickApkBtn')?.addEventListener('click', () => this.el('fmApkFileInput')?.click());
    this.el('fmApkFileInput')?.addEventListener('change', (e) => {
      const file = e.target.files?.[0];
      e.target.value = '';
      if (file) void this.uploadAndInstallApk(file);
    });
    const apkZone = this.el('fmApkDropzone');
    if (apkZone) {
      apkZone.addEventListener('dragover', (e) => {
        e.preventDefault();
        apkZone.classList.add('drag-over');
      });
      apkZone.addEventListener('dragleave', () => apkZone.classList.remove('drag-over'));
      apkZone.addEventListener('drop', (e) => {
        e.preventDefault();
        apkZone.classList.remove('drag-over');
        const file = e.dataTransfer?.files?.[0];
        if (file) void this.uploadAndInstallApk(file);
      });
    }

    // Image preview lightbox close
    this.el('fmPreviewCloseBtn')?.addEventListener('click', () => {
      this.el('fmPreviewOverlay').hidden = true;
    });
  }

  openDeviceWindow(tab, route) {
    const fingerprint = String(route?.fingerprint || '').toLowerCase();
    if (!route?.isOnline()) { this.app.showToast(t('fm.needConnectToast')); return; }
    if (!this.deviceWindows || !/^[a-f0-9]{64}$/.test(fingerprint)) {
      this.open(tab, '', route);
      return;
    }
    let workspace = this.deviceWindows.get(fingerprint);
    if (!workspace) {
      if (this.deviceWindows.size >= 8) {
        const removable = [...this.deviceWindows].find(([, item]) =>
          item.el('fileManagerOverlay').hidden && !item.activeOperations && !item.apkInstallBusy);
        if (!removable) { this.app.showToast(t('fm.deviceBusy')); return; }
        removable[1].clearSessionCaches();
        removable[1].scope.remove();
        this.deviceWindows.delete(removable[0]);
      }
      const scope = document.createElement('section');
      scope.className = 'fm-device-workspace';
      scope.tabIndex = -1;
      for (const id of ['fileManagerOverlay', 'fmPreviewOverlay']) {
        const clone = this.el(id).cloneNode(true);
        for (const node of [clone, ...clone.querySelectorAll('[id]')]) {
          if (node.id) { node.dataset.fileControl = node.id; node.removeAttribute('id'); }
        }
        clone.hidden = true;
        scope.appendChild(clone);
      }
      document.body.appendChild(scope);
      workspace = new OpalFileBrowserController({ app: this.app, client: route.client, scope, shared: this });
      for (const id of ['fmEntriesWrap','fmStorageBody','fmStorageOverview','fmBreadcrumbs']) workspace.el(id)?.replaceChildren();
      workspace.el('fmPreviewImg')?.removeAttribute('src');
      workspace.el('fmSearchInput').value = '';
      workspace.el('fmApkProgressCard').hidden = true;
      workspace.setStatusBanner('');
      this.deviceWindows.set(fingerprint, workspace);
      workspace.bindEvents();
      const head = workspace.el('fileManagerOverlay').querySelector('.pop-head');
      let drag = null;
      scope.addEventListener('pointerdown', event => {
        this.focusDeviceWindow(workspace);
        this.app.input?.releaseAllInputs?.();
        if (!event.target.closest('button,input,select,textarea,a')) scope.focus({ preventScroll: true });
      });
      scope.addEventListener('keydown', event => {
        event.stopPropagation();
        if (event.key === 'Escape') {
          event.preventDefault();
          if (!workspace.el('fmPreviewOverlay').hidden) workspace.el('fmPreviewOverlay').hidden = true;
          else workspace.close();
        }
      });
      scope.addEventListener('keyup', event => event.stopPropagation());
      scope.addEventListener('paste', event => {
        event.stopPropagation();
        if (event.target?.closest?.('input,textarea,[contenteditable="true"]')) return;
        if (!workspace.route?.isOnline() || workspace.activeTab !== 'files') return;
        const files = Array.from(event.clipboardData?.files || []);
        if (!files.length) return;
        event.preventDefault();
        void workspace.uploadFiles(files);
      });
      head.addEventListener('pointerdown', event => {
        if (event.button !== 0 || event.target.closest('button,input,select')) return;
        const rect = scope.getBoundingClientRect();
        drag = { x: event.clientX - rect.left, y: event.clientY - rect.top };
        head.setPointerCapture(event.pointerId);
      });
      head.addEventListener('pointermove', event => {
        if (!drag) return;
        scope.style.left = Math.max(0, Math.min(innerWidth - scope.offsetWidth, event.clientX - drag.x)) + 'px';
        scope.style.top = Math.max(0, Math.min(innerHeight - 48, event.clientY - drag.y)) + 'px';
      });
      for (const type of ['pointerup','pointercancel','lostpointercapture']) head.addEventListener(type, () => { drag = null; });
      const offset = (this.deviceWindows.size - 1) * 24;
      scope.style.left = Math.min(24 + offset, Math.max(0, innerWidth - Math.min(860, innerWidth - 16) - 8)) + 'px';
      scope.style.top = Math.min(68 + offset, Math.max(0, innerHeight - 96)) + 'px';
    }
    this.focusDeviceWindow(workspace);
    workspace.open(tab, workspace.currentPath, route);
    workspace.scope.focus({ preventScroll: true });
    return workspace;
  }

  showTransferTasks() {
    const dialog = $('fmTransferDialog');
    if (!dialog) return;
    this.app.input?.releaseAllInputs?.();
    if (!dialog.open) dialog.showModal();
    this.renderTransferTasks();
  }

  renderTransferTasks() {
    if (typeof document === 'undefined') return;
    const host = $('fmTransferList');
    if (!host || !$('fmTransferDialog')?.open) return;
    const rows = this.transferTasks.list();
    const nodes = rows.map(row => {
      const card = document.createElement('div');
      card.className = 'fm-transfer-row';
      const label = document.createElement('strong');
      label.textContent = (row.direction === 'upload' ? '↑ ' : '↓ ') + row.name;
      const detail = document.createElement('small');
      detail.textContent = row.device + ' · ' + row.path;
      const status = document.createElement('small');
      status.textContent = t('fm.task.' + row.state) + ' · ' + formatBytes(row.bytes) + ' / ' + formatBytes(row.total);
      const bar = document.createElement('progress');
      bar.max = Math.max(1,row.total);
      bar.value = row.state === 'completed' ? bar.max : row.bytes;
      const actions = document.createElement('div');
      actions.className = 'standalone-history-actions';
      if ((row.state === 'interrupted' || row.state === 'failed') &&
          (!row.path.startsWith('/__opal_offer__/') || this.app.companion.findHostInvitation(row))) {
        const retry = document.createElement('button');
        retry.type = 'button'; retry.className = 'mini-btn';
        retry.textContent = t('fm.taskRetry');
        retry.addEventListener('click', () => {
          const current = this.transferTasks.rows.get(row.id);
          if (!current || current.state === 'active' || current.state === 'completed') return;
          if (current.path.startsWith('/__opal_offer__/')) {
            void this.retryTransfer(current.id); return;
          }
          if (!taskRoute(current, this.app.companion.fileRoutes())) {
            this.app.showToast(t('fm.notConnectedBanner')); return;
          }
          if (current.direction === 'upload') {
            this.pendingUploadRetry = { id: current.id };
            $('fmTransferRetryInput')?.click();
          } else void this.retryTransfer(current.id);
        });
        actions.append(retry);
      }
      if (row.state !== 'active') {
        const remove = document.createElement('button');
        remove.type = 'button'; remove.className = 'mini-btn';
        remove.textContent = t('fm.taskForget');
        remove.addEventListener('click', () => this.transferTasks.forget(row.id));
        actions.append(remove);
      }
      card.append(label,detail,status,bar,actions);
      if (row.error) {
        const error = document.createElement('small');
        error.textContent = row.error; card.append(error);
      }
      return card;
    });
    if (!nodes.length) {
      const empty = document.createElement('p');
      empty.textContent = t('fm.taskEmpty'); nodes.push(empty);
    }
    host.replaceChildren(...nodes);
  }

  async retryTransfer(id, file = null) {
    const row = this.transferTasks.rows.get(id);
    if (!row || !['interrupted','failed'].includes(row.state)) return;
    if (row.path.startsWith('/__opal_offer__/')) {
      const found = this.app.companion.findHostInvitation(row);
      if (!found) { this.app.showToast(t('fm.notConnectedBanner')); return; }
      await this.app.companion.actOnHostOffer(found.entry, found.offer, true);
      return;
    }
    const route = taskRoute(row, this.app.companion.fileRoutes());
    if (!route) { this.app.showToast(t('fm.notConnectedBanner')); return; }
    try {
      if (row.direction === 'download') {
        const listing = await route.client.list(getParentRemotePath(row.path));
        const entry = (listing.entries || []).find(item => item.path === row.path && !item.isDir &&
          Number(item.size) === row.total && Number(item.modifiedMs || 0) === row.version);
        if (!entry || !route.isOnline() || this.transferTasks.rows.get(id) !== row ||
            !['interrupted','failed'].includes(row.state)) throw new Error(t('fm.taskFileChanged'));
        const workspace = this.openDeviceWindow('files', route);
        if (!workspace || workspace.client !== route.client) throw new Error(t('fm.deviceBusy'));
        $('fmTransferDialog')?.close();
        await workspace.downloadEntry(entry);
      } else if (file) {
        if (file.name !== row.name || file.size !== row.total) throw new Error(t('fm.taskFileChanged'));
        const workspace = this.openDeviceWindow('files', route);
        if (!workspace || workspace.client !== route.client) throw new Error(t('fm.deviceBusy'));
        $('fmTransferDialog')?.close();
        await workspace.uploadFiles([file], row);
      }
    } catch (error) { this.app.showToast(error?.message || t('fm.taskFileChanged')); }
  }

  focusDeviceWindow(workspace) {
    for (const item of this.deviceWindows.values()) item.scope.classList.remove('fm-workspace-front');
    workspace.scope.classList.add('fm-workspace-front');
  }

  syncDeviceWindows(routes) {
    if (!this.deviceWindows) return;
    for (const [fingerprint, workspace] of this.deviceWindows) {
      if (workspace.route?.isOnline()) continue;
      const replacement = routes.find(route => route.fingerprint?.toLowerCase() === fingerprint && route.isOnline());
      if (replacement && !workspace.activeOperations && !workspace.apkInstallBusy) {
        workspace.clearSessionCaches();
        workspace.client = replacement.client;
        workspace.route = replacement;
        if (!workspace.el('fileManagerOverlay').hidden) workspace.open(workspace.activeTab, workspace.currentPath, replacement);
      } else {
        if (!workspace.activeOperations && !workspace.apkInstallBusy) {
          workspace.clearSessionCaches();
          workspace.renderEntries();
        }
        workspace.setStatusBanner(t('fm.notConnectedBanner'), 'warn');
      }
    }
  }

  open(initialTab = 'files', initialPath = '', route = this.app.companion.getFileRoute()) {
    if (!route?.isOnline()) {
      this.app.showToast(t('fm.needConnectToast'));
      return;
    }
    if (this.client !== route.client) {
      if (this.activeOperations > 0 || this.apkInstallBusy) {
        this.app.showToast(t('fm.deviceBusy'));
        return;
      }
      this.clearSessionCaches();
      this.currentPath = DEFAULT_REMOTE_ROOT;
      this.client = route.client;
    }
    this.route = route;
    const deviceLabel = this.el('fmDeviceLabel');
    if (deviceLabel) deviceLabel.textContent = route.name || '';
    const overlay = this.el('fileManagerOverlay');
    if (!overlay) return;
    overlay.hidden = false;
    if (initialPath) {
      this.currentPath = normalizeRemotePath(initialPath);
    }
    this.syncDirectOpenThresholdUi();
    this.selectTab(initialTab);
  }

  close() {
    const overlay = this.el('fileManagerOverlay');
    if (overlay) overlay.hidden = true;
    if (this.el('fmPreviewOverlay')) this.el('fmPreviewOverlay').hidden = true;
    if (this.scope && this.scope.contains(document.activeElement)) document.activeElement.blur();
  }

  selectTab(tab) {
    this.activeTab = tab;
    this.el('fmTabFilesBtn')?.classList.toggle('active', tab === 'files');
    this.el('fmTabStorageBtn')?.classList.toggle('active', tab === 'storage');
    this.el('fmTabApkBtn')?.classList.toggle('active', tab === 'apk');

    if (this.el('fmFilesPane')) this.el('fmFilesPane').hidden = tab !== 'files';
    if (this.el('fmStoragePane')) this.el('fmStoragePane').hidden = tab !== 'storage';
    if (this.el('fmApkPane')) this.el('fmApkPane').hidden = tab !== 'apk';

    if (tab === 'files') {
      void this.navigate(this.currentPath);
    } else if (tab === 'storage') {
      if (!this.storageSummary) {
        void this.scanStorage(false);
      } else {
        this.renderStorage();
      }
    }
  }

  selectStorageSubTab(sub) {
    this.storageSubTab = sub;
    this.el('fmSubCategoriesBtn')?.classList.toggle('active', sub === 'categories');
    this.el('fmSubFoldersBtn')?.classList.toggle('active', sub === 'folders');
    this.el('fmSubAppsBtn')?.classList.toggle('active', sub === 'apps');
    this.renderStorageBody();
  }

  setStatusBanner(text, tone = '') {
    renderStatusBanner(this.el('fmStatusBanner'), text, tone);
  }

  renderQuickNav() {
    renderQuickNavList(this.el('fmQuickNavList'), (path) => {
      if (this.activeTab !== 'files') this.selectTab('files');
      void this.navigate(path);
    });
  }

  async navigate(path) {
    const target = normalizeRemotePath(path);
    this.currentPath = target;
    this.selectedPaths.clear();
    this.renderBreadcrumbs();
    this.syncQuickNavActive();
    await this.refreshCurrentDir();
  }

  syncQuickNavActive() {
    const host = this.el('fmQuickNavList');
    if (!host) return;
    host.querySelectorAll('.fm-quick-nav-btn').forEach((btn) => {
      btn.classList.toggle('active', btn.dataset.path === this.currentPath);
    });
  }

  renderBreadcrumbs() {
    renderBreadcrumbsBar(this.el('fmBreadcrumbs'), this.currentPath, (p) => void this.navigate(p));
  }

  async refreshCurrentDir() {
    if (!this.route?.isOnline()) {
      this.setStatusBanner(t('fm.notConnectedBanner'), 'warn');
      return;
    }
    const request = ++this.directoryGeneration;
    const client = this.client;
    const path = this.currentPath;
    this.loading = true;
    this.setStatusBanner(t('fm.readingDir', { path: this.currentPath }));
    try {
      const resp = await client.list(path);
      if (request !== this.directoryGeneration || client !== this.client) return;
      this.entries = resp.entries || [];
      this.setStatusBanner('');
    } catch (err) {
      if (request !== this.directoryGeneration || client !== this.client) return;
      this.entries = [];
      this.setStatusBanner(err?.message || t('fm.readDirFail'), 'error');
    } finally {
      if (request === this.directoryGeneration && client === this.client) {
        this.loading = false;
        this.renderEntries();
      }
    }
  }

  syncBatchBar() {
    const bar = this.el('fmBatchBar');
    if (!bar) return;
    const count = this.selectedPaths.size;
    bar.hidden = count === 0;
    const label = this.el('fmSelectedCount');
    if (label) label.textContent = t('fm.selectedCount', { count });
  }

  renderEntries() {
    this.syncBatchBar();
    let list = sortRemoteEntries(this.entries, this.sortBy, this.sortDir);
    if (this.searchQuery) {
      list = list.filter((e) => e.name.toLowerCase().includes(this.searchQuery));
    }
    renderEntriesList(this.el('fmEntriesWrap'), {
      list,
      viewMode: this.viewMode,
      loading: this.loading,
      selectedPaths: this.selectedPaths,
      desktopEnabled: Boolean(this.app.desktop?.enabled),
      directOpenMaxMb: this.directOpenMaxMb,
      onToggleSelect: (path, checked) => {
        if (checked) this.selectedPaths.add(path);
        else this.selectedPaths.delete(path);
        this.syncBatchBar();
      },
      onPopulateGridThumbnail: (entry, iconWrap) => void this._populateGridThumbnail(entry, iconWrap),
      onNavigate: (path) => void this.navigate(path),
      onInstallApk: (path) => void this.installRemoteApk(path),
      onOpenDirectly: (entry) => void this.openEntryDirectly(entry),
      onPreviewImage: (entry) => void this.previewImage(entry),
      onDownload: (entry) => void this.downloadEntry(entry),
      onRename: (entry) => void this.promptRename(entry),
      onDelete: (entries) => void this.confirmDelete(entries),
    });
  }

}
