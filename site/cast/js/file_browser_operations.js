import {
  DEFAULT_REMOTE_ROOT,
  normalizeRemotePath,
  joinRemotePath,
  getParentRemotePath,
  formatBytes,
  isPreviewableImageEntry,
} from './file_browser_client.js';
import { inferApkFormat } from './protocol.js';
import { hashBlob, hexBytes } from './stream_sha256.js';
import { openBrowserDownload, supportsBrowserDownloadStore } from './browser_download_store.js';
import { t } from './i18n.js';
import {
  APK_STAGE_KEYS,
  triggerBrowserBlobDownload,
  renderStorageOverview,
  renderStorageCategories,
  renderStorageFolders,
  renderStorageApps,
  renderApkProgressCard,
} from './file_browser_view.js';

const MAX_THUMBNAIL_CACHE_ENTRIES = 100;
const MAX_TEMP_OPEN_CACHE_ENTRIES = 48;
export const UPLOAD_TTL = 30 * 60 * 1000;

const $ = (id) => document.getElementById(id);
export class FileBrowserOperations {
  _getCachedThumbnail(path) {
    const existing = this.thumbnailCache.get(path);
    if (!existing) return '';
    // Refresh LRU recency order
    this.thumbnailCache.delete(path);
    this.thumbnailCache.set(path, existing);
    return existing;
  }

  _setCachedThumbnail(path, b64) {
    if (!path || !b64) return;
    if (this.thumbnailCache.has(path)) {
      this.thumbnailCache.delete(path);
    }
    this.thumbnailCache.set(path, b64);
    while (this.thumbnailCache.size > MAX_THUMBNAIL_CACHE_ENTRIES) {
      const oldestKey = this.thumbnailCache.keys().next().value;
      if (oldestKey === undefined) break;
      this.thumbnailCache.delete(oldestKey);
    }
  }

  clearSessionCaches() {
    ++this.directoryGeneration;
    this.loading = false;
    this.thumbnailCache.clear();
    this.storageSummary = null;
    this.entries = [];
    this.selectedPaths.clear();
    const desktop = this.app.desktop;
    if (desktop?.enabled && typeof desktop.removeTempPreviewFile === 'function') {
      for (const localPath of this.tempOpenCache.values()) {
        void desktop.removeTempPreviewFile(localPath);
      }
    }
    this.tempOpenCache.clear();
  }

  async _populateGridThumbnail(entry, container) {
    try {
      let b64 = this._getCachedThumbnail(entry.path);
      if (!b64) {
        b64 = await this.client.getThumbnail(entry.path);
        if (b64) this._setCachedThumbnail(entry.path, b64);
      }
      if (!b64 || !container.isConnected) return;
      const img = document.createElement('img');
      img.className = 'fm-thumb-img';
      img.alt = entry.name;
      img.src = b64.startsWith('data:') ? b64 : `data:image/jpeg;base64,${b64}`;
      container.textContent = '';
      container.appendChild(img);
    } catch {
      // Keep emoji icon fallback
    }
  }

  async previewImage(entry) {
    this.setStatusBanner(t('fm.loadingPreview', { name: entry.name }));
    try {
      const b64 = this._getCachedThumbnail(entry.path) || (await this.client.getThumbnail(entry.path));
      if (!b64) throw new Error(t('fm.thumbFail'));
      this._setCachedThumbnail(entry.path, b64);
      const img = this.el('fmPreviewImg');
      const title = this.el('fmPreviewTitle');
      if (img) img.src = b64.startsWith('data:') ? b64 : `data:image/jpeg;base64,${b64}`;
      if (title) title.textContent = `${entry.name} (${formatBytes(entry.size)})`;
      if (this.el('fmPreviewOverlay')) this.el('fmPreviewOverlay').hidden = false;
      this.setStatusBanner('');
    } catch (err) {
      this.setStatusBanner(err?.message || t('fm.previewFail'), 'error');
    }
  }

