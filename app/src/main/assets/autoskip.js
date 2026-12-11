(function () {
  'use strict';
  if (window.__ytTick) return;

  function noop() {}

  // Calls into the Android app (safe if the bridge isn't there).
  function B(name, a, b, c) {
    try {
      var br = window.AndroidBridge;
      if (!br) return null;
      if (name === 'adStart') return br.adStart();
      if (name === 'adEnd') return br.adEnd(a, b);
      if (name === 'adFailed') return br.adFailed(a);
      if (name === 'learnSkip') return br.learnSkip(a);
      if (name === 'learnedSkip') return br.learnedSkip();
      if (name === 'tap') return br.tap(a, b, c);
      if (name === 'log') return br.log(a);
    } catch (e) {}
    return null;
  }

  // ---- 1. Page always looks visible, so YouTube doesn't pause in the background ----
  try {
    Object.defineProperty(document, 'hidden', { configurable: true, get: function () { return false; } });
    Object.defineProperty(document, 'webkitHidden', { configurable: true, get: function () { return false; } });
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: function () { return 'visible'; } });
    document.hasFocus = function () { return true; };
  } catch (e) {}
  ['visibilitychange', 'webkitvisibilitychange'].forEach(function (ev) {
    document.addEventListener(ev, function (e) { e.stopImmediatePropagation(); }, true);
  });
  ['blur', 'pagehide', 'freeze'].forEach(function (ev) {
    window.addEventListener(ev, function (e) { e.stopImmediatePropagation(); }, true);
  });

  // ---- 2. Hide banner / overlay / feed ads ----
  var HIDE = [
    '#masthead-ad', 'ytd-ad-slot-renderer', 'ytd-in-feed-ad-layout-renderer',
    'ytd-banner-promo-renderer', 'ytd-promoted-sparkles-web-renderer',
    'ytd-display-ad-renderer', 'ytd-companion-slot-renderer', 'ad-slot-renderer',
    'ytm-promoted-sparkles-web-renderer', 'ytm-companion-ad-renderer',
    'ytm-promoted-video-renderer', '.ytp-ad-overlay-container', '.ytp-ad-image-overlay',
    '.ytp-ad-text-overlay'
  ];
  function ensureStyle() {
    if (document.getElementById('__ytas_style')) return;
    var parent = document.head || document.documentElement;
    if (!parent) return;
    var s = document.createElement('style');
    s.id = '__ytas_style';
    s.textContent = HIDE.join(',') + '{display:none !important;}';
    parent.appendChild(s);
  }

  // ---- Helpers ----
  function visible(el) {
    return !!(el && (el.offsetWidth || el.offsetHeight || el.getClientRects().length));
  }
  function firstVisible(list) {
    for (var i = 0; i < list.length; i++) {
      try {
        var el = document.querySelector(list[i]);
        if (visible(el)) return el;
      } catch (e) {}
    }
    return null;
  }
  function mainVideo() {
    return document.querySelector('video.html5-main-video') || document.querySelector('video');
  }

  // Click from the page first; if the button is still there after 1.2 s, ask the app
  // for a real screen tap (YouTube sometimes ignores script clicks).
  var pending = null, pendingAt = 0;
  function press(el) {
    try {
      ['pointerdown', 'mousedown', 'pointerup', 'mouseup'].forEach(function (t) {
        el.dispatchEvent(new MouseEvent(t, { bubbles: true, cancelable: true, view: window }));
      });
    } catch (e) {}
    try { el.click(); } catch (e) {}
  }
  function nativeTap(el) {
    var r = el.getBoundingClientRect();
    B('tap', r.left + r.width / 2, r.top + r.height / 2, window.innerWidth);
  }
  function pressWithFallback(el, kind) {
    press(el);
    if (pending === el) {
      if (Date.now() - pendingAt > 1200) {
        nativeTap(el);
        pendingAt = Date.now();
        B('log', kind + ': script click ignored, used a real tap');
      }
    } else {
      pending = el;
      pendingAt = Date.now();
    }
  }

  // ---- 3. Skip button ----
  var SKIP = [
    '.ytp-skip-ad-button',
    '.ytp-ad-skip-button',
    '.ytp-ad-skip-button-modern',
    '.ytp-ad-skip-button-container button',
    'button.ytp-ad-skip-button-modern'
  ];
  var learnedSkip = [], learnedAt = 0;
  function refreshLearned() {
    if (Date.now() - learnedAt < 15000) return;
    learnedAt = Date.now();
    try {
      var j = B('learnedSkip');
      if (j) learnedSkip = JSON.parse(j) || [];
    } catch (e) {}
  }
  var SKIP_TEXT = /^(skip|skip ad|skip ads|skip ad\(s\)|langkau|langkau iklan)$/i;
  function selectorFor(el) {
    var cls = (typeof el.className === 'string' ? el.className : '').split(/\s+/).filter(function (c) {
      return c && /^[a-zA-Z_-][\w-]*$/.test(c);
    });
    var pick = cls.filter(function (c) { return /skip/i.test(c); })[0] || cls[0];
    return el.tagName.toLowerCase() + (pick ? '.' + pick : '');
  }
  // Used during ads: known buttons, learned buttons, then anything that looks like "Skip".
  function findSkip() {
    var el = firstVisible(SKIP) || firstVisible(learnedSkip);
    if (el) return el;
    var scope = document.querySelector('.html5-video-player') || document;
    var nodes = scope.querySelectorAll('button, [role="button"], [class*="skip"]');
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      if (!visible(n)) continue;
      var t = (n.innerText || n.textContent || '').trim();
      var label = n.getAttribute('aria-label') || '';
      var cls = typeof n.className === 'string' ? n.className : '';
      if (SKIP_TEXT.test(t) || /skip ad|langkau/i.test(label) || (/skip/i.test(cls) && /ad/i.test(cls))) {
        var target = n.closest('button') || n;
        var sel = selectorFor(target);
        if (sel.indexOf('.') > 0) B('learnSkip', sel); // remember it for next time
        return target;
      }
    }
    return null;
  }

  // ---- 4. "Video paused. Continue watching?" popup ----
  var CONTINUE = [
    'yt-confirm-dialog-renderer #confirm-button button',
    'yt-confirm-dialog-renderer #confirm-button',
    'ytd-confirm-dialog-renderer #confirm-button button',
    'ytmusic-you-there-renderer #confirm-button button',
    'ytmusic-you-there-renderer button',
    'tp-yt-paper-dialog #confirm-button button'
  ];
  var CONT_TEXT = /still watching|continue watching|video paused|still there|teruskan menonton|masih menonton|video dijeda/i;
  var CONT_BTN = /^(yes|ok|okay|continue|yes, continue|continue watching|ya|teruskan)$/i;
  function findContinue() {
    var el = firstVisible(CONTINUE);
    if (el) return el;
    var btns = document.querySelectorAll('button, [role="button"], tp-yt-paper-button, yt-button-renderer, ytm-button-renderer');
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      if (!visible(b)) continue;
      if (!CONT_BTN.test((b.innerText || b.textContent || '').trim())) continue;
      var p = b.parentElement;
      for (var k = 0; p && k < 8; k++, p = p.parentElement) {
        var txt = p.innerText || '';
        if (txt.length > 400) break;
        if (CONT_TEXT.test(txt)) return b;
      }
    }
    return null;
  }

  // ---- 5. Video ads: mute, speed up, jump to the end ----
  var AD_MARKERS = [
    '.ytp-ad-player-overlay', '.ytp-ad-player-overlay-layout', '.ytp-ad-preview-container',
    '.ytp-ad-badge', '.ytp-ad-simple-ad-badge', '.ytp-ad-duration-remaining'
  ];
  var ad = { active: false };
  function adShowing() {
    var player = document.querySelector('.html5-video-player');
    if (player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'))) return true;
    return !!firstVisible(AD_MARKERS);
  }
  function snapshot() {
    var player = document.querySelector('.html5-video-player');
    var out = {
      url: location.href,
      method: ad.how,
      player: player ? String(player.className).slice(0, 200) : 'none',
      buttons: []
    };
    var nodes = (player || document).querySelectorAll('button, [role="button"]');
    for (var i = 0; i < nodes.length && out.buttons.length < 15; i++) {
      if (!visible(nodes[i])) continue;
      out.buttons.push((nodes[i].innerText || '').trim().slice(0, 40) + ' <' + String(nodes[i].className).slice(0, 80) + '>');
    }
    return JSON.stringify(out);
  }
  function handleAd(v) {
    if (adShowing()) {
      if (!ad.active) {
        ad = {
          active: true, start: Date.now(), how: 'waited', reportedFail: false,
          muted: v ? v.muted : false, rate: v ? (v.playbackRate || 1) : 1
        };
        B('adStart');
      }
      if (v) {
        v.muted = true;
        try { v.playbackRate = 16; } catch (e) {}
        if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.3) {
          try { v.currentTime = v.duration; ad.how = 'fast-forward'; } catch (e) {}
        }
        if (v.paused) v.play().catch(noop);
      }
      if (!ad.reportedFail && Date.now() - ad.start > 6000) {
        ad.reportedFail = true;
        B('adFailed', snapshot());
      }
    } else if (ad.active) {
      ad.active = false;
      if (v) {
        v.muted = ad.muted;
        try { v.playbackRate = ad.rate; } catch (e) {}
      }
      B('adEnd', Date.now() - ad.start, ad.how);
    }
  }

  // ---- 6. Keep playing in the background if it was playing when you left ----
  var lastPlayingAt = 0, bgPrev = false, bgWasPlaying = false, lastResumeLog = 0;
  function keepPlaying(v) {
    if (v && !v.paused) lastPlayingAt = Date.now();
    var bg = !!window.__ytBg;
    if (bg && !bgPrev) bgWasPlaying = Date.now() - lastPlayingAt < 2500;
    bgPrev = bg;
    if (bg && bgWasPlaying && v && v.paused && !v.ended && !ad.active) {
      v.play().catch(noop);
      if (Date.now() - lastResumeLog > 30000) {
        lastResumeLog = Date.now();
        B('log', 'Video paused in the background, resumed it');
      }
    }
  }

  // ---- Main loop ----
  var lastActivity = 0, lastContLog = 0;
  function tick() {
    try {
      ensureStyle();
      refreshLearned();
      if (pending && !visible(pending)) pending = null;

      var v = mainVideo();
      handleAd(v);

      var skip = ad.active ? findSkip() : (firstVisible(SKIP) || firstVisible(learnedSkip));
      if (skip) {
        pressWithFallback(skip, 'Skip button');
        if (ad.active) ad.how = 'skip button';
      }

      var cont = findContinue();
      if (cont) {
        pressWithFallback(cont, 'Continue popup');
        if (Date.now() - lastContLog > 10000) {
          lastContLog = Date.now();
          B('log', 'Clicked the "Continue watching" popup');
        }
        if (v && v.paused && !v.ended) v.play().catch(noop);
      }

      keepPlaying(v);

      // A little fake activity once a minute so the popup appears less often.
      if (Date.now() - lastActivity > 60000) {
        lastActivity = Date.now();
        try { document.dispatchEvent(new MouseEvent('mousemove', { bubbles: true, clientX: 5, clientY: 5 })); } catch (e) {}
      }
    } catch (e) {}
  }

  // The app also calls this every second, even when the page's own timers are slowed down.
  window.__ytTick = tick;

  function observe() {
    if (!document.documentElement) { setTimeout(observe, 50); return; }
    var scheduled = false;
    new MutationObserver(function () {
      if (scheduled) return;
      scheduled = true;
      setTimeout(function () { scheduled = false; tick(); }, 150);
    }).observe(document.documentElement, { childList: true, subtree: true });
  }
  observe();
  setInterval(tick, 500);
})();
