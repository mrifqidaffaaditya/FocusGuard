package com.focusguard.browser.spoof

import kotlinx.serialization.json.Json

/**
 * The script below is injected at document start, before page scripts run.
 *
 * Design notes:
 *  - Patched accessors check a single `state.enabled` flag, so turning the
 *    toggle on/off takes effect immediately without reloading the page.
 *  - Properties are installed as non-configurable to make it hard for page
 *    scripts to replace them again.
 *  - Event guards are capture listeners registered before page listeners, so
 *    blur/visibilitychange/pagehide never reach the page while spoofing is on.
 */
object InjectedScripts {

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun bootstrap(config: SpoofConfig): String {
        val configJson = json.encodeToString(SpoofConfig.serializer(), config)
        return TEMPLATE.replace("__FG_CONFIG__", configJson)
    }

    private const val TEMPLATE = """(function () {
  'use strict';
  if (window.__fg && window.__fg.__installed) { return; }

  var CFG = __FG_CONFIG__;
  var state = {
    config: CFG || {},
    enabled: false,
    errors: [],
    patches: {}
  };

  try {
    var origin = location.origin;
    state.enabled = !!CFG.enabledByDefault;
    if (CFG.enabledOrigins && CFG.enabledOrigins.indexOf(origin) >= 0) { state.enabled = true; }
    if (CFG.disabledOrigins && CFG.disabledOrigins.indexOf(origin) >= 0) { state.enabled = false; }
  } catch (e) {
    state.enabled = !!CFG.enabledByDefault;
  }

  function fail(name, e) {
    var message = name + ':' + (e && e.message ? e.message : String(e));
    if (state.errors.length < 20) { state.errors.push(message); }
  }

  function log(message) {
    try {
      if (state.config.logging && window.FocusGuardBridge && window.FocusGuardBridge.log) {
        window.FocusGuardBridge.log(String(message));
      }
    } catch (e) {}
  }

  function define(target, prop, descriptor, name) {
    try {
      Object.defineProperty(target, prop, descriptor);
      state.patches[name || prop] = true;
    } catch (e) {
      fail(name || prop, e);
    }
  }

  var doc = document;
  var docProto = Document.prototype;
  var hiddenDesc = Object.getOwnPropertyDescriptor(docProto, 'hidden');
  var visDesc = Object.getOwnPropertyDescriptor(docProto, 'visibilityState');
  var webkitHiddenDesc = Object.getOwnPropertyDescriptor(docProto, 'webkitHidden');
  var webkitVisDesc = Object.getOwnPropertyDescriptor(docProto, 'webkitVisibilityState');
  var realHasFocus = docProto.hasFocus;

  function readHidden(self) {
    try { return hiddenDesc && hiddenDesc.get ? hiddenDesc.get.call(self) : false; } catch (e) { return false; }
  }

  function readVisibility(self) {
    try { return visDesc && visDesc.get ? visDesc.get.call(self) : 'visible'; } catch (e) { return 'visible'; }
  }

  function readWebkitHidden(self) {
    try { return webkitHiddenDesc && webkitHiddenDesc.get ? webkitHiddenDesc.get.call(self) : readHidden(self); } catch (e) { return readHidden(self); }
  }

  function readWebkitVisibility(self) {
    try { return webkitVisDesc && webkitVisDesc.get ? webkitVisDesc.get.call(self) : readVisibility(self); } catch (e) { return readVisibility(self); }
  }

  function hiddenGetter() { return state.enabled ? false : readHidden(this); }
  function visibilityGetter() { return state.enabled ? 'visible' : readVisibility(this); }
  function webkitHiddenGetter() { return state.enabled ? false : readWebkitHidden(this); }
  function webkitVisibilityGetter() { return state.enabled ? 'visible' : readWebkitVisibility(this); }

  define(docProto, 'hidden', { configurable: false, enumerable: true, get: hiddenGetter }, 'hidden');
  define(doc, 'hidden', { configurable: false, enumerable: true, get: hiddenGetter }, 'hidden');
  define(docProto, 'visibilityState', { configurable: false, enumerable: true, get: visibilityGetter }, 'visibilityState');
  define(doc, 'visibilityState', { configurable: false, enumerable: true, get: visibilityGetter }, 'visibilityState');
  define(docProto, 'webkitHidden', { configurable: false, enumerable: true, get: webkitHiddenGetter }, 'webkitHidden');
  define(doc, 'webkitHidden', { configurable: false, enumerable: true, get: webkitHiddenGetter }, 'webkitHidden');
  define(docProto, 'webkitVisibilityState', { configurable: false, enumerable: true, get: webkitVisibilityGetter }, 'webkitVisibilityState');
  define(doc, 'webkitVisibilityState', { configurable: false, enumerable: true, get: webkitVisibilityGetter }, 'webkitVisibilityState');

  function hasFocusPatched() {
    if (state.enabled) { return true; }
    try { return realHasFocus ? realHasFocus.apply(this, arguments) : true; } catch (e) { return true; }
  }

  define(docProto, 'hasFocus', { configurable: false, writable: false, value: hasFocusPatched }, 'hasFocus');
  define(doc, 'hasFocus', { configurable: false, writable: false, value: hasFocusPatched }, 'hasFocus');

  var blockedTypes = { blur: 1, visibilitychange: 1, pagehide: 1 };

  function guard(event) {
    if (!state.enabled) { return; }
    if (!blockedTypes[event.type]) { return; }
    try { event.stopImmediatePropagation(); } catch (e) {}
    try { event.preventDefault(); } catch (e) {}
    log('blocked:' + event.type);
  }

  var guardTargets = [window, doc];
  for (var i = 0; i < guardTargets.length; i++) {
    try {
      guardTargets[i].addEventListener('blur', guard, true);
      guardTargets[i].addEventListener('visibilitychange', guard, true);
      guardTargets[i].addEventListener('pagehide', guard, true);
    } catch (e) {
      fail('events', e);
    }
  }
  state.patches.events = true;

  var storedOnBlur = null;
  var storedOnFocus = null;
  try {
    Object.defineProperty(window, 'onblur', {
      configurable: true,
      enumerable: true,
      get: function () { return storedOnBlur; },
      set: function (fn) { storedOnBlur = fn; }
    });
    Object.defineProperty(window, 'onfocus', {
      configurable: true,
      enumerable: true,
      get: function () { return storedOnFocus; },
      set: function (fn) { storedOnFocus = fn; }
    });
    state.patches.onblur = true;
    state.patches.onfocus = true;
  } catch (e) {
    fail('windowHandlers', e);
  }

  window.addEventListener('blur', function (event) {
    if (state.enabled) { return; }
    if (typeof storedOnBlur === 'function') {
      try { storedOnBlur.call(window, event); } catch (e) {}
    }
  }, false);

  window.addEventListener('focus', function (event) {
    if (state.enabled) { return; }
    if (typeof storedOnFocus === 'function') {
      try { storedOnFocus.call(window, event); } catch (e) {}
    }
  }, false);

  var realRequestFullscreen = Element.prototype.requestFullscreen || Element.prototype.webkitRequestFullscreen;

  function requestFullscreenStub() {
    var element = this;
    if (!state.enabled) {
      if (realRequestFullscreen) { return realRequestFullscreen.apply(element, arguments); }
      return Promise.reject(new TypeError('Fullscreen tidak didukung'));
    }
    try {
      if (realRequestFullscreen) {
        var result = realRequestFullscreen.apply(element, arguments);
        if (result && result.catch) { result.catch(function () {}); }
        return result || Promise.resolve();
      }
    } catch (e) {}
    try { doc.dispatchEvent(new Event('fullscreenchange')); } catch (e) {}
    return Promise.resolve();
  }

  define(Element.prototype, 'requestFullscreen', { configurable: true, writable: true, value: requestFullscreenStub }, 'requestFullscreen');
  define(Element.prototype, 'webkitRequestFullscreen', { configurable: true, writable: true, value: requestFullscreenStub }, 'webkitRequestFullscreen');
  define(Element.prototype, 'webkitRequestFullScreen', { configurable: true, writable: true, value: requestFullscreenStub }, 'webkitRequestFullScreen');

  var fallbackUa = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36';
  var realUaDesc = Object.getOwnPropertyDescriptor(Navigator.prototype, 'userAgent');

  function uaGetter() {
    if (state.enabled && state.config.uaSpoof) {
      return state.config.uaString || fallbackUa;
    }
    try { return realUaDesc && realUaDesc.get ? realUaDesc.get.call(this) : fallbackUa; } catch (e) { return fallbackUa; }
  }

  define(Navigator.prototype, 'userAgent', { configurable: true, enumerable: true, get: uaGetter }, 'userAgent');

  var realRtc = window.RTCPeerConnection;
  try {
    Object.defineProperty(window, 'RTCPeerConnection', {
      configurable: true,
      get: function () { return (state.enabled && state.config.blockWebRtc) ? undefined : realRtc; },
      set: function (value) { realRtc = value; }
    });
    state.patches.rtc = true;
  } catch (e) {
    fail('rtc', e);
  }

  function guardIframes() {
    try {
      var frames = doc.getElementsByTagName('iframe');
      for (var j = 0; j < frames.length; j++) {
        try {
          var frameDoc = frames[j].contentDocument;
          if (!frameDoc || frameDoc.__fgGuarded) { continue; }
          frameDoc.__fgGuarded = true;
          frameDoc.addEventListener('visibilitychange', guard, true);
          frameDoc.addEventListener('pagehide', guard, true);
        } catch (e) {}
      }
    } catch (e) {}
  }

  var mutationScheduled = false;
  function scheduleIframeGuard() {
    if (mutationScheduled) { return; }
    mutationScheduled = true;
    setTimeout(function () {
      mutationScheduled = false;
      guardIframes();
    }, 50);
  }

  try {
    var observer = new MutationObserver(scheduleIframeGuard);
    observer.observe(doc.documentElement || doc, { childList: true, subtree: true });
    state.patches.mutationObserver = true;
  } catch (e) {
    fail('mutationObserver', e);
  }
  scheduleIframeGuard();

  try {
    Object.defineProperty(window, '__fg', {
      configurable: true,
      enumerable: false,
      writable: false,
      value: {
        __installed: true,
        version: '1.0',
        setEnabled: function (value) {
          state.enabled = !!value;
          log('spoof:' + (state.enabled ? 'on' : 'off'));
          return state.enabled;
        },
        setConfig: function (next) {
          if (next) {
            for (var key in next) {
              if (Object.prototype.hasOwnProperty.call(next, key)) {
                state.config[key] = next[key];
              }
            }
          }
          return true;
        },
        isEnabled: function () { return state.enabled; },
        status: function () {
          return {
            installed: true,
            enabled: state.enabled,
            hidden: doc.hidden,
            visibilityState: doc.visibilityState,
            hasFocus: doc.hasFocus(),
            errors: state.errors.slice(0),
            patches: state.patches,
            origin: (function () { try { return location.origin; } catch (e) { return ''; } })()
          };
        }
      }
    });
  } catch (e) {
    fail('__fg', e);
  }

  // Route window.open()/target=_blank into a real FocusGuard tab instead of a
  // popup window that WebView cannot display.
  try {
    var realOpen = window.open;
    window.open = function (url) {
      try {
        if (url && window.FocusGuardBridge && window.FocusGuardBridge.openUrl) {
          var targetUrl = String(url);
          try { targetUrl = new URL(targetUrl, location.href).href; } catch (e) {}
          window.FocusGuardBridge.openUrl(targetUrl);
          return null;
        }
      } catch (e) {}
      try {
        return realOpen ? realOpen.apply(window, arguments) : null;
      } catch (e) {
        return null;
      }
    };
    state.patches.windowOpen = true;
  } catch (e) {
    fail('windowOpen', e);
  }

  try {
    doc.addEventListener('click', function (event) {
      var node = event.target;
      while (node && node.tagName !== 'A') { node = node.parentNode; }
      if (!node || !node.href) { return; }
      if (!/^https?:/i.test(node.href)) { return; }
      var target = (node.getAttribute('target') || '').toLowerCase();
      if (target !== '_blank') { return; }
      try {
        event.preventDefault();
        event.stopPropagation();
        if (window.FocusGuardBridge && window.FocusGuardBridge.openUrl) {
          window.FocusGuardBridge.openUrl(String(node.href));
        }
      } catch (e) {}
    }, true);
    state.patches.newTabLinks = true;
  } catch (e) {
    fail('newTabLinks', e);
  }

  log('spoof-ready:' + (state.enabled ? 'on' : 'off'));
})();"""
}
