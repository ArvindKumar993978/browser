package com.arvind.orbitbrowser

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Arrays
import java.util.concurrent.ConcurrentHashMap

class AdBlocker {
    private val downgradedHttpHosts = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var blockedDomainHashes: LongArray = LongArray(0)

    @Volatile
    private var loadedFromAssets = false

    @Volatile
    private var loadingStarted = false

    private val fallbackHosts = hashSetOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "googletagmanager.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "ads.youtube.com",
        "adnxs.com",
        "adsrvr.org",
        "criteo.com",
        "outbrain.com",
        "taboola.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "moatads.com",
        "scorecardresearch.com",
        "amazon-adsystem.com",
        "mgid.com",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "highperformanceformat.com",
        "adsterra.com",
        "hilltopads.net",
        "monetag.com",
        "exoclick.com",
        "juicyads.com",
        "revcontent.com",
        "connect.facebook.net",
        "ads-api.twitter.com",
        "adeventtracker.spotify.com",
        "ads.tiktok.com",
        "analytics.tiktok.com",
        "bat.bing.com"
    )

    private val adPathPatterns = listOf(
        "/pagead/",
        "/api/stats/ads",
        "/ptracking",
        "/get_midroll_info",
        "/youtubei/v1/player/ad_break",
        "/ads/ga-audiences",
        "/en_us/fbevents.js",
        "/adserver/",
        "/adsense/",
        "/adsystem/",
        "/popunder",
        "doubleclick.net/"
    )

    fun initializeAsync(context: Context) {
        if (loadedFromAssets || loadingStarted) return
        loadingStarted = true
        val appContext = context.applicationContext
        Thread({
            initialize(appContext)
        }, "orbit-adblock-init").start()
    }

    @Synchronized
    fun initialize(context: Context) {
        if (loadedFromAssets) return
        try {
            var buffer = LongArray(135_000)
            var count = 0
            context.assets.open("adblock_domains.txt").use { stream ->
                BufferedReader(InputStreamReader(stream), 32_768).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        val trimmed = line.trim().lowercase()
                        if (trimmed.isNotEmpty()) {
                            if (count == buffer.size) {
                                buffer = buffer.copyOf(buffer.size + 32_000)
                            }
                            buffer[count++] = fnv1a64(trimmed)
                        }
                        line = reader.readLine()
                    }
                }
            }
            Arrays.sort(buffer, 0, count)
            blockedDomainHashes = buffer.copyOf(count)
            loadedFromAssets = true
        } catch (_: Exception) {
            // Fallback host set remains active
        }
    }

    private fun fnv1a64(text: String): Long {
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        for (i in 0 until text.length) {
            hash = hash xor text[i].code.toLong()
            hash *= 1099511628211L
        }
        return hash
    }

    fun allowHttpFallbackForHost(hostname: String) {
        if (hostname.isNotBlank()) {
            downgradedHttpHosts.add(hostname.lowercase())
        }
    }

    fun isHttpFallbackAllowed(hostname: String): Boolean {
        return hostname.isNotBlank() && downgradedHttpHosts.contains(hostname.lowercase())
    }

    private val essentialHosts = hashSetOf(
        "chatgpt.com",
        "openai.com",
        "oaiusercontent.com",
        "oaistatic.com",
        "claude.ai",
        "anthropic.com",
        "gemini.google.com",
        "aistudio.google.com",
        "perplexity.ai",
        "deepseek.com",
        "grok.com",
        "x.ai",
        "poe.com",
        "huggingface.co",
        "challenges.cloudflare.com",
        "hcaptcha.com",
        "recaptcha.net",
        "accounts.google.com",
        "apis.google.com",
        "gstatic.com",
        "loca.lt",
        "ngrok-free.app",
        "ngrok.io",
        "trycloudflare.com"
    )

    private fun isEssentialHost(hostname: String): Boolean {
        if (hostname.isEmpty()) return false
        var probe = hostname
        while (probe.contains('.')) {
            if (essentialHosts.contains(probe)) return true
            probe = probe.substringAfter('.')
        }
        return false
    }

    fun shouldBlockRequest(requestUrl: String, pageHost: String): Boolean {
        val reqHost = UrlUtils.extractHostname(requestUrl)
        if (reqHost.isNotEmpty() && (UrlUtils.isPrivateOrLocalHost(reqHost) || isEssentialHost(reqHost))) {
            return false
        }
        if (pageHost.isNotEmpty() && UrlUtils.isPrivateOrLocalHost(pageHost)) {
            return false
        }

        for (pattern in adPathPatterns) {
            if (requestUrl.contains(pattern, ignoreCase = true)) return true
        }

        if (reqHost.isEmpty()) return false
        if (pageHost.isNotEmpty() && (reqHost == pageHost || reqHost.endsWith(".$pageHost"))) {
            return false
        }

        val hashes = blockedDomainHashes
        var probe = reqHost
        while (probe.contains('.')) {
            if (fallbackHosts.contains(probe)) return true
            if (hashes.isNotEmpty() && Arrays.binarySearch(hashes, fnv1a64(probe)) >= 0) {
                return true
            }
            probe = probe.substringAfter('.')
        }
        return false
    }

    fun buildCosmeticScript(pageUrl: String): String {
        val isYoutube = UrlUtils.extractHostname(pageUrl).let {
            it == "youtube.com" || it.endsWith(".youtube.com")
        }
        return if (isYoutube) YOUTUBE_COSMETIC_SCRIPT else BASE_COSMETIC_SCRIPT
    }

    companion object {
        private val BASE_COSMETIC_SCRIPT = """
            (() => {
              if (!document.getElementById('__orbit-ad-css')) {
                const st = document.createElement('style');
                st.id = '__orbit-ad-css';
                st.textContent = 'ins.adsbygoogle, [id^="google_ads_iframe"], [id^="div-gpt-ad"], [class*="taboola"], [id*="taboola"], [class*="outbrain"], [id*="outbrain"], [class*="mgid"], [id*="mgid"], shreddit-ad-post, [data-testid="placementTracking"], ytm-ad-slot-renderer, ytm-promoted-sparkles-web-renderer, ytd-ad-slot-renderer, ytd-banner-promo-renderer, .ytp-ad-module, .ytp-ad-overlay-container, #masthead-ad { display: none !important; }';
                (document.head || document.documentElement)?.appendChild(st);
              }
              if (!window.__orbitDomAdObserver) {
                window.__orbitDomAdObserver = true;
                const sel = 'ins.adsbygoogle, [id^="google_ads_iframe"], [id^="div-gpt-ad"], [class*="taboola"], [id*="taboola"], [class*="outbrain"], [id*="outbrain"], [class*="mgid"], [id*="mgid"], shreddit-ad-post, [data-testid="placementTracking"]';
                const skipOverlayCheck = /(^|\.)(youtube\.com|google\.com|chatgpt\.com|claude\.ai|gemini\.google\.com|perplexity\.ai|deepseek\.com|github\.com)$/i.test(location.hostname);
                let timer = null;
                const sweep = () => {
                  timer = null;
                  if (document.hidden) return;
                  const adEls = document.querySelectorAll(sel);
                  for (let i = 0; i < adEls.length; i++) {
                    adEls[i].style.setProperty('display', 'none', 'important');
                  }
                  if (skipOverlayCheck) return;
                  const minW = window.innerWidth * 0.85;
                  const minH = window.innerHeight * 0.85;
                  const anchors = document.querySelectorAll('a[target="_blank"]');
                  const toHide = [];
                  for (let i = 0; i < anchors.length; i++) {
                    const a = anchors[i];
                    if (a.offsetWidth > minW && a.offsetHeight > minH) {
                      const pos = getComputedStyle(a).position;
                      if (pos === 'fixed' || pos === 'absolute') toHide.push(a);
                    }
                  }
                  for (let i = 0; i < toHide.length; i++) {
                    toHide[i].style.setProperty('display', 'none', 'important');
                  }
                };
                const scheduleSweep = () => {
                  if (timer !== null) return;
                  timer = setTimeout(sweep, 500);
                };
                if (document.documentElement) {
                  new MutationObserver(scheduleSweep).observe(document.documentElement, { childList: true, subtree: true });
                }
                sweep();
              }
            })();
        """.trimIndent()

        private val YOUTUBE_COSMETIC_SCRIPT = """
            $BASE_COSMETIC_SCRIPT
            (() => {
              if (window.__orbitYtAdGuard) return;
              window.__orbitYtAdGuard = true;
              const stripAds = (obj) => {
                if (!obj || typeof obj !== 'object') return obj;
                try {
                  delete obj.adPlacements;
                  delete obj.playerAds;
                  delete obj.adSlots;
                  delete obj.adBreakHeartbeatParams;
                } catch (e) {}
                return obj;
              };
              if (window.ytInitialPlayerResponse) stripAds(window.ytInitialPlayerResponse);
              const origFetch = window.fetch;
              if (typeof origFetch === 'function') {
                window.fetch = async function(...args) {
                  const res = await origFetch.apply(this, args);
                  try {
                    const u = typeof args[0] === 'string' ? args[0] : (args[0] && args[0].url) || '';
                    if (u.includes('/youtubei/v1/player')) {
                      const data = await res.clone().json();
                      stripAds(data);
                      return new Response(JSON.stringify(data), { status: res.status, statusText: res.statusText, headers: res.headers });
                    }
                  } catch (e) {}
                  return res;
                };
              }
              let mutedForAd = false;
              const tick = () => {
                const player = document.querySelector('.html5-video-player');
                const v = player ? player.querySelector('video') : null;
                if (player && player.classList.contains('ad-showing')) {
                  if (v) {
                    if (!v.muted) {
                      mutedForAd = true;
                      v.muted = true;
                    }
                    if (Number.isFinite(v.duration) && v.duration > 0.2 && v.currentTime < v.duration - 0.15) {
                      v.currentTime = v.duration;
                    }
                  }
                  const skip = document.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern');
                  if (skip) skip.click();
                } else if (mutedForAd && v) {
                  v.muted = false;
                  mutedForAd = false;
                  if (v.paused) {
                    try { v.play().catch(() => {}); } catch (e) {}
                  }
                }
                const ytAds = document.querySelectorAll('ytm-ad-slot-renderer, ytm-promoted-sparkles-web-renderer, ytd-ad-slot-renderer, ytd-promoted-sparkles-web-renderer, #masthead-ad');
                for (let i = 0; i < ytAds.length; i++) {
                  ytAds[i].style.setProperty('display', 'none', 'important');
                }
              };
              setInterval(tick, 450);
              tick();
            })();
        """.trimIndent()
    }
}