  async openEntryDirectly(entry) {
    if (!entry || entry.isDir) return;
    const desktop = this.app.desktop;
    const useNativeTemp = desktop?.enabled
      && typeof desktop.beginFileDownload === 'function'
      && typeof desktop.openFileInOs === 'function';

    if (!useNativeTemp) {
      if (isPreviewableImageEntry(entry)) {
        await this.previewImage(entry);
      } else {
        await this.downloadEntry(entry);
      }
      return;
    }

    const cacheKey = `${entry.path}|${entry.size || 0}|${entry.modifiedMs || 0}`;
    const cachedPath = this.tempOpenCache.get(cacheKey);
    if (cachedPath) {
      try {
        await desktop.openFileInOs(cachedPath);
        this.setStatusBanner(t('fm.openedToast', { name: entry.name }), 'ok');
        this.app.showToast(t('fm.openedToast', { name: entry.name }));
        return;
      } catch {
        this.tempOpenCache.delete(cacheKey);
      }
    }

    let sessionId = '';
    this.setStatusBanner(t('fm.opening', { name: entry.name }));
    try {
      const begun = await desktop.beginFileDownload({ fileName: entry.name, subdir: 'temp' });
      sessionId = begun.sessionId;
      let done;
      await this.client.pullFile(entry.path, {
        onFinish: async () => { done = await desktop.finishFileDownload({ sessionId }); sessionId = ''; },
        onChunk: async (chunkBytes) => {
          await desktop.writeFileDownloadChunk({ sessionId, bytes: chunkBytes });
        },
        onProgress: (received, total) => {
          const pct = total > 0 ? Math.min(100, Math.round((received / total) * 100)) : 0;
          this.setStatusBanner(t('fm.openingProgress', { name: entry.name, pct }));
        },
      });
      this.tempOpenCache.set(cacheKey, done.savedPath);
      if (this.tempOpenCache.size > MAX_TEMP_OPEN_CACHE_ENTRIES) {
        const oldestKey = this.tempOpenCache.keys().next().value;
        if (oldestKey) {
          const evictedPath = this.tempOpenCache.get(oldestKey);
          this.tempOpenCache.delete(oldestKey);
          if (evictedPath && typeof desktop.removeTempPreviewFile === 'function') {
            void desktop.removeTempPreviewFile(evictedPath);
          }
        }
      }
      await desktop.openFileInOs(done.savedPath);
      this.setStatusBanner(t('fm.openedToast', { name: entry.name }), 'ok');
      this.app.showToast(t('fm.openedToast', { name: entry.name }), {
        actionText: t('cast.openLocationAction'),
        actionFn: () => void desktop.revealInExplorer(done.savedPath),
      });
    } catch (err) {
      if (sessionId) {
        await desktop.abortFileDownload({ sessionId }).catch(() => {});
      }
      this.setStatusBanner(err?.message || t('fm.openFail', { name: entry.name }), 'error');
    }
  }

  async downloadEntry(entry) {
    if (!entry || entry.isDir || !this.route?.isOnline()) return;
    const fp = String(this.route.fingerprint || '').toLowerCase();
    const total = Number(entry.size);
    const track = /^[a-f0-9]{64}$/.test(fp) && Number.isSafeInteger(total) && total >= 0 && total <= 4 * 1024 ** 3;
    const task = track ? this.transferTasks.begin({ fingerprint: fp, device: this.route.name || fp.slice(0,8),
      direction: 'download', path: entry.path, name: entry.name, total, version: Number(entry.modifiedMs || 0) }) : null;
    if (track && !task) return;
    try { await this.performDownload(entry, task); }
    catch (error) { this.transferTasks.finish(task, 'failed', error?.message); throw error; }
    finally { this.transferTasks.finish(task, 'failed', t('fm.downloadFail', { name: entry.name })); }
  }

