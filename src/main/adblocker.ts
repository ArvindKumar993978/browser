import { app } from 'electron'
import { existsSync, readFileSync, writeFileSync } from 'fs'
import { join } from 'path'
import { ElectronBlocker, Request, fromElectronDetails } from '@ghostery/adblocker-electron'
import { parse } from 'tldts-experimental'
import type { BrowserStorage } from './storage'
import { extractHostname, isPrivateOrLocalHost } from './url'

interface SessionPipelineOptions {
  session: Electron.Session
  storage: BrowserStorage
  getTabInfoByWebContentsId: (webContentsId: number) => { url: string; host: string } | null
  onRequestBlocked: (webContentsId: number) => void
}

const EXTRA_AD_HOST_SET = new Set([
  'doubleclick.net',
  'googlesyndication.com',
  'googleadservices.com',
  'google-analytics.com',
  'googletagmanager.com',
  'adservice.google.com',
  'pagead2.googlesyndication.com',
  'adnxs.com',
  'adsrvr.org',
  'criteo.com',
  'outbrain.com',
  'taboola.com',
  'pubmatic.com',
  'rubiconproject.com',
  'openx.net',
  'moatads.com',
  'scorecardresearch.com',
  'amazon-adsystem.com',
  'mgid.com',
  'popads.net',
  'popcash.net',
  'propellerads.com',
  'highperformanceformat.com',
  'adsterra.com',
  'hilltopads.net',
  'monetag.com',
  'exoclick.com',
  'juicyads.com',
  'revcontent.com',
  'ads-api.twitter.com',
  'adeventtracker.spotify.com',
  'ads.tiktok.com',
  'analytics.tiktok.com',
  'bat.bing.com'
])

const ESSENTIAL_WEB_HOST_SET = new Set([
  'chatgpt.com',
  'openai.com',
  'oaiusercontent.com',
  'oaistatic.com',
  'claude.ai',
  'anthropic.com',
  'gemini.google.com',
  'aistudio.google.com',
  'perplexity.ai',
  'deepseek.com',
  'grok.com',
  'x.ai',
  'poe.com',
  'huggingface.co',
  'challenges.cloudflare.com',
  'hcaptcha.com',
  'recaptcha.net',
  'accounts.google.com',
  'apis.google.com',
  'gstatic.com',
  'loca.lt',
  'ngrok-free.app',
  'ngrok.io',
  'trycloudflare.com'
])

function matchesHostSet(hostname: string, set: Set<string>): boolean {
  if (!hostname) return false
  let probe = hostname.toLowerCase()
  while (probe) {
    if (set.has(probe)) return true
    const dot = probe.indexOf('.')
    if (dot === -1) break
    probe = probe.slice(dot + 1)
  }
  return false
}

function isEssentialHost(hostname: string): boolean {
  return matchesHostSet(hostname, ESSENTIAL_WEB_HOST_SET)
}

const EXTRA_AD_PATHS = [
  '/pagead/',
  '/api/stats/ads',
  '/ptracking',
  '/get_midroll_info',
  '/youtubei/v1/player/ad_break',
  '/ads/ga-audiences',
  '/en_us/fbevents.js',
  '/popunder'
]

const GENERIC_HIDE_CSS = `
  ins.adsbygoogle,
  [id^="google_ads_iframe"],
  [id^="div-gpt-ad"],
  [class*="taboola"],
  [id*="taboola"],
  [class*="outbrain"],
  [id*="outbrain"],
  [class*="mgid"],
  [id*="mgid"],
  shreddit-ad-post,
  [data-testid="placementTracking"],
  ytd-ad-slot-renderer,
  ytm-ad-slot-renderer,
  ytd-promoted-sparkles-web-renderer,
  ytd-display-ad-renderer,
  ytd-banner-promo-renderer,
  ytm-promoted-sparkles-web-renderer,
  #masthead-ad,
  .ytp-ad-module,
  .ytp-ad-overlay-container,
  .ytd-merch-shelf-renderer {
    display: none !important;
  }
`

