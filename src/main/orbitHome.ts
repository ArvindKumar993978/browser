export const ORBIT_HOME_URL = 'orbit://home/'

export function isOrbitHomeUrl(rawUrl: string): boolean {
  const normalized = rawUrl.trim().toLowerCase()
  return normalized === 'orbit://home' || normalized === 'orbit://home/'
}

/**
 * Replaces search-provider branding in tab titles so users see "Orbit Search".
 */
export function sanitizeSearchTitle(rawTitle: string, url: string): string {
  if (isOrbitHomeUrl(url)) {
    return 'Orbit Search'
  }
  const title = rawTitle.trim()
  if (!title) return 'Orbit Search'

  let host = ''
  try {
    host = new URL(url).hostname.toLowerCase()
  } catch {
    host = ''
  }

  if (host === 'duckduckgo.com' || host.endsWith('.duckduckgo.com')) {
    if (/^duckduckgo\b/i.test(title)) {
      return 'Orbit Search'
    }
    const stripped = title.replace(/\s*(?:at|—|-|\|)\s*DuckDuckGo\s*$/i, '').trim()
    return stripped ? `${stripped} — Orbit Search` : 'Orbit Search'
  }

  return title
}

export const ORBIT_HOME_HTML = `<!doctype html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Orbit Search</title>
  <style>
    * { box-sizing: border-box; }
    body {
      margin: 0;
      min-height: 100vh;
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      background: radial-gradient(circle at 50% 18%, #1e293b 0%, #0b1120 55%, #060913 100%);
      color: #f8fafc;
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      padding: 24px;
    }
    .wrap {
      width: 100%;
      max-width: 640px;
      text-align: center;
    }
    .brand {
      display: inline-flex;
      align-items: center;
      gap: 10px;
      margin-bottom: 10px;
    }
    .orb {
      width: 36px;
      height: 36px;
      border-radius: 999px;
      background: linear-gradient(135deg, #38bdf8 0%, #6366f1 55%, #34d399 100%);
      box-shadow: 0 0 24px rgba(56, 189, 248, 0.35);
    }
    h1 {
      margin: 0;
      font-size: 32px;
      font-weight: 800;
      letter-spacing: -0.03em;
      background: linear-gradient(90deg, #f8fafc 0%, #93c5fd 100%);
      -webkit-background-clip: text;
      -webkit-text-fill-color: transparent;
    }
    .tag {
      margin: 0 0 26px;
      font-size: 13px;
      color: #94a3b8;
    }
    .search-box {
      display: flex;
      align-items: center;
      gap: 8px;
      background: rgba(15, 23, 42, 0.88);
      border: 1px solid rgba(71, 85, 105, 0.7);
      border-radius: 999px;
      padding: 6px 8px 6px 18px;
      box-shadow: 0 14px 36px rgba(2, 6, 23, 0.55);
    }
    .search-box:focus-within {
      border-color: #38bdf8;
      box-shadow: 0 0 0 3px rgba(56, 189, 248, 0.16), 0 14px 36px rgba(2, 6, 23, 0.55);
    }
    input {
      flex: 1;
      min-width: 0;
      background: transparent;
      border: 0;
      outline: none;
      color: #f8fafc;
      font-size: 15px;
      padding: 8px 0;
    }
    input::placeholder {
      color: #64748b;
    }
    button {
      border: 0;
      border-radius: 999px;
      padding: 10px 20px;
      font-size: 13px;
      font-weight: 600;
      cursor: pointer;
      color: #fff;
      background: linear-gradient(135deg, #0284c7 0%, #4f46e5 100%);
    }
    button:hover {
      filter: brightness(1.08);
    }
    .shortcuts {
      margin-top: 28px;
      display: flex;
      flex-wrap: wrap;
      justify-content: center;
      gap: 10px;
    }
    .tile {
      text-decoration: none;
      color: #cbd5e1;
      font-size: 12px;
      font-weight: 500;
      padding: 8px 14px;
      border-radius: 999px;
      background: rgba(30, 41, 59, 0.65);
      border: 1px solid rgba(51, 65, 85, 0.8);
      transition: transform 0.12s ease, border-color 0.12s ease;
    }
    .tile:hover {
      transform: translateY(-1px);
      border-color: #38bdf8;
      color: #fff;
    }
  </style>
</head>
<body>
  <main class="wrap">
    <div class="brand">
      <div class="orb"></div>
      <h1>Orbit Search</h1>
    </div>
    <p class="tag">Fast, ad-free browsing • Built-in tracker shield</p>
    <form id="searchForm" class="search-box">
      <input id="q" type="text" autofocus autocomplete="off" placeholder="Search the web or enter a URL..." />
      <button type="submit">Search</button>
    </form>
    <nav class="shortcuts">
      <a class="tile" href="https://www.youtube.com">YouTube</a>
      <a class="tile" href="https://www.google.com">Google</a>
      <a class="tile" href="https://github.com">GitHub</a>
      <a class="tile" href="https://www.wikipedia.org">Wikipedia</a>
      <a class="tile" href="https://www.linkedin.com">LinkedIn</a>
    </nav>
  </main>
  <script>
    document.getElementById('searchForm').addEventListener('submit', function (e) {
      e.preventDefault();
      var raw = (document.getElementById('q').value || '').trim();
      if (!raw) return;
      if (/^https?:\\/\\//i.test(raw)) {
        window.location.href = raw;
        return;
      }
      if (!/\\s/.test(raw) && /^[^\\s/:]+\\.[^\\s/:]{2,}/.test(raw)) {
        window.location.href = 'https://' + raw;
        return;
      }
      window.location.href = 'https://duckduckgo.com/?q=' + encodeURIComponent(raw);
    });
  </script>
</body>
</html>`
