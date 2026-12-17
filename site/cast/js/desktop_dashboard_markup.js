// Parsed from checked-in markup; device data is assigned only as DOM text.
const MARKUP = `    <section class="device-dash" aria-labelledby="deviceDashboardHeading" hidden>
      <header class="dash-bar">
        <div>
          <p class="dash-kicker">OPALCAST / LINK</p>
          <h2 id="deviceDashboardHeading" data-dash-i18n="deviceDash.title">Device dashboard</h2>
        </div>
        <label class="dash-device-switch" data-ref="switch" hidden>
          <span data-dash-i18n="deviceDash.select">Device</span>
          <select data-ref="select" data-dash-i18n-aria="deviceDash.select" aria-label="Device"></select>
        </label>
        <button type="button" class="dash-square" data-ref="close" data-icon="close" hidden
          data-dash-i18n-aria="common.close" data-dash-i18n-title="common.close" aria-label="Close"></button>
      </header>
      <div class="dash-hero" data-ref="hero">
        <div class="dash-hero-content">
          <h3 data-ref="deviceName" dir="auto"></h3>
          <div class="dash-links" data-ref="links" role="status"></div>
          <div class="dash-hero-actions" data-ref="heroActions">
            <button type="button" class="dash-primary" data-ref="cast" data-icon="cast"><span data-ref="castLabel"></span></button>
            <button type="button" class="dash-secondary" data-ref="apps" data-icon="apps"><span data-dash-i18n="deviceDash.apps">App windows</span></button>
            <button type="button" class="dash-primary" data-ref="connect" data-icon="refresh"><span data-dash-i18n="deviceDash.reconnect">Reconnect</span></button>
          </div>
          <p class="dash-link-note" data-ref="linkNote" hidden></p>
        </div>
        <!-- A schematic Android device, not a screenshot or a model-specific rendering. -->
        <svg class="dash-hero-art" viewBox="0 0 420 260" aria-hidden="true" focusable="false">
          <defs>
            <linearGradient id="dashArtHalo" x2="1" y2="1">
              <stop stop-color="#77ecdb" stop-opacity=".55" />
              <stop offset="1" stop-color="#94a9ff" stop-opacity=".25" />
            </linearGradient>
            <linearGradient id="dashArtCase" x2="1" y2="1">
              <stop stop-color="#e3faff" /><stop offset=".4" stop-color="#6a8eb7" />
              <stop offset="1" stop-color="#172843" />
            </linearGradient>
            <linearGradient id="dashArtScreen" x2="1" y2="1">
              <stop stop-color="#163552" /><stop offset=".46" stop-color="#226874" /><stop offset="1" stop-color="#3b557b" />
            </linearGradient>
            <linearGradient id="dashArtGlass" x2="1" y2="1">
              <stop stop-color="#d8ffff" stop-opacity=".95" /><stop offset="1" stop-color="#84c9e8" stop-opacity=".15" />
            </linearGradient>
          </defs>
          <ellipse cx="226" cy="139" rx="155" ry="73" fill="url(#dashArtHalo)" transform="rotate(-24 226 139)" />
          <g fill="none" stroke="currentColor" opacity=".32">
            <ellipse cx="225" cy="143" rx="175" ry="57" transform="rotate(-23 225 143)" />
            <ellipse cx="225" cy="143" rx="186" ry="70" transform="rotate(-23 225 143)" stroke-dasharray="3 6" />
            <path d="M48 155h22m-11-11v22M348 52h18m-9-9v18m-13 122h14m-7-7v14" />
          </g>
          <g transform="translate(155 12) rotate(13 57 110)" class="dash-art-phone">
            <rect x="5" y="4" width="117" height="220" rx="25" fill="#3a5974" />
            <rect x="1" y="1" width="116" height="219" rx="25" fill="url(#dashArtCase)" stroke="#d4f8ff" stroke-opacity=".7" />
            <rect x="6" y="6" width="106" height="209" rx="20" fill="#14243b" />
            <rect x="9" y="9" width="100" height="203" rx="17" fill="url(#dashArtScreen)" />
            <path d="M13 177c39-38 51-83 91-92v90a34 34 0 0 1-30 29H27a15 15 0 0 1-14-16z" fill="url(#dashArtGlass)" opacity=".48" />
            <path d="M9 117c38 9 63-35 100-41M9 124c41 9 65-33 100-42" fill="none" stroke="#afffe9" opacity=".32" />
            <circle cx="59" cy="18" r="4" fill="#101c2e" /><circle cx="59" cy="18" r="1.5" fill="#8294b6" opacity=".85" />
            <path d="M43 202h32" stroke="#f0f8ff" stroke-width="2.5" stroke-linecap="round" opacity=".8" />
            <rect x="36" y="79" width="45" height="45" rx="16" fill="#d5fff1" fill-opacity=".19" stroke="#cafff0" stroke-opacity=".65" />
            <path d="M47 104h7l5-10 4 15 3-6h5" fill="none" stroke="#caffed" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
          </g>
          <g class="dash-art-bubble" transform="translate(284 123)" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <rect x="0" y="0" width="58" height="58" rx="19" fill="url(#dashArtGlass)" stroke-opacity=".43" />
            <path d="m23 29 4 4 8-9M19 23a10 10 0 0 1 10-10m10 27a10 10 0 0 1-10 10" />
          </g>
        </svg>
      </div>
      <section class="dash-facts" data-ref="facts" data-dash-i18n-aria="deviceDash.status" aria-label="Device status" hidden></section>
      <div class="dash-panels" data-ref="panels" hidden>
        <section class="dash-panel dash-tools" data-ref="tools" aria-labelledby="deviceDashboardTools">
          <div class="dash-panel-top">
            <h3 id="deviceDashboardTools" data-dash-i18n="deviceDash.tools">Quick actions</h3>
            <button type="button" class="dash-square" data-ref="refresh" data-icon="refresh"
              data-dash-i18n-title="deviceDash.refresh" data-dash-i18n-aria="deviceDash.refresh" aria-label="Refresh status"></button>
          </div>
          <div class="dash-tools-grid">
            <button type="button" class="dash-tool" data-ref="files" data-icon="files"><span data-dash-i18n="companion.btnFiles">Phone files</span></button>
            <button type="button" class="dash-tool" data-ref="clipboard" data-icon="clipboard"><span data-dash-i18n="deviceDash.clipboard">Clipboard</span></button>
            <button type="button" class="dash-tool" data-ref="storage" data-icon="storage"><span data-dash-i18n="companion.btnStorage">Storage analyzer</span></button>
            <button type="button" class="dash-tool" data-ref="apk" data-icon="install"><span data-dash-i18n="companion.btnApk">Wireless APK</span></button>
            <button type="button" class="dash-tool" data-ref="dialer" data-icon="phone"><span data-dash-i18n="companion.btnDialer">Quick dialer</span></button>
            <button type="button" class="dash-tool" data-ref="media" data-icon="play"><span data-ref="mediaLabel"></span></button>
          </div>
        </section>
        <section class="dash-panel dash-notifs" aria-labelledby="deviceDashboardNotifications">
          <div class="dash-panel-top">
            <h3 id="deviceDashboardNotifications" data-dash-i18n="deviceDash.notifications">Phone notifications</h3>
            <span class="dash-counter" data-ref="count" hidden></span>
          </div>
          <div class="dash-notif-summary">
            <span class="dash-notif-icon" data-icon="bell" aria-hidden="true"></span>
            <p data-ref="notifSummary"></p>
            <button type="button" class="dash-secondary" data-ref="notifications" aria-expanded="false" aria-controls="deviceDashboardNotifList">
              <span data-ref="notifToggle"></span>
            </button>
          </div>
          <div id="deviceDashboardNotifList" class="companion-notif-list dash-notif-list" data-ref="list" hidden></div>
        </section>
      </div>
    </section>`;

export function makeDashboardMarkup() {
  const template = document.createElement('template');
  template.innerHTML = MARKUP;
  return template.content.firstElementChild;
}