const YOUTUBE_AD_GUARD_JS = `(() => {
  if (window.__orbitYtAdGuard) return;
  window.__orbitYtAdGuard = true;

  try {
    Object.defineProperty(document, 'hidden', { get: () => false, configurable: true });
    Object.defineProperty(document, 'visibilityState', { get: () => 'visible', configurable: true });
    document.addEventListener('visibilitychange', (e) => { e.stopImmediatePropagation(); }, true);
  } catch {}

  const stripAds = (obj) => {
    if (!obj || typeof obj !== 'object') return obj;
    try {
      delete obj.adPlacements;
      delete obj.playerAds;
      delete obj.adSlots;
      delete obj.adBreakHeartbeatParams;
    } catch {}
    return obj;
  };

  if (window.ytInitialPlayerResponse) {
    stripAds(window.ytInitialPlayerResponse);
  }

  const origFetch = window.fetch;
  if (typeof origFetch === 'function') {
    window.fetch = async function(...args) {
      const res = await origFetch.apply(this, args);
      try {
        const reqUrl = typeof args[0] === 'string' ? args[0] : (args[0]?.url || '');
        if (reqUrl.includes('/youtubei/v1/player')) {
          const clone = res.clone();
          const data = await clone.json();
          stripAds(data);
          return new Response(JSON.stringify(data), {
            status: res.status,
            statusText: res.statusText,
            headers: res.headers
          });
        }
      } catch {}
      return res;
    };
  }

  let mutedForAd = false;
  const tick = () => {
    const player = document.querySelector('.html5-video-player');
    const video = player ? player.querySelector('video') : null;
    if (player && player.classList.contains('ad-showing')) {
      if (video) {
        if (!video.muted) {
          mutedForAd = true;
          video.muted = true;
        }
        if (Number.isFinite(video.duration) && video.duration > 0.2 && video.currentTime < video.duration - 0.15) {
          video.currentTime = video.duration;
        }
      }
      const skipBtn = document.querySelector('.ytp-skip-ad-button, .ytp-ad-skip-button, .ytp-ad-skip-button-modern');
      if (skipBtn instanceof HTMLElement) skipBtn.click();
    } else if (mutedForAd && video) {
      video.muted = false;
      mutedForAd = false;
      if (video.paused) {
        void video.play().catch(() => {});
      }
    }
    document.querySelectorAll(
      'ytd-ad-slot-renderer, ytm-ad-slot-renderer, ytm-promoted-sparkles-web-renderer, ytd-promoted-sparkles-web-renderer, #masthead-ad'
    ).forEach((el) => {
      if (el instanceof HTMLElement) el.style.setProperty('display', 'none', 'important');
    });
  };

  setInterval(tick, 450);
  tick();
})();`

const GENERIC_MUTATION_GUARD_JS = `(() => {
  if (window.__orbitDomAdObserver) return;
  window.__orbitDomAdObserver = true;
  const selector = 'ins.adsbygoogle, [id^="google_ads_iframe"], [id^="div-gpt-ad"], shreddit-ad-post, [data-testid="placementTracking"], [class*="taboola"], [id*="taboola"], [class*="outbrain"], [id*="outbrain"], [class*="mgid"], [id*="mgid"]';
  const skipOverlayCheck = /(^|\\.)(youtube\\.com|google\\.com|chatgpt\\.com|claude\\.ai|gemini\\.google\\.com|perplexity\\.ai|deepseek\\.com|github\\.com)$/i.test(location.hostname);
  let pendingTimer = null;
  const sweep = () => {
    pendingTimer = null;
    if (document.hidden) return;
    document.querySelectorAll(selector).forEach((el) => {
      if (el instanceof HTMLElement) el.style.setProperty('display', 'none', 'important');
    });
    if (skipOverlayCheck) return;
    const minW = window.innerWidth * 0.85;
    const minH = window.innerHeight * 0.85;
    const toHide = [];
    // Neutralize invisible full-viewport click-hijack anchor traps without forced reflow per element
    document.querySelectorAll('a[target="_blank"]').forEach((a) => {
      if (!(a instanceof HTMLElement)) return;
      if (a.offsetWidth > minW && a.offsetHeight > minH) {
        const style = getComputedStyle(a);
        if (style.position === 'fixed' || style.position === 'absolute') {
          toHide.push(a);
        }
      }
    });
    toHide.forEach((a) => a.style.setProperty('display', 'none', 'important'));
  };
  const scheduleSweep = () => {
    if (pendingTimer !== null) return;
    pendingTimer = setTimeout(sweep, 500);
  };
  const mo = new MutationObserver(scheduleSweep);
  if (document.documentElement) {
    mo.observe(document.documentElement, { childList: true, subtree: true });
  }
  sweep();
})();`