  async performDownload(entry, task) {
    const progress = received => this.transferTasks.progress(task, received);
    const finish = (state, error) => this.transferTasks.finish(task, state, error);
    const desktop = this.app.desktop;
    const useNativeStream = desktop?.enabled && typeof desktop.beginFileDownload === 'function';
    const client = this.client;
    const fp = String(this.route.fingerprint || '').toLowerCase();
    const total = Number(entry.size);
    const route = this.route;
    const invitation = entry.invitation === true;
    const canPreserve = error => !error?.resumeRejected &&
      (invitation ? route.isOnline() && /timeout|超时/i.test(error?.message || '') : !route.isOnline());
    if (!Number.isSafeInteger(total) || total < 0 || total > 4 * 1024 ** 3 ||
        (!useNativeStream && !supportsBrowserDownloadStore() && total > 64 * 1024 ** 2)) {
      finish('failed', t('companion.shareStorageRequired'));
      this.setStatusBanner(t('companion.shareStorageRequired'), 'error');
      return;
    }
    if (useNativeStream && typeof desktop.suspendFileDownload === 'function' &&
        /^[a-f0-9]{64}$/.test(fp) && Number.isSafeInteger(total) && total >= 0 && total <= 4 * 1024 ** 3) {
      const key = JSON.stringify([fp, entry.path, total, Number(entry.modifiedMs || 0)]);
      let sessionId = '';
      try {
        const checkpointKey = await hashBlob(new Blob([key]));
        if (!route.isOnline()) throw new Error('Disconnected');
        const begun = await desktop.beginFileDownload({ fileName: entry.name, subdir: 'downloads',
          checkpointKey, expectedTotal: total });
        sessionId = begun.sessionId;
        const checkpoint = await desktop.fileDownloadCheckpoint({ sessionId });
        if (!route.isOnline()) throw new Error('Disconnected');
        let done;
        await client.pullFile(entry.path, {
          onFinish: async () => { done = await desktop.finishFileDownload({ sessionId }); sessionId = ''; },
          requiredTotal: total,
          resume: checkpoint.offset ? { ...checkpoint, total } : null,
          onStart: ({ totalSize }) => {
            if (totalSize !== total) throw new Error('Remote file size changed');
          },
          onChunk: bytes => desktop.writeFileDownloadChunk({ sessionId, bytes }),
          onProgress: (received, size) => {
            progress(received);
            this.setStatusBanner(t('fm.downloadingProgress', {
              name: entry.name, pct: size > 0 ? Math.round(received / size * 100) : 100, received: formatBytes(received),
            }));
          },
        });
        finish('completed');
        this.setStatusBanner(t('fm.downloadedTo', { path: done.savedPath }), 'ok');
        this.app.showToast(t('fm.downloadedToast', { name: entry.name }), {
          actionText: t('cast.openLocationAction'),
          actionFn: () => void desktop.revealInExplorer(done.savedPath),
        });
      } catch (error) {
        const preserve = !!sessionId && canPreserve(error);
        if (sessionId) {
          try {
            if (preserve) await desktop.suspendFileDownload({ sessionId });
            else await desktop.abortFileDownload({ sessionId });
          } catch (cleanupError) {
            this.setStatusBanner(cleanupError?.message || 'Checkpoint close failed', 'error');
            return;
          }
        }
        finish(preserve ? 'interrupted' : 'failed', error?.message);
        this.setStatusBanner(preserve ? t('fm.resumeAvailable') : error?.message || t('fm.downloadFail', { name: entry.name }), preserve ? 'warn' : 'error');
      }
      return;
    }
    if (!useNativeStream && supportsBrowserDownloadStore() && /^[a-f0-9]{64}$/.test(fp) &&
        Number.isSafeInteger(total) && total >= 0 && total <= 4 * 1024 ** 3) {
      const key = JSON.stringify([fp, entry.path, total, Number(entry.modifiedMs || 0)]);
      let disk = null;
      let preserve = false;
      try {
        this.setStatusBanner(t('fm.downloading', { name: entry.name }));
        disk = await openBrowserDownload(key, total, () => route.isOnline());
        if (!route.isOnline()) throw new Error('Disconnected');
        await client.pullFile(entry.path, {
          onFinish: async result => {
            const file = await disk.finish();
            triggerBrowserBlobDownload(file, result.fileName || entry.name);
            preserve = true;
          },
          requiredTotal: total,
          resume: disk.offset ? { offset: disk.offset, total, prefix: disk.prefix } : null,
          onStart: ({ totalSize }) => {
            if (totalSize !== total) throw new Error('Remote file size changed');
          },
          onChunk: bytes => disk.write(bytes),
          onProgress: (received, size) => {
            progress(received);
            this.setStatusBanner(t('fm.downloadingProgress', {
              name: entry.name, pct: size > 0 ? Math.round(received / size * 100) : 100, received: formatBytes(received),
            }));
          },
        });
        finish('completed');
        this.setStatusBanner(t('fm.downloadedToast', { name: entry.name }), 'ok');
      } catch (error) {
        preserve = !!disk && canPreserve(error);
        finish(preserve ? 'interrupted' : 'failed', error?.message);
        this.setStatusBanner(preserve ? t('fm.resumeAvailable') : error?.message || t('fm.downloadFail', { name: entry.name }), preserve ? 'warn' : 'error');
      } finally {
        if (disk) await disk.close(preserve).catch(error => this.setStatusBanner(error?.message || 'Checkpoint close failed', 'error'));
      }
      return;
    }
    // Browser checkpoint storage is bounded. Native downloads stream to disk.
    const resumable = /^[a-f0-9]{64}$/.test(fp) && Number.isSafeInteger(total) && total > 0 &&
      total <= (useNativeStream ? 4 * 1024 ** 3 : 64 * 1024 ** 2) &&
      (useNativeStream ? typeof desktop.fileDownloadCheckpoint === 'function' : !!globalThis.crypto?.subtle);
    const key = resumable ? JSON.stringify([fp, entry.path, total, Number(entry.modifiedMs || 0)]) : '';
    if (key && this.downloadCheckpoints.get(key)?.busy) return;
    let job = key ? this.downloadCheckpoints.get(key) : null;
    if (!job) {
      job = { sessionId: '', chunks: [], received: 0, busy: true, total };
      if (key) {
        // Retain at most four native jobs or one browser job (64 MiB).
        const cap = useNativeStream ? 4 : 1;
        while (this.downloadCheckpoints.size >= cap) {
          const victim = Array.from(this.downloadCheckpoints.entries()).find(([, value]) => !value.busy);
          if (!victim) break;
          this.downloadCheckpoints.delete(victim[0]);
          if (victim[1].sessionId) void desktop.abortFileDownload({ sessionId: victim[1].sessionId }).catch(() => {});
        }
        if (this.downloadCheckpoints.size >= cap) {
          this.setStatusBanner(t('fm.deviceBusy'), 'warn');
          return;
        }
        this.downloadCheckpoints.set(key, job);
      }
    }
    job.busy = true;
    this.setStatusBanner(t('fm.downloading', { name: entry.name }));
    try {
      let resume = null;
      if (useNativeStream) {
        if (!job.sessionId) {
          const begun = await desktop.beginFileDownload({ fileName: entry.name, subdir: 'downloads' });
          job.sessionId = begun.sessionId;
        } else {
          const checkpoint = await desktop.fileDownloadCheckpoint({ sessionId: job.sessionId });
          if (checkpoint.offset > 0) resume = { ...checkpoint, total };
          job.received = checkpoint.offset;
        }
      } else if (key && job.received > 0) {
        const data = await new Blob(job.chunks).arrayBuffer();
        const digest = await globalThis.crypto.subtle.digest('SHA-256', data);
        const prefix = Array.from(new Uint8Array(digest), b => b.toString(16).padStart(2, '0')).join('');
        resume = { offset: data.byteLength, total, prefix };
      }
      let done;
      await client.pullFile(entry.path, {
        onFinish: async result => {
          if (useNativeStream) {
            done = await desktop.finishFileDownload({ sessionId: job.sessionId });
            job.sessionId = '';
          } else {
            triggerBrowserBlobDownload(key ? new Blob(job.chunks) : result.bytes, result.fileName || entry.name);
          }
        },
        requiredTotal: total,
        resume,
        onStart: key ? ({ totalSize }) => {
          if (totalSize !== total) throw new Error('Remote file size changed; refresh the directory');
        } : null,
        onChunk: useNativeStream
          ? async (bytes) => { job.received = await desktop.writeFileDownloadChunk({ sessionId: job.sessionId, bytes }); }
          : key ? (bytes) => {
              if (job.received + bytes.byteLength > total) throw new Error('Download size changed');
              job.chunks.push(bytes);
              job.received += bytes.byteLength;
            } : null,
        onProgress: (received, size) => {
          progress(received);
          const pct = size > 0 ? Math.min(100, Math.round((received / size) * 100)) : 0;
          this.setStatusBanner(t('fm.downloadingProgress', { name: entry.name, pct, received: formatBytes(received) }));
        },
      });
      if (useNativeStream) {
        this.setStatusBanner(t('fm.downloadedTo', { path: done.savedPath }), 'ok');
        this.app.showToast(t('fm.downloadedToast', { name: entry.name }), {
          actionText: t('cast.openLocationAction'),
          actionFn: () => void desktop.revealInExplorer(done.savedPath),
        });
      } else {
        this.setStatusBanner(t('fm.downloadedToast', { name: entry.name }), 'ok');
      }
      if (key) this.downloadCheckpoints.delete(key);
      finish('completed');
    } catch (err) {
      if (key && job.received > 0 && canPreserve(err)) {
        finish('interrupted', err?.message);
        this.setStatusBanner(t('fm.resumeAvailable'), 'warn');
      } else {
        if (key) this.downloadCheckpoints.delete(key);
        if (job.sessionId) await desktop.abortFileDownload({ sessionId: job.sessionId }).catch(() => {});
        finish('failed', err?.message);
        this.setStatusBanner(err?.message || t('fm.downloadFail', { name: entry.name }), 'error');
      }
    } finally {
      job.busy = false;
    }
  }

