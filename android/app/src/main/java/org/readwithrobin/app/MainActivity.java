package org.readwithrobin.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.webkit.HttpAuthHandler;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;

import androidx.annotation.Nullable;

import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;
import com.getcapacitor.Plugin;

import org.readwithrobin.speechlistener.SpeechListenerPlugin;

public class MainActivity extends BridgeActivity {
    private static final String TAG = "RobinMain";

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        WebView.setWebContentsDebuggingEnabled(true);

        final Bridge bridge = this.bridge;
        try {
            @SuppressWarnings("unchecked")
            Class<? extends Plugin> speechListenerClass = (Class<? extends Plugin>) Class.forName("org.readwithrobin.speechlistener.SpeechListenerPlugin");
            bridge.registerPlugin(speechListenerClass);
            Log.d(TAG, "Registered SpeechListener plugin via reflection");
        } catch (ClassNotFoundException e) {
            Log.w(TAG, "SpeechListener plugin class not found", e);
        }
        final WebView webView = bridge.getWebView();
        
        // Ensure WebView settings allow JavaScript and DOM storage
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setMediaPlaybackRequiresUserGesture(false);
        
        Log.d(TAG, "WebView configured: JS=" + settings.getJavaScriptEnabled() + ", mediaGesture=" + settings.getMediaPlaybackRequiresUserGesture());

        // Note: BridgeActivity sets its own WebChromeClient, so we'll handle
        // bridge injection in onPageFinished after BridgeWebViewClient runs

