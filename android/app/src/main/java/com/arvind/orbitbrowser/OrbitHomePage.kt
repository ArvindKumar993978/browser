package com.arvind.orbitbrowser

import android.net.Uri

object OrbitHomePage {
    const val ORBIT_HOME_URL = "https://orbit.home/"

    fun isOrbitHomeUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val normalized = rawUrl.trim().lowercase()
        return normalized == "https://orbit.home" ||
            normalized == "https://orbit.home/" ||
            normalized == "orbit://home" ||
            normalized == "orbit://home/"
    }

    fun sanitizeTabTitle(rawTitle: String?, url: String?): String {
        if (isOrbitHomeUrl(url)) return "Orbit Search"
        val title = rawTitle?.trim().orEmpty()
        if (title.isEmpty()) return "Orbit Search"

        val host = try {
            Uri.parse(url ?: "").host?.lowercase().orEmpty()
        } catch (_: Exception) {
            ""
        }

        if (host == "duckduckgo.com" || host.endsWith(".duckduckgo.com")) {
            if (Regex("^duckduckgo\\b", RegexOption.IGNORE_CASE).containsMatchIn(title)) {
                return "Orbit Search"
            }
            val stripped = title.replace(Regex("\\s*(?:at|—|-|\\|)\\s*DuckDuckGo\\s*$", RegexOption.IGNORE_CASE), "").trim()
            return if (stripped.isNotEmpty()) "$stripped — Orbit Search" else "Orbit Search"
        }

        return title
    }

    val HTML: String = """
<!doctype html>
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
      padding: 20px;
    }
    .wrap { width: 100%; max-width: 560px; text-align: center; }
    .brand { display: inline-flex; align-items: center; gap: 10px; margin-bottom: 10px; }
    .orb {
      width: 34px; height: 34px; border-radius: 999px;
      background: linear-gradient(135deg, #38bdf8 0%, #6366f1 55%, #34d399 100%);
      box-shadow: 0 0 22px rgba(56, 189, 248, 0.35);
    }
    h1 {
      margin: 0; font-size: 30px; font-weight: 800; letter-spacing: -0.03em;
      background: linear-gradient(90deg, #f8fafc 0%, #93c5fd 100%);
      -webkit-background-clip: text; -webkit-text-fill-color: transparent;
    }
    .tag { margin: 0 0 24px; font-size: 14px; color: #94a3b8; }
    .search-box {
      display: flex; align-items: center; gap: 8px;
      background: rgba(15, 23, 42, 0.9);
      border: 1px solid rgba(71, 85, 105, 0.75);
      border-radius: 999px;
      padding: 6px 7px 6px 18px;
      box-shadow: 0 12px 32px rgba(2, 6, 23, 0.55);
    }
    .search-box:focus-within { border-color: #38bdf8; }
    input {
      flex: 1; min-width: 0; background: transparent; border: 0; outline: none;
      color: #f8fafc; font-size: 16px; padding: 10px 0;
    }
    input::placeholder { color: #64748b; }
    button {
      border: 0; border-radius: 999px; padding: 11px 18px; font-size: 14px; font-weight: 600;
      color: #fff; background: linear-gradient(135deg, #0284c7 0%, #4f46e5 100%);
    }
    .shortcuts { margin-top: 24px; display: flex; flex-wrap: wrap; justify-content: center; gap: 10px; }
    .tile {
      text-decoration: none; color: #cbd5e1; font-size: 13.5px; font-weight: 500;
      padding: 10px 15px; border-radius: 999px; min-height: 40px;
      display: inline-flex; align-items: center;
      background: rgba(30, 41, 59, 0.7); border: 1px solid rgba(51, 65, 85, 0.85);
    }
  </style>
</head>
<body>
  <main class="wrap">
    <div class="brand">
      <div class="orb"></div>
      <h1>Orbit Search</h1>
    </div>
    <p class="tag">Fast, ad-free mobile browsing • Tracker shield active</p>
    <form id="searchForm" class="search-box">
      <input id="q" type="text" autocomplete="off" placeholder="Search the web or enter URL..." />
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
      if (/^https?:\/\//i.test(raw)) {
        window.location.href = raw;
        return;
      }
      if (!/\s/.test(raw) && /^[^\s/:]+\.[^\s/:]{2,}/.test(raw)) {
        window.location.href = 'https://' + raw;
        return;
      }
      window.location.href = 'https://duckduckgo.com/?q=' + encodeURIComponent(raw);
    });
  </script>
</body>
</html>
    """.trimIndent()

    val HTML_BYTES: ByteArray = HTML.toByteArray(Charsets.UTF_8)
}