  async downloadSelectedEntries() {
    const selected = this.entries.filter((e) => this.selectedPaths.has(e.path) && !e.isDir);
    if (!selected.length) {
      this.app.showToast(t('fm.selectFilesToast'));
      return;
    }
    for (const item of selected) {
      await this.downloadEntry(item);
    }
    this.selectedPaths.clear();
    this.renderEntries();
  }

  async deleteSelectedEntries() {
    const selected = this.entries.filter((e) => this.selectedPaths.has(e.path));
    if (!selected.length) return;
    await this.confirmDelete(selected);
  }

  async uploadFiles(files, retryTask = null) {
    if (!files?.length || !this.route?.isOnline()) return;
    const route = this.route;
    const client = this.client;
    const fp = String(route.fingerprint || '').toLowerCase();
    if (retryTask && (retryTask.fingerprint !== fp || files.length !== 1)) return;
    const directory = retryTask ? getParentRemotePath(retryTask.path) : this.currentPath;
    for (const file of files) {
      if (!route.isOnline()) return;
      this.setStatusBanner(t('fm.uploading', { name: file.name }));
      let key = '', job = null, task = null;
      try {
        const remoteName = joinRemotePath(directory, file.name);
        if (!remoteName || !file.name || /[\\/]/.test(file.name) || file.name === '.' || file.name === '..') throw new Error('Invalid file name');
        if (/^[a-f0-9]{64}$/.test(fp) && globalThis.crypto?.getRandomValues &&
            typeof file.slice === 'function' && Number.isSafeInteger(file.size) && file.size <= 4 * 1024 ** 3) {
          const hash = await hashBlob(file, { alive: () => route.isOnline() });
          if (retryTask && (remoteName !== retryTask.path || file.size !== retryTask.total || hash !== retryTask.version)) {
            throw new Error(t('fm.taskFileChanged'));
          }
          task = this.transferTasks.begin({ fingerprint: fp, device: route.name || fp.slice(0,8),
            direction: 'upload', path: remoteName, name: file.name, total: file.size, version: hash });
          if (!task) return;
          key = JSON.stringify([fp, remoteName, file.size, hash]);
          job = this.uploadCheckpoints.get(key);
          if (job?.busy) { job = null; return; }
          if (job && Date.now() - job.updated >= UPLOAD_TTL) {
            this.uploadCheckpoints.delete(key);
            job = null;
          }
          if (!job) {
            if (this.uploadCheckpoints.size >= 8) {
              const victim = Array.from(this.uploadCheckpoints.entries()).find(([, value]) => !value.busy);
              if (!victim) return;
              this.uploadCheckpoints.delete(victim[0]);
            }
            job = { token: hexBytes(crypto.getRandomValues(new Uint8Array(32))), hash, attempted: false, busy: false, updated: Date.now() };
            this.uploadCheckpoints.set(key, job);
          }
          job.busy = true;
        }
        if (retryTask && !task) throw new Error(t('fm.taskFileChanged'));
        if (!route.isOnline()) throw new Error('Disconnected');
        if (!job) throw new Error('Authenticated resumable upload unavailable');
        const resume = { token: job.token, hash: job.hash };
        if (job) {
          job.attempted = true;
          job.updated = Date.now();
          this.saveUploadCheckpoints();
        }
        await client.uploadFile(file, {
          remoteName,
          resume,
          onProgress: (sent, total) => {
            this.transferTasks.progress(task, sent);
            const pct = total > 0 ? Math.round((sent / total) * 100) : 100;
            this.setStatusBanner(t('fm.uploadingProgress', { name: file.name, pct }));
          },
        });
        if (key) this.uploadCheckpoints.delete(key);
        this.saveUploadCheckpoints();
        this.transferTasks.finish(task, 'completed');
        this.app.showToast(t('fm.uploadedToast', { name: file.name }));
      } catch (err) {
        if (job && (!route.isOnline() || err?.uploadOutcomeUnknown)) {
          this.transferTasks.finish(task, 'interrupted', err?.message);
          job.updated = Date.now();
          this.saveUploadCheckpoints();
          this.setStatusBanner(t('fm.uploadResumeAvailable'), 'warn');
        } else {
          this.transferTasks.finish(task, 'failed', err?.message);
          if (key) this.uploadCheckpoints.delete(key);
          this.saveUploadCheckpoints();
          this.setStatusBanner(err?.message || t('fm.uploadFail', { name: file.name }), 'error');
        }
        return;
      } finally {
        if (job) job.busy = false;
        this.transferTasks.finish(task, 'failed', t('fm.uploadFail', { name: file.name }));
      }
    }
    this.setStatusBanner(t('fm.uploadDone'), 'ok');
    if (route.isOnline() && this.currentPath === directory && this.client === client) await this.refreshCurrentDir();
  }

