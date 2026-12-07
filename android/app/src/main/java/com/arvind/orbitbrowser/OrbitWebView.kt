package com.arvind.orbitbrowser

import android.content.Context
import android.view.View
import android.webkit.WebView

/**
 * Custom WebView that preserves media playback when the browser activity is minimized.
 */
class OrbitWebView(context: Context) : WebView(context) {
    var keepAliveInBackground: Boolean = true

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (keepAliveInBackground && visibility != View.VISIBLE) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }
}
