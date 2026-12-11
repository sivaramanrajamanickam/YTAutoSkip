(function () {
  'use strict';
  if (window.__ytAutoSkip) return;
  window.__ytAutoSkip = true;

  // 1. Make the page believe it is always visible, so YouTube doesn't pause in the background.
  try {
    Object.defineProperty(document, 'hidden', { get: function () { return false; } });
    Object.defineProperty(document, 'visibilityState', { get: function () { return 'visible'; } });
    ['visibilitychange', 'webkitvisibilitychange'].forEach(function (ev) {
      document.addEventListener(ev, function (e) { e.stopImmediatePropagation(); }, true);
    });
  } catch (e) {}

  // Tell the app whether a video is playing (used to decide when to open the floating window).
  function report(on) {
    try { if (window.AndroidBridge) window.AndroidBridge.playing(on); } catch (e) {}
  }
  ['play', 'playing'].forEach(function (ev) {
    document.addEventListener(ev, function (e) {
      if (e.target && e.target.tagName === 'VIDEO') report(true);
    }, true);
  });
  ['pause', 'ended'].forEach(function (ev) {
    document.addEventListener(ev, function (e) {
      if (e.target && e.target.tagName === 'VIDEO') report(false);
    }, true);
  });

  // Don't let YouTube react to the app losing focus.
  ['blur', 'pagehide', 'freeze'].forEach(function (ev) {
    window.addEventListener(ev, function (e) { e.stopImmediatePropagation(); }, true);
  });

  // Called by the app when the floating window opens or closes: make the video fill it.
  window.__ytPip = function (on) {
    var id = '__ytpip';
    var el = document.getElementById(id);
    if (on) {
      if (!el) {
        el = document.createElement('style');
        el.id = id;
        el.textContent = 'video{position:fixed!important;top:0!important;left:0!important;' +
          'width:100vw!important;height:100vh!important;z-index:2147483647!important;' +
          'object-fit:contain!important;background:#000!important}body{overflow:hidden!important}';
        document.documentElement.appendChild(el);
      }
    } else if (el) {
      el.remove();
    }
  };

  // 2. Hide banner / overlay / feed ads.
  var HIDE = [
    '#masthead-ad', 'ytd-ad-slot-renderer', 'ytd-in-feed-ad-layout-renderer',
    'ytd-banner-promo-renderer', 'ytd-promoted-sparkles-web-renderer',
    'ytd-display-ad-renderer', 'ytd-companion-slot-renderer', 'ad-slot-renderer',
    'ytm-promoted-sparkles-web-renderer', 'ytm-companion-ad-renderer',
    'ytm-promoted-video-renderer', '.ytp-ad-overlay-container', '.ytp-ad-image-overlay',
    '.ytp-ad-text-overlay'
  ];
  try {
    var style = document.createElement('style');
    style.textContent = HIDE.join(',') + '{display:none !important;}';
    (document.head || document.documentElement).appendChild(style);
  } catch (e) {}

  // 3. Buttons.
  var SKIP = [
    '.ytp-skip-ad-button',
    '.ytp-ad-skip-button',
    '.ytp-ad-skip-button-modern',
    '.ytp-ad-skip-button-container button',
    'button.ytp-ad-skip-button-modern'
  ];

  var CONTINUE = [
    'yt-confirm-dialog-renderer #confirm-button button',
    'yt-confirm-dialog-renderer #confirm-button',
    'ytd-confirm-dialog-renderer #confirm-button button',
    'ytmusic-you-there-renderer #confirm-button button',
    'ytmusic-you-there-renderer button',
    'tp-yt-paper-dialog #confirm-button button'
  ];

  function visible(el) {
    return !!(el && (el.offsetWidth || el.offsetHeight || el.getClientRects().length));
  }

  function clickFirst(list) {
    for (var i = 0; i < list.length; i++) {
      var el = document.querySelector(list[i]);
      if (visible(el)) { el.click(); return true; }
    }
    return false;
  }

  // Fallback for "Are you still watching?" dialogs with different markup: match by text.
  function clickDialogByText() {
    var dialogs = document.querySelectorAll('[role="dialog"], ytm-dialog, tp-yt-paper-dialog');
    for (var i = 0; i < dialogs.length; i++) {
      var d = dialogs[i];
      if (!visible(d)) continue;
      if (!/still watching|continue watching|still there/i.test(d.innerText || '')) continue;
      var buttons = d.querySelectorAll('button');
      for (var j = 0; j < buttons.length; j++) {
        if (/^(yes|continue|yes, continue|continue watching)$/i.test((buttons[j].innerText || '').trim())) {
          buttons[j].click();
          return true;
        }
      }
    }
    return false;
  }

  // 4. Unskippable video ads: mute, speed up, jump to the end, then click Skip if it shows.
  var adActive = false, prevMuted = false, prevRate = 1;

  function handleVideoAd() {
    var player = document.querySelector('.html5-video-player');
    var v = document.querySelector('video.html5-main-video') || document.querySelector('video');
    if (!v) return;
    var showing = player &&
      (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'));

    if (showing) {
      if (!adActive) { adActive = true; prevMuted = v.muted; prevRate = v.playbackRate || 1; }
      v.muted = true;
      try { v.playbackRate = 16; } catch (e) {}
      if (isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.1) {
        try { v.currentTime = v.duration; } catch (e) {}
      }
      if (v.paused) { v.play().catch(function () {}); }
    } else if (adActive) {
      adActive = false;
      v.muted = prevMuted;
      try { v.playbackRate = prevRate; } catch (e) {}
    }
  }

  function tick() {
    handleVideoAd();
    clickFirst(SKIP);
    if (clickFirst(CONTINUE) || clickDialogByText()) {
      var v = document.querySelector('video');
      if (v && v.paused && !v.ended) { v.play().catch(function () {}); }
    }
  }

  // Run soon after page changes (throttled), plus a steady timer.
  var scheduled = false;
  function schedule() {
    if (scheduled) return;
    scheduled = true;
    setTimeout(function () { scheduled = false; tick(); }, 150);
  }
  new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
  setInterval(tick, 500);

  // 5. Fake a little user activity once a minute so the "still watching" prompt rarely appears.
  setInterval(function () {
    try {
      document.dispatchEvent(new MouseEvent('mousemove', { bubbles: true, clientX: 5, clientY: 5 }));
    } catch (e) {}
  }, 60000);
})();