  async promptMkdir() {
    const name = window.prompt(t('fm.mkdirPrompt'), '');
    if (!name || !name.trim()) return;
    try {
      await this.client.mkdir(joinRemotePath(this.currentPath, name.trim()));
      await this.refreshCurrentDir();
      this.app.showToast(t('fm.mkdirToast', { name: name.trim() }));
    } catch (err) {
      this.setStatusBanner(err?.message || t('fm.mkdirFail'), 'error');
    }
  }

  async promptRename(entry) {
    const nextName = window.prompt(t('fm.renamePrompt'), entry.name);
    if (!nextName || !nextName.trim() || nextName.trim() === entry.name) return;
    const parent = getParentRemotePath(entry.path);
    const nextPath = joinRemotePath(parent, nextName.trim());
    try {
      await this.client.rename(entry.path, nextPath);
      await this.refreshCurrentDir();
      this.app.showToast(t('fm.renameToast', { name: nextName.trim() }));
    } catch (err) {
      this.setStatusBanner(err?.message || t('fm.renameFail'), 'error');
    }
  }

  async confirmDelete(list) {
    const msg = list.length === 1
      ? t('fm.deleteConfirmOne', { name: list[0].name })
      : t('fm.deleteConfirmMany', { count: list.length });
    if (!window.confirm(msg)) return;
    for (const item of list) {
      try {
        await this.client.deletePath(item.path);
        this.selectedPaths.delete(item.path);
      } catch (err) {
        this.setStatusBanner(err?.message || t('fm.deleteFail', { name: item.name }), 'error');
        break;
      }
    }
    await this.refreshCurrentDir();
  }

