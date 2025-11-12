# Capacitor Bridge Injection Fix - Manual Injection for Remote URLs

## Problem Identified
Capacitor's `BridgeWebViewClient` doesn't automatically inject the native bridge JavaScript when loading **remote URLs**. It only injects when loading local files from `webDir`.

## Solution
Manually inject the `native-bridge.js` file from assets into the WebView when the page finishes loading.

## Changes Made

### MainActivity.java
1. **Added bridge loading method**: Reads `native-bridge.js` from assets
2. **Added injection method**: Injects the bridge script into the WebView
3. **Modified onPageFinished**: Injects bridge BEFORE calling `super.onPageFinished()`

## Testing Steps

1. **Rebuild the app**:
   ```bash
   npm run sync
   cd android
   ./gradlew assembleDebug
   ```

2. **Install and run**:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   adb shell am start -n org.readwithrobin.app/.MainActivity
   ```

3. **Check logs**:
   ```bash
   adb logcat | grep -E "(RobinMain|SpeechService|Capacitor)"
   ```

## Expected Log Output

### ✅ Success:
```
RobinMain: Injecting native-bridge.js (XXXXX chars)
RobinMain: Bridge injection result: ...
RobinMain: ✅ Capacitor bridge confirmed available
RobinMain: ✅ SpeechListener plugin confirmed available!
```

### ❌ Failure:
```
RobinMain: Failed to load native-bridge.js
OR
RobinMain: ⚠️ Capacitor bridge not yet available
```

## Troubleshooting

### If bridge injection fails:

1. **Check if native-bridge.js exists in assets**:
   ```bash
   adb shell run-as org.readwithrobin.app ls -la /data/app/org.readwithrobin.app-*/base.apk
   # Or check in Android Studio: app/src/main/assets/
   ```

2. **Check WebView console**:
   - Connect device via USB
   - Open Chrome: `chrome://inspect`
   - Inspect the WebView
   - Look for JavaScript errors

3. **Verify Bridge class initialized**:
   - The `Bridge` class should set up `window.androidBridge` interface
   - Check logcat for any Bridge initialization errors

### If Capacitor loads but plugins don't:

1. **Check plugin registration**:
   - Verify `android/app/src/main/assets/capacitor.plugins.json` exists
   - Verify it contains SpeechListener entry

2. **Check plugin compilation**:
   ```bash
   cd android
   ./gradlew :readwithrobin-speech-listener:build
   ```

## Key Files

- `android/app/src/main/java/org/readwithrobin/app/MainActivity.java` - Manual bridge injection
- `android/app/src/main/assets/native-bridge.js` - Capacitor bridge script (auto-generated)
- `android/app/src/main/assets/capacitor.plugins.json` - Plugin registry (auto-generated)

## Next Steps if Still Not Working

If the manual injection doesn't work, we may need to:
1. Check if `BridgeWebViewClient.onPageFinished()` is being called
2. Verify the Bridge class is properly setting up `window.androidBridge`
3. Consider using `WebViewClient.onPageCommitVisible()` instead of `onPageFinished()`
4. Inject bridge earlier in the page load cycle (e.g., `onProgressChanged`)

## Notes

- The bridge script must run AFTER `window.androidBridge` is set up by the Bridge class
- The bridge script must run BEFORE any page scripts that try to use Capacitor
- If Bubble uses iframes, we also check `window.parent.Capacitor` and `window.top.Capacitor`