export class AdBlockerService {
  private blocker: ElectronBlocker | null = null
  private initPromise: Promise<void> | null = null
  private readonly downgradedHttpHosts = new Set<string>()
  private readonly attachedSessions = new WeakSet<Electron.Session>()

  public async initialize(): Promise<void> {
    if (this.initPromise) return this.initPromise
    this.initPromise = this.loadEngine()
    return this.initPromise
  }

  private async loadEngine(): Promise<void> {
    const cachePath = join(app.getPath('userData'), 'adblocker-full-v2.bin')
    try {
      if (existsSync(cachePath)) {
        const bytes = readFileSync(cachePath)
        this.blocker = ElectronBlocker.deserialize(bytes)
        return
      }
      this.blocker = await ElectronBlocker.fromPrebuiltFull(fetch)
      writeFileSync(cachePath, this.blocker.serialize())
    } catch (err) {
      console.warn('Adblocker init deferred/offline:', err)
    }
  }

  public allowHttpFallbackForHost(hostname: string): void {
    if (hostname) {
      this.downgradedHttpHosts.add(hostname.toLowerCase())
    }
  }

  public isHttpFallbackAllowed(hostname: string): boolean {
    return Boolean(hostname && this.downgradedHttpHosts.has(hostname.toLowerCase()))
  }

  private matchesExtraRules(reqUrl: string, pageHost: string): boolean {
    const lower = reqUrl.toLowerCase()
    if (EXTRA_AD_PATHS.some((p) => lower.includes(p))) {
      return true
    }
    const reqHost = extractHostname(reqUrl)
    if (!reqHost || (pageHost && (reqHost === pageHost || reqHost.endsWith(`.${pageHost}`)))) {
      return false
    }
    return matchesHostSet(reqHost, EXTRA_AD_HOST_SET)
  }

  public shouldBlockNavigationOrPopup(
    targetUrl: string,
    sourceUrl: string,
    storage: BrowserStorage
  ): boolean {
    if (!storage.getSettings().adBlockGlobal) return false
    const targetHost = extractHostname(targetUrl)
    if (isPrivateOrLocalHost(targetHost) || isEssentialHost(targetHost)) return false

    const sourceHost = extractHostname(sourceUrl)
    if (sourceHost && (storage.isAdblockDisabledForHost(sourceHost) || isPrivateOrLocalHost(sourceHost))) {
      return false
    }

    if (this.matchesExtraRules(targetUrl, sourceHost)) return true
    if (!this.blocker) return false

    if (sourceHost && targetHost && (targetHost === sourceHost || targetHost.endsWith(`.${sourceHost}`))) {
      return false
    }

    const req = Request.fromRawDetails({
      url: targetUrl,
      sourceUrl,
      type: 'mainFrame'
    })
    const { match } = this.blocker.match(req)
    return match
  }

  public applyCosmetics(wc: Electron.WebContents, pageUrl: string, storage: BrowserStorage): void {
    if (wc.isDestroyed()) return
    if (!pageUrl.startsWith('http://') && !pageUrl.startsWith('https://')) return

    const settings = storage.getSettings()
    if (!settings.adBlockGlobal) return

    const host = extractHostname(pageUrl)
    if (host && storage.isAdblockDisabledForHost(host)) return

    void wc.insertCSS(GENERIC_HIDE_CSS, { cssOrigin: 'user' }).catch(() => {})
    void wc.executeJavaScript(GENERIC_MUTATION_GUARD_JS, true).catch(() => {})

    if (host === 'youtube.com' || host.endsWith('.youtube.com')) {
      void wc.executeJavaScript(YOUTUBE_AD_GUARD_JS, true).catch(() => {})
    }

    if (!this.blocker) return

    try {
      const parsed = parse(pageUrl)
      const hostname = parsed.hostname || host
      const domain = parsed.domain || host
      const { active, styles, scripts } = this.blocker.getCosmeticsFilters({
        domain,
        hostname,
        url: pageUrl,
        getBaseRules: true,
        getInjectionRules: true,
        getExtendedRules: false,
        getRulesFromHostname: true,
        getRulesFromDOM: false
      })
      if (!active) return
      if (styles) {
        void wc.insertCSS(styles, { cssOrigin: 'user' }).catch(() => {})
      }
      for (const script of scripts) {
        void wc.executeJavaScript(script, true).catch(() => {})
      }
    } catch {
      // Ignore cosmetic injection errors on navigating frames
    }
  }