  // ==================== 3-TAB STORAGE SPACE ANALYZER ====================

  async scanStorage(force = false) {
    if (this.storageLoading) return;
    if (!force && this.storageSummary) {
      this.renderStorage();
      return;
    }
    this.storageLoading = true;
    this.setStatusBanner(t('fm.scanningStorage'));
    try {
      this.storageSummary = await this.client.scanStorage(DEFAULT_REMOTE_ROOT, 4);
      this.setStatusBanner('');
    } catch (err) {
      this.setStatusBanner(err?.message || t('fm.scanFail'), 'error');
    } finally {
      this.storageLoading = false;
      this.renderStorage();
    }
  }

  renderStorage() {
    renderStorageOverview(this.el('fmStorageOverview'), this.storageSummary, this.storageLoading);
    this.renderStorageBody();
  }

  renderStorageBody() {
    const host = this.el('fmStorageBody');
    if (!host) return;
    host.textContent = '';
    const summary = this.storageSummary;
    if (!summary) return;

    if (this.storageSubTab === 'categories') {
      renderStorageCategories(host, summary, {
        onDownload: (entry) => void this.downloadEntry(entry),
        onDeleteLargeFile: async (f) => {
          await this.confirmDelete([{ name: f.name, path: f.path }]);
          void this.scanStorage(true);
        },
      });
    } else if (this.storageSubTab === 'folders') {
      renderStorageFolders(host, summary, (folderPath) => {
        this.currentPath = normalizeRemotePath(folderPath);
        this.selectTab('files');
      });
    } else {
      renderStorageApps(host, summary, (pkg, label) => {
        // Launching a window is a casting action, not a file operation.
        // Do not route an app selected on another phone to the cast target.
        const active = this.app.companion.getFileRoute();
        if (!this.route?.isOnline() || active?.client !== this.client) {
          this.app.showToast(t('fm.selectCastTarget'));
          return;
        }
        this.app.launchPopoutByPackage(pkg, label);
      });
    }
  }