        webView.setWebViewClient(new BridgeWebViewClient(bridge) {
            private String loadNativeBridgeScript(Context ctx) {
                try {
                    InputStream is = ctx.getAssets().open("native-bridge.js");
                    BufferedReader reader = new BufferedReader(new InputStreamReader(is));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        sb.append(line).append("\n");
                    }
                    reader.close();
                    return sb.toString();
                } catch (IOException e) {
                    Log.e(TAG, "Failed to load native-bridge.js", e);
                    return null;
                }
            }

            private void injectNativeBridge(WebView view) {
                String bridgeScript = loadNativeBridgeScript(view.getContext());
                if (bridgeScript != null) {
                    Log.d(TAG, "Injecting native-bridge.js (" + bridgeScript.length() + " chars)");
                    String wrappedScript = "(function() { " +
                        "try { " +
                        bridgeScript + " " +
                        "console.log('[Robin] Bridge script executed');" +
                        "if (window.Capacitor && !window.Capacitor.Plugins) {" +
                        "  window.Capacitor.Plugins = {};" +
                        "  console.log('[Robin] Initialized Capacitor.Plugins object');" +
                        "}" +
                        "} catch(e) { console.error('[Robin] Bridge injection error:', e); }" +
                        "})();";
                    view.evaluateJavascript(wrappedScript, value -> Log.d(TAG, "Bridge injection result: " + value));
                } else {
                    Log.e(TAG, "Cannot inject bridge - script not loaded from assets");
                }
            }

            private void ensureCapacitorAvailable(WebView view) {
                // Helper method to check and expose Capacitor bridge
                view.evaluateJavascript(
                    "(function() {" +
                    "  try {" +
                    "    var cap = window.Capacitor || (window.parent && window.parent.Capacitor) || (window.top && window.top.Capacitor);" +
                    "    if (cap) {" +
                    "      if (!window.Capacitor && window.parent && window.parent.Capacitor) {" +
                    "        window.Capacitor = window.parent.Capacitor;" +
                    "        console.log('[Robin] ✅ Capacitor copied from parent');" +
                    "      }" +
                    "      if (!window.Capacitor && window.top && window.top.Capacitor) {" +
                    "        window.Capacitor = window.top.Capacitor;" +
                    "        console.log('[Robin] ✅ Capacitor copied from top');" +
                    "      }" +
                    "      if (window.Capacitor && !window.CapacitorReady) {" +
                    "        window.CapacitorReady = true;" +
                    "        window.dispatchEvent(new Event('capacitorready'));" +
                    "        console.log('[Robin] ✅ Capacitor ready event dispatched');" +
                    "      }" +
                    "      return true;" +
                    "    }" +
                    "    return false;" +
                    "  } catch(e) {" +
                    "    console.error('[Robin] Error checking Capacitor:', e);" +
                    "    return false;" +
                    "  }" +
                    "})()",
                    value -> {
                        boolean hasCap = "true".equals(value);
                        if (hasCap) {
                            Log.d(TAG, "✅ Capacitor bridge confirmed available");
                        } else {
                            Log.w(TAG, "⚠️ Capacitor bridge not yet available");
                        }
                    }
                );
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                Log.d(TAG, "onPageStarted: " + url);
                super.onPageStarted(view, url, favicon);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                Log.d(TAG, "onPageFinished: " + url);
                
                // Inject the bridge before calling super so Capacitor is ready when the bridge registers plugins
                injectNativeBridge(view);

                super.onPageFinished(view, url);
                
                // Wait for bridge AND plugin registration to complete
                // Bridge needs time to register plugins via JavaScript interface
                view.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        ensureCapacitorAvailable(view);
                        
                        // Check for plugins with retries (they register asynchronously)
                        checkPluginsWithRetry(view, 0, 5);
                    }
                }, 500);
            }
            
            private void checkPluginsWithRetry(WebView view, int attempt, int maxAttempts) {
                String script = "(function() {" +
                    "  var cap = window.Capacitor || (window.parent && window.parent.Capacitor) || (window.top && window.top.Capacitor);" +
                    "  if (!cap) { return JSON.stringify({ cap: false }); }" +
                    "  if (!window.Capacitor) { window.Capacitor = cap; }" +
                    "  cap.Plugins = cap.Plugins || {};" +
                    "  var hasSpeech = !!cap.Plugins.SpeechListener;" +
                    "  if (!hasSpeech && cap.nativePromise) {" +
                    "    cap.Plugins.SpeechListener = {" +
                    "      setLanguage: function(opts){ return cap.nativePromise('SpeechListener','setLanguage', opts || {}); }," +
                    "      setCooldown: function(opts){ return cap.nativePromise('SpeechListener','setCooldown', opts || {}); }," +
                    "      setKeywords: function(opts){ return cap.nativePromise('SpeechListener','setKeywords', opts || {}); }," +
                    "      setSfxMap: function(opts){ return cap.nativePromise('SpeechListener','setSfxMap', opts || {}); }," +
                    "      setPreloadTopN: function(opts){ return cap.nativePromise('SpeechListener','setPreloadTopN', opts || {}); }," +
                    "      setMaxLoaded: function(opts){ return cap.nativePromise('SpeechListener','setMaxLoaded', opts || {}); }," +
                    "      setAudioFocusEnabled: function(opts){ return cap.nativePromise('SpeechListener','setAudioFocusEnabled', opts || {}); }," +
                    "      setBackgroundTrack: function(opts){ return cap.nativePromise('SpeechListener','setBackgroundTrack', opts || {}); }," +
                    "      startBackground: function(){ return cap.nativePromise('SpeechListener','startBackground', {}); }," +
                    "      stopBackground: function(){ return cap.nativePromise('SpeechListener','stopBackground', {}); }," +
                    "      setBackgroundVolume: function(opts){ return cap.nativePromise('SpeechListener','setBackgroundVolume', opts || {}); }," +
                    "      setVolume: function(opts){ return cap.nativePromise('SpeechListener','setVolume', opts || {}); }," +
                    "      setStreams: function(opts){ return cap.nativePromise('SpeechListener','setStreams', opts || {}); }," +
                    "      primeAudio: function(){ return cap.nativePromise('SpeechListener','primeAudio', {}); }," +
                    "      startListening: function(){ return cap.nativePromise('SpeechListener','startListening', {}); }," +
                    "      stopListening: function(){ return cap.nativePromise('SpeechListener','stopListening', {}); }," +
                    "      debugState: function(){ return cap.nativePromise('SpeechListener','debugState', {}); }," +
                    "      playWord: function(opts){ return cap.nativePromise('SpeechListener','playWord', opts || {}); }," +
                    "      getStatus: function(){ return cap.nativePromise('SpeechListener','getStatus', {}); }," +
                    "      ping: function(){ return cap.nativePromise('SpeechListener','ping', {}); }," +
                    "      addListener: function(eventName, listener){ return cap.addListener('SpeechListener', eventName, listener); }" +
                    "    };" +
                    "    hasSpeech = true;" +
                    "    window.dispatchEvent(new Event('capacitorpluginsready'));" +
                    "    console.log('[Robin] ✅ Manually registered SpeechListener proxy');" +
                    "  }" +
                    "  var plugins = Object.keys(cap.Plugins || {});" +
                    "  return JSON.stringify({ cap: true, speechListener: hasSpeech, pluginNames: plugins });" +
                    "})()";

                view.evaluateJavascript(script, value -> {
                    Log.d(TAG, "Plugin check attempt " + (attempt + 1) + ": " + value);
                    boolean done = false;
                    if (value != null && value.length() > 0 && !value.equals("null")) {
                        try {
                            String json = value;
                            if (json.startsWith("\"") && json.endsWith("\"")) {
                                json = json.substring(1, json.length() - 1).replace("\\\"", "\"");
                            }
                            JSONObject obj = new JSONObject(json);
                            boolean cap = obj.optBoolean("cap", false);
                            boolean hasSpeech = obj.optBoolean("speechListener", false);
                            if (cap && hasSpeech) {
                                Log.d(TAG, "✅ SpeechListener plugin confirmed available! Plugins=" + obj.optJSONArray("pluginNames"));
                                done = true;
                            }
                        } catch (JSONException e) {
                            Log.w(TAG, "Failed to parse plugin check result: " + value, e);
                        }
                    }

                    if (!done) {
                        if (attempt < maxAttempts - 1) {
                            view.postDelayed(() -> checkPluginsWithRetry(view, attempt + 1, maxAttempts), 300);
                        } else {
                            Log.w(TAG, "⚠️ SpeechListener plugin not found after " + maxAttempts + " attempts");
                        }
                    }
                });
            }

            @Override
            public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler, String host, String realm) {
                if (host != null && (host.endsWith("readwithrobin.org") || host.contains("bubbleapps.io"))) {
                    // DEV ONLY (remove for prod)
                    handler.proceed("happy", "kids");
                } else {
                    super.onReceivedHttpAuthRequest(view, handler, host, realm);
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                final String url = request.getUrl().toString();
                if (url.contains("readwithrobin.org") || url.contains("bubbleapps.io")) {
                    return false; // keep inside webview
                }
                try {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    startActivity(intent);
                } catch (Exception ignored) {}
                return true;
            }
        });
    }

    @Override
    public void onBackPressed() {
        final Bridge bridge = this.bridge;
        if (bridge != null) {
            WebView webView = bridge.getWebView();
            if (webView != null && webView.canGoBack()) {
                webView.goBack();
                return;
            }
        }
        super.onBackPressed();
    }
}
