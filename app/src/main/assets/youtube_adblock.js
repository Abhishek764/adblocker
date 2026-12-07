// Ad removal for m.youtube.com inside AdBlocker's own WebView.
// Runs at document start, before YouTube's scripts, using the same techniques as
// open-source filter scriptlets (uBlock Origin's json-prune / set-constant):
//   1. Remove ad fields from player/feed JSON before the page reads it.
//   2. Hide ad elements with CSS.
//   3. Fallback: if a video ad still plays (server-inserted), skip it.
(function () {
  'use strict';
  if (window.__adblockYT) return;
  window.__adblockYT = true;

  var TAG = '[AdBlockYT]';
  var AD_KEYS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams', 'adBreakParams'];
  var AD_RENDERERS = [
    'adSlotRenderer', 'promotedSparklesWebRenderer', 'promotedVideoRenderer',
    'compactPromotedVideoRenderer', 'displayAdRenderer', 'searchPyvRenderer',
    'bannerPromoRenderer', 'statementBannerRenderer', 'brandVideoSingletonRenderer',
    'companionAdRenderer', 'actionCompanionAdRenderer', 'adsEngagementPanelContentRenderer',
    'inFeedAdLayoutRenderer', 'promotedSparklesTextSearchRenderer'
  ];
  var pruned = 0;

  function isAdItem(x) {
    if (!x || typeof x !== 'object' || Array.isArray(x)) return false;
    for (var i = 0; i < AD_RENDERERS.length; i++) if (AD_RENDERERS[i] in x) return true;
    var wrapped = (x.richItemRenderer && x.richItemRenderer.content) ||
      (x.richSectionRenderer && x.richSectionRenderer.content);
    return wrapped ? isAdItem(wrapped) : false;
  }

  function prune(node, depth) {
    if (!node || typeof node !== 'object' || depth > 60) return;
    if (Array.isArray(node)) {
      for (var i = node.length - 1; i >= 0; i--) {
        if (isAdItem(node[i])) { node.splice(i, 1); pruned++; }
        else prune(node[i], depth + 1);
      }
      return;
    }
    for (var k = 0; k < AD_KEYS.length; k++) {
      if (AD_KEYS[k] in node) { delete node[AD_KEYS[k]]; pruned++; }
    }
    for (var key in node) {
      if (!Object.prototype.hasOwnProperty.call(node, key)) continue;
      var v = node[key];
      if (v && typeof v === 'object') prune(v, depth + 1);
    }
  }

  function looksLikeYouTube(o) {
    if (!o || typeof o !== 'object') return false;
    if (Array.isArray(o)) return o.length > 0 && looksLikeYouTube(o[0]);
    return 'responseContext' in o || 'playabilityStatus' in o || 'playerResponse' in o || 'response' in o;
  }

  function clean(o) {
    try {
      if (looksLikeYouTube(o)) {
        var before = pruned;
        prune(o, 0);
        if (pruned > before) console.log(TAG + ' removed ' + (pruned - before) + ' ad entries');
      }
    } catch (e) { /* never break the page */ }
    return o;
  }

  // 1. JSON hooks
  var nativeParse = JSON.parse;
  JSON.parse = function () { return clean(nativeParse.apply(this, arguments)); };
  if (window.Response && Response.prototype.json) {
    var nativeJson = Response.prototype.json;
    Response.prototype.json = function () { return nativeJson.apply(this, arguments).then(clean); };
  }
  ['ytInitialPlayerResponse', 'ytInitialData'].forEach(function (name) {
    var value;
    try {
      Object.defineProperty(window, name, {
        configurable: true,
        get: function () { return value; },
        set: function (v) { value = clean(v); }
      });
    } catch (e) { /* already defined */ }
  });

  // 2. Cosmetic filtering
  var css = [
    'ad-slot-renderer', 'ytm-ad-slot-renderer', 'ytm-promoted-sparkles-web-renderer',
    'ytm-promoted-video-renderer', 'ytm-companion-ad-renderer', 'ytm-companion-slot',
    'ytm-statement-banner-renderer', 'ytm-banner-promo-renderer', 'ytm-in-feed-ad-layout-renderer',
    'ytm-rich-item-renderer:has(ad-slot-renderer)', 'ytm-item-section-renderer:has(ytm-promoted-sparkles-web-renderer)',
    '.ytp-ad-module', '.video-ads', '.ytp-ad-overlay-container', '#player-ads',
    'ytd-ad-slot-renderer', 'ytd-promoted-sparkles-web-renderer', 'ytd-banner-promo-renderer',
    'ytd-in-feed-ad-layout-renderer'
  ].join(',') + '{display:none!important}';
  (function addCss() {
    if (!document.documentElement) { setTimeout(addCss, 10); return; }
    var style = document.createElement('style');
    style.textContent = css;
    document.documentElement.appendChild(style);
  })();

  // 3. Fallback skipper for ads that are still delivered (e.g. server-side inserted)
  var mutedByUs = false;
  setInterval(function () {
    var skip = document.querySelector(
      '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, .ytp-ad-skip-button-container button');
    if (skip) { skip.click(); console.log(TAG + ' pressed skip'); }
    var video = document.querySelector('video');
    if (!video) return;
    var adShowing = !!document.querySelector('.ad-showing, .ad-interrupting');
    if (adShowing) {
      if (!video.muted) { video.muted = true; mutedByUs = true; }
      if (isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.2) {
        video.currentTime = video.duration;
        console.log(TAG + ' skipped a video ad');
      }
    } else if (mutedByUs) {
      video.muted = false;
      mutedByUs = false;
    }
  }, 400);

  // Keep playing when the screen is off or the app is in the background.
  try {
    Object.defineProperty(document, 'hidden', { configurable: true, get: function () { return false; } });
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: function () { return 'visible'; } });
  } catch (e) { /* ignore */ }
  var stop = function (e) { e.stopImmediatePropagation(); };
  document.addEventListener('visibilitychange', stop, true);
  window.addEventListener('visibilitychange', stop, true);
})();