  // ==================== WIRELESS APK INSTALLER ====================

  _renderApkProgress(opts) {
    renderApkProgressCard(opts, this.el);
  }

  async uploadAndInstallApk(file) {
    if (this.apkInstallBusy) {
      this.app.showToast(t('fm.apkBusyToast'));
      return;
    }
    const format = inferApkFormat(file.name);
    if (!format) {
      this.app.showToast(t('fm.apkBadFormatToast'));
      return;
    }
    this.apkInstallBusy = true;
    this._renderApkProgress({
      stageLabel: t('fm.apkUploading', { name: file.name }),
      progress: 5,
      detail: t('fm.apkUploadDetail', { size: formatBytes(file.size), format: format.toUpperCase() }),
    });

    try {
      const ack = await this.client.uploadFile(file, {
        remoteName: '@apk_stage/' + file.name,
        onProgress: (sent, total) => {
          const pct = total > 0 ? Math.round((sent / total) * 45) : 45;
          this._renderApkProgress({
            stageLabel: t('fm.apkUploadingProgress', { name: file.name, pct: Math.round((sent / Math.max(1, total)) * 100) }),
            progress: pct,
            detail: `${formatBytes(sent)} / ${formatBytes(total)}`,
          });
        },
      });
      await this._runApkInstall(ack.remotePath, format);
    } catch (err) {
      this._renderApkProgress({
        stageLabel: t('fm.apkUploadFail'),
        progress: 100,
        detail: err?.message || t('common.unknownError'),
        tone: 'error',
      });
    } finally {
      this.apkInstallBusy = false;
    }
  }

  async installRemoteApk(remotePath) {
    this.selectTab('apk');
    if (this.apkInstallBusy) {
      this.app.showToast(t('fm.apkBusyToast'));
      return;
    }
    const format = inferApkFormat(remotePath);
    if (!format) {
      this.app.showToast(t('fm.apkUnsupportedToast'));
      return;
    }
    this.apkInstallBusy = true;
    try {
      await this._runApkInstall(remotePath, format);
    } catch (err) {
      this._renderApkProgress({
        stageLabel: t('fm.apkInstallFail'),
        progress: 100,
        detail: err?.message || t('common.unknownError'),
        tone: 'error',
      });
    } finally {
      this.apkInstallBusy = false;
    }
  }

  async _runApkInstall(remotePath, format) {
    const replaceExisting = this.el('fmApkReplaceCheck') ? this.el('fmApkReplaceCheck').checked : true;
    const allowDowngrade = this.el('fmApkDowngradeCheck') ? this.el('fmApkDowngradeCheck').checked : false;
    this._renderApkProgress({
      stageLabel: t('fm.apkSentPreparing'),
      progress: 50,
      detail: remotePath,
    });
    const res = await this.client.installApk(remotePath, {
      format,
      replaceExisting,
      allowDowngrade,
      onStatus: (st) => {
        const mappedPct = 50 + Math.round((st.progress || 0) * 0.5);
        const stageKey = APK_STAGE_KEYS[st.stage];
        this._renderApkProgress({
          stageLabel: stageKey ? t(stageKey) : (st.stage || t('fm.apkInstallingFallback')),
          progress: mappedPct,
          detail: st.message || st.packageName || remotePath,
          tone: st.stage === 'succeeded' ? 'ok' : st.stage === 'failed' ? 'error' : '',
        });
      },
    });
    this._renderApkProgress({
      stageLabel: t('fm.apkStageSucceeded'),
      progress: 100,
      detail: res.packageName ? t('fm.apkSuccessDetailPkg', { pkg: res.packageName }) : (res.message || t('fm.apkSuccessDetailDefault')),
      tone: 'ok',
    });
    this.app.showToast(t('fm.apkSuccessToast', { pkg: res.packageName ? ` (${res.packageName})` : '' }));
  }
}
