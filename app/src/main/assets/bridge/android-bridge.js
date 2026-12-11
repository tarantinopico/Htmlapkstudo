(() => {
  'use strict';
  if (window.AndroidBridge && window.AndroidBridge.__initialized) {
    return;
  }

  const TRANSPORT_NAME = '__androidBridgeTransport';
  const PENDING = new Map();
  const LISTENERS = new Map(); // eventName -> Map<subId, fn>
  const SUB_TO_EVENT = new Map(); // subId -> eventName

  let nextSeq = 1;
  let readyPromise = null;
  let handshakeResult = null;

  class BridgeError extends Error {
    constructor(code, message, details) {
      super(message || 'Bridge error');
      this.name = 'BridgeError';
      this.code = code || 'INTERNAL_ERROR';
      if (details !== undefined) {
        this.details = details;
      }
    }
  }

  function makeId() {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
      return crypto.randomUUID();
    }
    return `rpc_${Date.now()}_${nextSeq++}`;
  }

  function getTransport() {
    return window[TRANSPORT_NAME] || null;
  }

  function rejectAllPending(code, message) {
    for (const [id, entry] of PENDING.entries()) {
      PENDING.delete(id);
      entry.reject(new BridgeError(code, message));
    }
  }

  function handleIncomingMessage(rawEvent) {
    let payload;
    try {
      payload = typeof rawEvent.data === 'string' ? JSON.parse(rawEvent.data) : rawEvent.data;
    } catch (_) {
      return;
    }
    if (!payload || typeof payload !== 'object') return;

    if (typeof payload.event === 'string') {
      const listeners = LISTENERS.get(payload.event);
      if (listeners) {
        for (const cb of Array.from(listeners.values())) {
          try {
            cb(payload.data);
          } catch (err) {
            setTimeout(() => {
              if (typeof console !== 'undefined' && console.error) {
                console.error('[AndroidBridge event callback error]', err);
              }
            }, 0);
          }
        }
      }
      return;
    }

    if (typeof payload.id === 'string') {
      const pending = PENDING.get(payload.id);
      if (!pending) return;
      PENDING.delete(payload.id);
      if (payload.ok) {
        pending.resolve(payload.result);
      } else {
        const err = payload.error || {};
        pending.reject(new BridgeError(err.code || 'INTERNAL_ERROR', err.message || 'Unknown error', err.details));
      }
    }
  }

  function attachTransportListener() {
    const transport = getTransport();
    if (!transport) return false;
    if (!transport.__bridgeBound) {
      transport.onmessage = handleIncomingMessage;
      transport.__bridgeBound = true;
    }
    return true;
  }

  function invoke(method, args = []) {
    const transport = getTransport();
    if (!transport || typeof transport.postMessage !== 'function') {
      return Promise.reject(new BridgeError('NOT_SUPPORTED', 'AndroidBridge transport is not available in this WebView.'));
    }
    if (!handshakeResult && method !== 'bridge.handshake') {
      return Promise.reject(new BridgeError('NOT_READY', 'Call await AndroidBridge.ready() before invoking SDK methods.'));
    }
    attachTransportListener();
    const id = makeId();
    return new Promise((resolve, reject) => {
      PENDING.set(id, { resolve, reject });
      try {
        transport.postMessage(JSON.stringify({ id, method, args }));
      } catch (err) {
        PENDING.delete(id);
        reject(new BridgeError('INTERNAL_ERROR', err && err.message ? err.message : String(err)));
      }
    });
  }

  function cleanArgs(list) {
    // Trim trailing undefined args so native schema arity stays clean
    const copy = list.slice();
    while (copy.length > 0 && copy[copy.length - 1] === undefined) {
      copy.pop();
    }
    return copy.map((v) => (v === undefined ? null : v));
  }

  function call(method, ...args) {
    return invoke(method, cleanArgs(args));
  }

  window.addEventListener('pagehide', () => {
    rejectAllPending('CANCELLED', 'Page unloaded');
    LISTENERS.clear();
    SUB_TO_EVENT.clear();
  });

  const AndroidBridge = {
    __initialized: true,
    apiVersion: '1.0.0',

    ready() {
      if (handshakeResult) {
        return Promise.resolve(handshakeResult);
      }
      if (readyPromise) {
        return readyPromise;
      }
      if (!attachTransportListener()) {
        return Promise.reject(new BridgeError('NOT_SUPPORTED', 'Native WebMessageListener bridge is unavailable.'));
      }
      readyPromise = invoke('bridge.handshake', [])
        .then((res) => {
          handshakeResult = res;
          if (res && typeof res.apiVersion === 'string') {
            AndroidBridge.apiVersion = res.apiVersion;
          }
          return res;
        })
        .catch((err) => {
          readyPromise = null;
          throw err;
        });
      return readyPromise;
    },

    permissions: {
      check: (name) => call('permissions.check', name),
      request: (name) => call('permissions.request', name),
      getAll: () => call('permissions.getAll'),
      openSettings: () => call('permissions.openSettings')
    },

    files: {
      getRoots: () => call('files.getRoots'),
      list: (directory, options) => call('files.list', directory, options),
      stat: (ref) => call('files.stat', ref),
      exists: (ref) => call('files.exists', ref),
      getParent: (ref) => call('files.getParent', ref),
      search: (directory, query, options) => call('files.search', directory, query, options),
      getStorageInfo: (ref) => call('files.getStorageInfo', ref),
      getMimeType: (ref) => call('files.getMimeType', ref),
      mkdir: (parent, name) => call('files.mkdir', parent, name),
      createFile: (parent, name, mimeType) => call('files.createFile', parent, name, mimeType),
      readText: (ref, options) => call('files.readText', ref, options),
      writeText: (ref, text) => call('files.writeText', ref, text),
      readBytes: (ref, offset, length) => call('files.readBytes', ref, offset, length),
      writeBytes: (ref, base64, options) => call('files.writeBytes', ref, base64, options),
      append: (ref, text) => call('files.append', ref, text),
      copy: (source, destinationDir, options) => call('files.copy', source, destinationDir, options),
      move: (source, destinationDir, options) => call('files.move', source, destinationDir, options),
      rename: (ref, newName, options) => call('files.rename', ref, newName, options),
      delete: (ref, options) => call('files.delete', ref, options),
      zip: (sources, destinationDir, archiveName, options) => call('files.zip', sources, destinationDir, archiveName, options),
      unzip: (archive, destinationDir, options) => call('files.unzip', archive, destinationDir, options),
      cancelOperation: (operationId) => call('files.cancelOperation', operationId),
      pickFile: (options) => call('files.pickFile', options),
      pickDirectory: (options) => call('files.pickDirectory', options),
      releaseGrant: (ref) => call('files.releaseGrant', ref),
      open: (ref, mimeType) => call('files.open', ref, mimeType),
      share: (refs) => call('files.share', refs),
      getThumbnail: (ref, options) => call('files.getThumbnail', ref, options),
      getContentUrl: (ref) => call('files.getContentUrl', ref),
      revokeContentUrl: (url) => call('files.revokeContentUrl', url)
    },

    haptics: {
      isSupported: () => call('haptics.isSupported'),
      vibrate: (ms) => call('haptics.vibrate', ms),
      pattern: (timings) => call('haptics.pattern', timings),
      click: () => call('haptics.click'),
      success: () => call('haptics.success'),
      error: () => call('haptics.error'),
      cancel: () => call('haptics.cancel')
    },

    clipboard: {
      readText: () => call('clipboard.readText'),
      writeText: (text) => call('clipboard.writeText', text),
      hasText: () => call('clipboard.hasText'),
      clear: () => call('clipboard.clear')
    },

    http: {
      request: (method, url, options) => call('http.request', method, url, options),
      get: (url, options) => call('http.get', url, options),
      post: (url, options) => call('http.post', url, options),
      put: (url, options) => call('http.put', url, options),
      patch: (url, options) => call('http.patch', url, options),
      delete: (url, options) => call('http.delete', url, options),
      download: (url, destinationDir, filename, options) => call('http.download', url, destinationDir, filename, options),
      upload: (url, file, options) => call('http.upload', url, file, options),
      cancel: (operationId) => call('http.cancel', operationId)
    },

    device: {
      getInfo: () => call('device.getInfo'),
      getBattery: () => call('device.getBattery'),
      getMemory: () => call('device.getMemory'),
      getStorage: () => call('device.getStorage'),
      getScreen: () => call('device.getScreen'),
      getNetwork: () => call('device.getNetwork'),
      getLocale: () => call('device.getLocale'),
      getTimeZone: () => call('device.getTimeZone'),
      getAppInfo: () => call('device.getAppInfo'),
      getCapabilities: () => call('device.getCapabilities')
    },

    systemUI: {
      setStatusBar: (options) => call('systemUI.setStatusBar', options),
      setNavigationBar: (options) => call('systemUI.setNavigationBar', options),
      setFullscreen: (enabled) => call('systemUI.setFullscreen', enabled),
      setEdgeToEdge: (enabled) => call('systemUI.setEdgeToEdge', enabled),
      getInsets: () => call('systemUI.getInsets')
    },

    app: {
      getInfo: () => call('app.getInfo'),
      exit: () => call('app.exit'),
      setBackHandler: (enabled) => call('app.setBackHandler', enabled),
      defaultBack: () => call('app.defaultBack'),
      openSettings: () => call('app.openSettings')
    },

    screen: {
      setOrientation: (mode) => call('screen.setOrientation', mode),
      setBrightness: (value) => call('screen.setBrightness', value),
      keepAwake: (enabled) => call('screen.keepAwake', enabled)
    },

    share: {
      text: (text, title) => call('share.text', text, title),
      files: (refs) => call('share.files', refs)
    },

    preferences: {
      get: (key) => call('preferences.get', key),
      set: (key, value) => call('preferences.set', key, value),
      has: (key) => call('preferences.has', key),
      remove: (key) => call('preferences.remove', key),
      keys: () => call('preferences.keys'),
      clear: () => call('preferences.clear')
    },

    dialog: {
      alert: (options) => call('dialog.alert', options),
      confirm: (options) => call('dialog.confirm', options),
      prompt: (options) => call('dialog.prompt', options)
    },

    events: {
      on(name, callback) {
        if (typeof name !== 'string' || !name) {
          throw new BridgeError('INVALID_ARGUMENT', 'Event name must be a non-empty string.');
        }
        if (typeof callback !== 'function') {
          throw new BridgeError('INVALID_ARGUMENT', 'Event callback must be a function.');
        }
        const subId = makeId();
        let map = LISTENERS.get(name);
        if (!map) {
          map = new Map();
          LISTENERS.set(name, map);
        }
        map.set(subId, callback);
        SUB_TO_EVENT.set(subId, name);
        return subId;
      },

      off(subscriptionId) {
        if (typeof subscriptionId !== 'string') return false;
        const eventName = SUB_TO_EVENT.get(subscriptionId);
        if (!eventName) return false;
        SUB_TO_EVENT.delete(subscriptionId);
        const map = LISTENERS.get(eventName);
        if (!map) return false;
        const removed = map.delete(subscriptionId);
        if (map.size === 0) LISTENERS.delete(eventName);
        return removed;
      }
    }
  };

  Object.defineProperty(window, 'AndroidBridge', {
    value: AndroidBridge,
    writable: false,
    configurable: false,
    enumerable: true
  });
})();
