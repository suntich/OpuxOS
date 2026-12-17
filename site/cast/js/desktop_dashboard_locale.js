import { formatMessage, getActiveLocale, t } from './i18n.js';

const messages = {
  en: {
    "title": "Device dashboard",
    "select": "Connected device",
    "status": "Device status",
    "tools": "Quick actions",
    "apps": "App windows",
    "reconnect": "Reconnect",
    "returnCast": "Back to cast",
    "usb": "USB",
    "lan": "Local network",
    "castLink": "Cast connected · {via}",
    "companionLink": "Companion online · {via}",
    "castOnlyNote": "Casting is active. Connect this device in Companion mode to see its status and tools.",
    "offlineNote": "Waiting for a device connection. Tools and notifications are unavailable offline.",
    "allTools": "All background tools and notifications",
    "refresh": "Refresh device status",
    "battery": "Battery",
    "network": "Phone network",
    "storage": "Storage",
    "free": "{size} free",
    "total": "{size} total",
    "net.wifi": "Wi-Fi",
    "net.ethernet": "Ethernet",
    "net.cellular": "Mobile data",
    "net.vpn": "VPN",
    "net.other": "Other",
    "clipboard": "Clipboard",
    "mediaPause": "Pause playback",
    "mediaPlay": "Resume playback",
    "notifications": "Phone notifications",
    "notifReady": "Notifications shared by this phone.",
    "notifEmpty": "No synced notifications.",
    "showNotifications": "Open",
    "hideNotifications": "Hide",
    "notifPermission": "If notifications aren’t arriving, enable notification mirroring and grant access on your phone.",
    "dialerScope": "Dialing on {name}"
  },
  'zh-CN': {
    "title": "设备面板",
    "select": "选择设备",
    "status": "设备状态",
    "tools": "快捷功能",
    "apps": "应用小窗",
    "reconnect": "重新连接",
    "returnCast": "返回投屏",
    "usb": "USB",
    "lan": "局域网",
    "castLink": "投屏已连接 · {via}",
    "companionLink": "互联在线 · {via}",
    "castOnlyNote": "只建立了投屏连接。连上这台设备的后台互联，就能查看设备状态和使用互联工具。",
    "offlineNote": "等待设备重新连接。离线时不显示设备数据和通知。",
    "allTools": "所有设备的后台工具与通知",
    "refresh": "刷新设备状态",
    "battery": "电量",
    "network": "手机网络",
    "storage": "储存空间",
    "free": "{size} 可用",
    "total": "共 {size}",
    "net.wifi": "Wi-Fi",
    "net.ethernet": "有线网络",
    "net.cellular": "移动网络",
    "net.vpn": "VPN",
    "net.other": "其他网络",
    "clipboard": "剪贴板",
    "mediaPause": "暂停播放",
    "mediaPlay": "继续播放",
    "notifications": "手机通知",
    "notifReady": "查看这台手机已同步的通知。",
    "notifEmpty": "暂未收到同步通知。",
    "showNotifications": "查看",
    "hideNotifications": "收起",
    "notifPermission": "若收不到通知，请在手机上开启通知镜像并授权。",
    "dialerScope": "在 {name} 上拨号"
  },
};

export function dashboardT(key, params) {
  if (!key.startsWith('deviceDash.')) return t(key, params);
  const shortKey = key.slice('deviceDash.'.length);
  return formatMessage(messages[getActiveLocale()]?.[shortKey] ?? messages.en[shortKey] ?? key, params);
}

export function localizeDashboard(root) {
  for (const [attribute, target] of [['data-dash-i18n', null], ['data-dash-i18n-aria', 'aria-label'], ['data-dash-i18n-title', 'title']]) {
    for (const node of root.querySelectorAll('[' + attribute + ']')) {
      const value = dashboardT(node.getAttribute(attribute));
      if (target) node.setAttribute(target, value);
      else node.textContent = value;
    }
  }
}