  public attachToSession(options: SessionPipelineOptions): void {
    const { session, storage, getTabInfoByWebContentsId, onRequestBlocked } = options
    if (this.attachedSessions.has(session)) return
    this.attachedSessions.add(session)

    session.webRequest.onBeforeRequest({ urls: ['<all_urls>'] }, (details, callback) => {
      const settings = storage.getSettings()

      // 1. HTTPS-First upgrade for top-level http:// navigations (excluding local/LAN/explicit fallback)
      if (
        settings.httpsFirst &&
        details.resourceType === 'mainFrame' &&
        details.url.startsWith('http://')
      ) {
        const host = extractHostname(details.url)
        if (host && !isPrivateOrLocalHost(host) && !this.downgradedHttpHosts.has(host)) {
          const upgraded = details.url.replace(/^http:\/\//i, 'https://')
          callback({ redirectURL: upgraded })
          return
        }
      }

      // 2. Ad & Tracker Blocking (never interfere with localhost/LAN dev servers or essential AI/auth flows)
      if (settings.adBlockGlobal) {
        const reqHost = extractHostname(details.url)
        if (isPrivateOrLocalHost(reqHost) || isEssentialHost(reqHost)) {
          callback({})
          return
        }
        const tabInfo = details.webContentsId
          ? getTabInfoByWebContentsId(details.webContentsId)
          : null
        const pageHost = tabInfo?.host || extractHostname(details.referrer || '')

        if (!pageHost || (!storage.isAdblockDisabledForHost(pageHost) && !isPrivateOrLocalHost(pageHost))) {
          if (this.matchesExtraRules(details.url, pageHost)) {
            if (details.webContentsId) onRequestBlocked(details.webContentsId)
            callback({ cancel: true })
            return
          }

          if (this.blocker) {
            const effectiveDetails =
              !details.referrer && tabInfo?.url
                ? { ...details, referrer: tabInfo.url }
                : details
            const request = fromElectronDetails(effectiveDetails)
            if (this.blocker.config.guessRequestTypeFromUrl && request.type === 'other') {
              request.guessTypeOfRequest()
            }
            const { redirect, rewrite, match } = this.blocker.match(request)
            if (redirect) {
              if (details.webContentsId) onRequestBlocked(details.webContentsId)
              callback({ redirectURL: redirect.dataUrl })
              return
            }
            if (rewrite?.url) {
              if (details.webContentsId) onRequestBlocked(details.webContentsId)
              callback({ redirectURL: rewrite.url })
              return
            }
            if (match) {
              if (details.webContentsId) onRequestBlocked(details.webContentsId)
              callback({ cancel: true })
              return
            }
          }
        }
      }

      callback({})
    })

    session.webRequest.onHeadersReceived({ urls: ['<all_urls>'] }, (details, callback) => {
      const settings = storage.getSettings()
      if (
        this.blocker &&
        settings.adBlockGlobal &&
        (details.resourceType === 'mainFrame' || details.resourceType === 'subFrame')
      ) {
        const tabInfo = details.webContentsId
          ? getTabInfoByWebContentsId(details.webContentsId)
          : null
        const pageHost = tabInfo?.host || extractHostname(details.url)
        if (
          pageHost &&
          !isPrivateOrLocalHost(pageHost) &&
          !isEssentialHost(pageHost) &&
          !storage.isAdblockDisabledForHost(pageHost)
        ) {
          const rawCSP = this.blocker.getCSPDirectives(fromElectronDetails(details))
          if (rawCSP) {
            const responseHeaders = { ...(details.responseHeaders || {}) }
            const policies = rawCSP.split(';').map((s) => s.trim())
            for (const [name, values] of Object.entries(responseHeaders)) {
              if (name.toLowerCase() === 'content-security-policy') {
                policies.push(...values)
                delete responseHeaders[name]
              }
            }
            responseHeaders['content-security-policy'] = [policies.join(';')]
            callback({ responseHeaders })
            return
          }
        }
      }
      callback({})
    })
  }
}
