# Capacitor Bridge Injection Fix - Summary

## Problem
When loading the Bubble app from a remote URL (`https://www.readwithrobin.org/version-test/main`), `window.Capacitor` was undefined, causing the SpeechListener plugin to fail initialization.

## Root Cause
1. **Timing Issue**: The Bubble page's JavaScript runs before Capacitor's bridge is fully injected into the WebView
2. **Iframe Context**: Bubble may use iframes, and Capacitor bridge might be in the parent/top window, not accessible from the iframe
3. **Remote URL Loading**: When loading remote URLs (vs local files), Capacitor's bridge injection happens asynchronously and may not be ready when page scripts execute

## Solutions Implemented

### 1. Enhanced MainActivity.java
- **Added WebView settings**: Explicitly enabled JavaScript, DOM storage, and database access
- **Bridge injection helper**: Created `ensureCapacitorAvailable()` method that:
  - Checks for Capacitor in `window`, `window.parent`, and `window.top`
  - Copies Capacitor from parent/top to current window if needed
  - Dispatches `capacitorready` event for scripts to wait on
- **onPageFinished enhancement**: 
  - Calls `super.onPageFinished()` first (to let BridgeWebViewClient inject bridge)
  - Then ensures Capacitor is available and accessible
  - Adds delayed check (300ms) to verify SpeechListener plugin is loaded
  - Logs detailed status to logcat for debugging

### 2. Enhanced Bubble Script (bubble-speech-listener-init.js)
- **Wait for Capacitor**: Implements `waitForCapacitor()` function that:
  - Polls for Capacitor availability with timeout (10 seconds)
  - Listens for `capacitorready` event
  - Checks all window contexts (current, parent, top)
  - Provides detailed error messages
- **Better error handling**: Gracefully falls back to web mode if Capacitor isn't available
- **Logging**: Adds detailed console logs for debugging

## Key Files Modified

1. **android/app/src/main/java/org/readwithrobin/app/MainActivity.java**
   - Added WebView settings configuration
   - Enhanced `onPageFinished()` with bridge availability checks
   - Added helper method for ensuring Capacitor is accessible

2. **bubble-speech-listener-init.js** (NEW)
   - Robust script that waits for Capacitor before initializing plugin
   - Use this in your Bubble "HTML Android Plugin" element instead of the old script

## Next Steps

1. **Replace the script in Bubble**:
   - Copy the contents of `bubble-speech-listener-init.js` into your Bubble "HTML Android Plugin" element
   - Remove the old script

2. **Rebuild and test**:
   ```bash
   npm run sync
   npm run build:android
   # Or use Android Studio to build and run
   ```

3. **Check logs**:
   - Use `adb logcat | grep -E "(RobinMain|SpeechService|Capacitor)"` to see detailed logs
   - Check the WebView console in Chrome DevTools (chrome://inspect)

4. **Verify Capacitor loads**:
   - Look for `[Robin] ✅ Capacitor found!` in logs
   - Look for `[Robin] ✅✅✅ SpeechListener plugin found!` in logs
   - If you see `[Robin] ⚠️ Capacitor not found`, check:
     - Is the app loading the remote URL correctly?
     - Are there any CSP (Content Security Policy) headers blocking scripts?
     - Is JavaScript enabled in WebView settings?

## Debugging Tips

### If Capacitor still doesn't load:

1. **Check WebView console**:
   - Connect device via USB
   - Open Chrome DevTools: `chrome://inspect`
   - Inspect the WebView and check console for errors

2. **Check logcat**:
   ```bash
   adb logcat -s RobinMain:D SpeechService:D Capacitor:*
   ```

3. **Verify plugin registration**:
   - Check `android/app/src/main/assets/capacitor.plugins.json` contains SpeechListener
   - Verify plugin compiles: `./gradlew :readwithrobin-speech-listener:build`

4. **Test bridge injection manually**:
   - In WebView console, run: `window.Capacitor`
   - Should return an object, not `undefined`
   - Check: `window.Capacitor.Plugins.SpeechListener`

## Expected Behavior

When working correctly, you should see:
1. ✅ App loads remote URL
2. ✅ Logcat shows: `[Robin] ✅ Capacitor bridge confirmed available`
3. ✅ Logcat shows: `[Robin] ✅ SpeechListener plugin confirmed available!`
4. ✅ WebView console shows: `[Robin] ✅ Capacitor and SpeechListener found!`
5. ✅ WebView console shows: `[Status] started` when listening begins
6. ✅ Saying "roar" triggers: `[HIT] roar` and sound plays

## Known Issues

- If Bubble uses strict CSP headers, inline scripts might be blocked
- Iframe isolation might prevent access to parent window's Capacitor (our code handles this)
- Network delays might cause timing issues (our delayed checks handle this)

## Future Improvements

- Consider adding a "Capacitor ready" indicator in the UI
- Add retry logic with exponential backoff
- Consider pre-loading the bridge before navigating to remote URL



