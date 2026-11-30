package com.focusguard.browser.spoof

import kotlinx.serialization.json.Json

/**
 * The script below is injected at document start, before page scripts run.
 *
 * Design notes:
 *  - Function.prototype.toString camouflage: all hooked native functions return
 *    "[native code]" so tamper-checks and proctoring scripts cannot detect overrides.
 *  - Framerate Virtualizer: requestAnimationFrame continues smoothly even when
 *    backgrounded or throttled, defeating anti-cheat framerate anomaly checks.
 *  - Micro-Interaction Heartbeat: subtle synthetic pointer/mouse events every 4-8s
 *    reset idle timers without interrupting user activity.
 *  - Stealth isolation: hides internal globals (__fg, FocusGuardBridge) from property
 *    enumeration.
 *  - Patched accessors check a single `state.enabled` flag, so turning the
 *    toggle on/off takes effect immediately without reloading the page.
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
    if (origin && (origin.indexOf('accounts.google.com') >= 0 || origin.indexOf('accounts.google.') >= 0)) {
      state.enabled = false;
    }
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

  // Camouflage: Function.prototype.toString returns '[native code]' for patched functions
  var realFnToString = Function.prototype.toString;
  var patchedMap = (typeof WeakMap === 'function') ? new WeakMap() : null;
  var patchedFallback = [];

  function registerNativeHook(fn, nativeName) {
    if (!fn) { return fn; }
    try {
      if (patchedMap) {
        patchedMap.set(fn, nativeName);
      } else {
        patchedFallback.push({ fn: fn, name: nativeName });
      }
    } catch (e) {}
    return fn;
  }

  function patchedToString() {
    if (state.enabled) {
      var expectedName = null;
      if (patchedMap) {
        expectedName = patchedMap.get(this);
      } else {
        for (var k = 0; k < patchedFallback.length; k++) {
          if (patchedFallback[k].fn === this) {
            expectedName = patchedFallback[k].name;
            break;
          }
        }
      }
      if (expectedName !== null && expectedName !== undefined) {
        return 'function ' + expectedName + '() { [native code] }';
      }
      if (this === patchedToString) {
        return 'function toString() { [native code] }';
      }
    }
    return realFnToString.apply(this, arguments);
  }

  try {
    Object.defineProperty(Function.prototype, 'toString', {
      configurable: true,
      writable: true,
      value: patchedToString
    });
    registerNativeHook(patchedToString, 'toString');
  } catch (e) {
    fail('toStringHook', e);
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

  registerNativeHook(hiddenGetter, 'get hidden');
  registerNativeHook(visibilityGetter, 'get visibilityState');
  registerNativeHook(webkitHiddenGetter, 'get webkitHidden');
  registerNativeHook(webkitVisibilityGetter, 'get webkitVisibilityState');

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
  registerNativeHook(hasFocusPatched, 'hasFocus');

  define(docProto, 'hasFocus', { configurable: false, writable: false, value: hasFocusPatched }, 'hasFocus');
  define(doc, 'hasFocus', { configurable: false, writable: false, value: hasFocusPatched }, 'hasFocus');

  // Event Guard: block blur, visibilitychange, pagehide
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

  // Fullscreen Spoofing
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
  registerNativeHook(requestFullscreenStub, 'requestFullscreen');

  define(Element.prototype, 'requestFullscreen', { configurable: true, writable: true, value: requestFullscreenStub }, 'requestFullscreen');
  define(Element.prototype, 'webkitRequestFullscreen', { configurable: true, writable: true, value: requestFullscreenStub }, 'webkitRequestFullscreen');
  define(Element.prototype, 'webkitRequestFullScreen', { configurable: true, writable: true, value: requestFullscreenStub }, 'webkitRequestFullScreen');

  // Framerate Virtualizer (requestAnimationFrame & cancelAnimationFrame)
  // Keeps rAF loops executing smoothly at ~60fps even if Chromium throttles in background
  var realRaf = window.requestAnimationFrame || window.webkitRequestAnimationFrame;
  var realCaf = window.cancelAnimationFrame || window.webkitCancelAnimationFrame;
  var rafRegistry = {};
  var nextRafId = 1;
  var virtualClock = (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now();

  function patchedRaf(callback) {
    if (!state.enabled || typeof callback !== 'function') {
      return realRaf ? realRaf.call(window, callback) : setTimeout(callback, 16);
    }
    var id = nextRafId++;
    var fired = false;
    var now = (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now();
    if (now <= virtualClock) {
      virtualClock += 16.666;
    } else {
      virtualClock = now;
    }
    var stamp = virtualClock;

    function runCallback() {
      if (fired) { return; }
      fired = true;
      delete rafRegistry[id];
      try { callback(stamp); } catch (e) {}
    }

    var nativeId = null;
    if (realRaf) {
      try {
        nativeId = realRaf.call(window, function (t) {
          virtualClock = Math.max(virtualClock, t);
          runCallback();
        });
      } catch (e) {}
    }

    // Safety watchdog: if background throttling pauses rAF, fire smoothly via timer
    var watchdog = setTimeout(runCallback, 22);
    rafRegistry[id] = { nativeId: nativeId, watchdog: watchdog };
    return id;
  }

  function patchedCaf(id) {
    var entry = rafRegistry[id];
    if (entry) {
      delete rafRegistry[id];
      if (entry.watchdog) { clearTimeout(entry.watchdog); }
      if (entry.nativeId && realCaf) {
        try { realCaf.call(window, entry.nativeId); } catch (e) {}
      }
    } else if (realCaf) {
      try { realCaf.call(window, id); } catch (e) {}
    }
  }

  registerNativeHook(patchedRaf, 'requestAnimationFrame');
  registerNativeHook(patchedCaf, 'cancelAnimationFrame');
  define(window, 'requestAnimationFrame', { configurable: true, writable: true, value: patchedRaf }, 'requestAnimationFrame');
  define(window, 'cancelAnimationFrame', { configurable: true, writable: true, value: patchedCaf }, 'cancelAnimationFrame');

  // Micro-Interaction Heartbeat: subtle synthetic pointer/mouse events every 4-8s
  // Resets proctoring idle timers (Canvas, Moodle, Proctorio, etc.)
  function scheduleHeartbeat() {
    var delayMs = 4000 + Math.floor(Math.random() * 4000);
    setTimeout(function () {
      if (state.enabled) {
        try {
          var w = window.innerWidth || 360;
          var h = window.innerHeight || 640;
          var randX = Math.floor(Math.random() * (w - 20)) + 10;
          var randY = Math.floor(Math.random() * (h - 20)) + 10;
          if (typeof PointerEvent === 'function') {
            doc.dispatchEvent(new PointerEvent('pointermove', {
              bubbles: true,
              cancelable: true,
              clientX: randX,
              clientY: randY,
              screenX: randX,
              screenY: randY,
              pointerType: 'touch',
              isPrimary: true
            }));
          }
          doc.dispatchEvent(new MouseEvent('mousemove', {
            bubbles: true,
            cancelable: true,
            clientX: randX,
            clientY: randY,
            screenX: randX,
            screenY: randY
          }));
        } catch (e) {}
      }
      scheduleHeartbeat();
    }, delayMs);
  }
  scheduleHeartbeat();

  // User-Agent Spoofing
  var fallbackUa = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36';
  var realUaDesc = Object.getOwnPropertyDescriptor(Navigator.prototype, 'userAgent');

  function uaGetter() {
    if (state.enabled && state.config.uaSpoof) {
      return state.config.uaString || fallbackUa;
    }
    try { return realUaDesc && realUaDesc.get ? realUaDesc.get.call(this) : fallbackUa; } catch (e) { return fallbackUa; }
  }
  registerNativeHook(uaGetter, 'get userAgent');

  define(Navigator.prototype, 'userAgent', { configurable: true, enumerable: true, get: uaGetter }, 'userAgent');

  // WebRTC leak block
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

  // Guard iframe visibility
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

  // Stealth Isolation: Hide __fg and FocusGuardBridge from Object.getOwnPropertyNames
  var realGetOwnPropertyNames = Object.getOwnPropertyNames;
  var patchedGetOwnPropertyNames = function (obj) {
    var names = realGetOwnPropertyNames.apply(Object, arguments);
    if (state.enabled && (obj === window || obj === window.__proto__)) {
      return names.filter(function (n) {
        return n !== '__fg' && n !== 'FocusGuardBridge';
      });
    }
    return names;
  };
  registerNativeHook(patchedGetOwnPropertyNames, 'getOwnPropertyNames');
  try {
    Object.defineProperty(Object, 'getOwnPropertyNames', {
      configurable: true,
      writable: true,
      value: patchedGetOwnPropertyNames
    });
  } catch (e) {}

  try {
    Object.defineProperty(window, '__fg', {
      configurable: true,
      enumerable: false,
      writable: false,
      value: {
        __installed: true,
        version: '1.2.2',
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

  // Route target=_blank links into a real FocusGuard tab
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
