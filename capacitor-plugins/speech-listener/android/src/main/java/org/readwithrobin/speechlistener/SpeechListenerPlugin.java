package org.readwithrobin.speechlistener;

import android.Manifest;

import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

@CapacitorPlugin(
    name = "SpeechListener",
    permissions = {
        @Permission(strings = { Manifest.permission.RECORD_AUDIO }, alias = "microphone")
    }
)
public class SpeechListenerPlugin extends Plugin {

    private SpeechService service;

    @Override
    public void load() {
        service = new SpeechService(getContext(), (event, data) -> {
            JSObject payload = new JSObject();
            for (String k : data.keySet()) payload.put(k, data.get(k));
            notifyListeners(event, payload, true);
            return null;
        });
    }

    // -------- Lifecycle bridge to keep recognizer stable --------
    @Override
    protected void handleOnResume() {
        super.handleOnResume();
        if (service != null) service.onHostResume();
    }

    @Override
    protected void handleOnPause() {
        if (service != null) service.onHostPause();
        super.handleOnPause();
    }

    @Override
    protected void handleOnDestroy() {
        if (service != null) service.onHostDestroy();
        super.handleOnDestroy();
    }

    // ---------- config ----------
    @PluginMethod public void setLanguage(PluginCall call) {
        service.setLanguage(call.getString("language", "en-US"));
        call.resolve();
    }
    @PluginMethod public void setCooldown(PluginCall call) {
        service.setCooldown(call.getLong("cooldownMs", 500L));
        call.resolve();
    }
    @PluginMethod public void setPreloadTopN(PluginCall call) {
        service.setPreloadTopN(call.getInt("n", 32));
        call.resolve();
    }
    @PluginMethod public void setMaxLoaded(PluginCall call) {
        service.setMaxLoaded(call.getInt("max", 128));
        call.resolve();
    }
    @PluginMethod public void setKeywords(PluginCall call) {
        service.setKeywordsCsv(call.getString("keywordsCsv", ""));
        call.resolve();
    }
    @PluginMethod public void setSfxMap(PluginCall call) {
        service.setSfxMapJson(call.getString("sfxMapJson", "{}"));
        call.resolve();
    }
    @PluginMethod public void setAudioFocusEnabled(PluginCall call) {
        service.setAudioFocusEnabled(call.getBoolean("enabled", false));
        call.resolve();
    }
    @PluginMethod public void setBackgroundTrack(PluginCall call) {
        service.setBackgroundTrack(call.getString("url", null));
        call.resolve();
    }
    @PluginMethod public void startBackground(PluginCall call) {
        service.startBackground();
        call.resolve();
    }
    @PluginMethod public void stopBackground(PluginCall call) {
        service.stopBackground();
        call.resolve();
    }
    @PluginMethod public void setBackgroundVolume(PluginCall call) {
        Double value = call.getDouble("volume", 1.0);
        float vol = value != null ? value.floatValue() : 1.0f;
        service.setBackgroundVolume(vol);
        call.resolve();
    }
    @PluginMethod public void setVolume(PluginCall call) {
        Float leftVal = call.getDouble("left", 1.0) != null ? call.getDouble("left", 1.0).floatValue() : 1.0f;
        Float rightVal = call.getDouble("right", 1.0) != null ? call.getDouble("right", 1.0).floatValue() : 1.0f;
        float left = leftVal;
        float right = rightVal;
        service.setVolume(left, right);
        call.resolve();
    }
    @PluginMethod public void setStreams(PluginCall call) {
        int maxStreams = call.getInt("maxStreams", 4);
        service.setStreams(maxStreams);
        call.resolve();
    }

    // ---------- lifecycle ----------
    @PluginMethod public void primeAudio(PluginCall call) {
        service.primeAudio();
        call.resolve();
    }

    @PluginMethod public void startListening(PluginCall call) {
        if (getPermissionState("microphone") == PermissionState.GRANTED) {
            service.startListening();
            call.resolve();
        } else {
            requestPermissionForAlias("microphone", call, "onMicPermResult");
        }
    }

    @PermissionCallback
    private void onMicPermResult(PluginCall call) {
        if (getPermissionState("microphone") == PermissionState.GRANTED) {
            service.startListening();
            call.resolve();
        } else {
            call.reject("Microphone permission denied");
        }
    }

    @PluginMethod public void stopListening(PluginCall call) {
        service.stopListening();
        call.resolve();
    }

    // ---------- debug ----------
    @PluginMethod public void debugState(PluginCall call) {
        JSObject result = new JSObject();
        for (var e : service.debugState().entrySet()) {
            Object v = e.getValue();
            result.put(e.getKey(), v);
        }
        call.resolve(result);
    }

    @PluginMethod public void playWord(PluginCall call) {
        String word = call.getString("word", "").toLowerCase();
        boolean ok = !word.isEmpty() && service.playWord(word);
        JSObject res = new JSObject();
        res.put("ok", ok);
        call.resolve(res);
    }

    @PluginMethod public void getStatus(PluginCall call) {
        JSObject res = new JSObject();
        res.put("running", service.isRunning());
        res.put("hasFocus", service.getHasAudioFocus());
        call.resolve(res);
    }

    @PluginMethod public void ping(PluginCall call) {
        JSObject res = new JSObject();
        res.put("ok", true);
        call.resolve(res);
    }
}
