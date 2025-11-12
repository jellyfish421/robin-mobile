// Speech Listener Initialization for Bubble
// This script should be placed in the Bubble "HTML Android Plugin" element
// It waits for Capacitor to be ready before initializing the plugin

(async function() {
  'use strict';
  
  const LOG_PREFIX = '[Robin]';
  const MAX_WAIT_MS = 10000; // 10 second timeout
  const POLL_INTERVAL_MS = 100;
  
  // Helper: Wait for Capacitor AND plugins with timeout
  function waitForCapacitor(timeoutMs = MAX_WAIT_MS) {
    return new Promise((resolve, reject) => {
      const startTime = Date.now();
      
      // Check if already available with plugins
      const checkCap = () => {
        const cap = window.Capacitor || 
                   (window.parent && window.parent.Capacitor) || 
                   (window.top && window.top.Capacitor);
        
        // Check for Capacitor AND SpeechListener plugin
        if (cap && cap.Plugins && cap.Plugins.SpeechListener) {
          // Copy to current window if needed
          if (!window.Capacitor) {
            window.Capacitor = cap;
            console.log(LOG_PREFIX, '✅ Capacitor copied from parent/top window');
          }
          return true;
        }
        return false;
      };
      
      if (checkCap()) {
        resolve(window.Capacitor);
        return;
      }
      
      // Wait for plugins-ready event (dispatched when SpeechListener is available)
      const onPluginsReady = () => {
        if (checkCap()) {
          window.removeEventListener('capacitorpluginsready', onPluginsReady);
          window.removeEventListener('capacitorready', onReady);
          clearInterval(pollInterval);
          resolve(window.Capacitor);
        }
      };
      window.addEventListener('capacitorpluginsready', onPluginsReady);
      
      // Also listen for basic capacitorready event
      const onReady = () => {
        // Even if Capacitor is ready, plugins might not be yet - keep checking
        console.log(LOG_PREFIX, 'Capacitor ready, waiting for plugins...');
      };
      window.addEventListener('capacitorready', onReady);
      
      // Poll as fallback - check every 100ms
      const pollInterval = setInterval(() => {
        if (checkCap()) {
          window.removeEventListener('capacitorpluginsready', onPluginsReady);
          window.removeEventListener('capacitorready', onReady);
          clearInterval(pollInterval);
          resolve(window.Capacitor);
          return;
        }
        
        if (Date.now() - startTime > timeoutMs) {
          window.removeEventListener('capacitorpluginsready', onPluginsReady);
          window.removeEventListener('capacitorready', onReady);
          clearInterval(pollInterval);
          const cap = window.Capacitor || (window.parent && window.parent.Capacitor);
          const pluginNames = cap && cap.Plugins ? Object.keys(cap.Plugins) : [];
          reject(new Error('SpeechListener plugin not found after ' + timeoutMs + 'ms. Available plugins: ' + pluginNames.join(', ')));
        }
      }, POLL_INTERVAL_MS);
    });
  }
  
  try {
    console.log(LOG_PREFIX, 'Waiting for Capacitor bridge...');
    
    const Cap = await waitForCapacitor();
    
    if (!Cap?.Plugins?.SpeechListener) {
      console.error(LOG_PREFIX, '❌ SpeechListener plugin not found');
      console.error(LOG_PREFIX, 'Available plugins:', Object.keys(Cap?.Plugins || {}));
      return;
    }
    
    console.log(LOG_PREFIX, '✅ Capacitor and SpeechListener found!');
    const Speech = Cap.Plugins.SpeechListener;
    
    // Add event listeners
    Speech.addListener('onStatus', (payload) => {
      const data = payload || {};
      console.log('[Status]', data.status || 'unknown', data.detail || '');
    });
    
    Speech.addListener('onKeywordDetected', (payload) => {
      const data = payload || {};
      console.log('[HIT]', data.word || '(unknown)');
    });

    Speech.addListener('telemetry', (payload) => {
      const data = payload || {};
      console.log('[Telemetry]', JSON.stringify(data));
    });
    
    // Configure plugin
    console.log(LOG_PREFIX, 'Configuring SpeechListener...');
    const run = async (label, fn) => {
      try {
        await fn();
        console.log(LOG_PREFIX, label + ' ✔');
      } catch (err) {
        console.error(LOG_PREFIX, label + ' ✖', err);
        throw err;
      }
    };

    await run('setLanguage', () => Speech.setLanguage({ language: 'en-US' }));
    await run('setCooldown', () => Speech.setCooldown({ cooldownMs: 400 }));
    await run('setPreloadTopN', () => Speech.setPreloadTopN({ n: 8 }));
    await run('setMaxLoaded', () => Speech.setMaxLoaded({ max: 32 }));
    await run('setKeywords', () => Speech.setKeywords({ keywordsCsv: 'roar, time' }));
    await run('setSfxMap', () => Speech.setSfxMap({ sfxMapJson: JSON.stringify({
      roar: 'https://cdn.pixabay.com/audio/2022/10/25/audio_9f3c275c61.mp3',
      time: 'https://cdn.pixabay.com/audio/2022/03/15/audio_3f4ee9c495.mp3'
    }) }));
 
    console.log(LOG_PREFIX, 'Priming audio...');
    await run('primeAudio', () => Speech.primeAudio());
 
    console.log(LOG_PREFIX, 'Starting speech recognition...');
    await run('startListening', () => Speech.startListening());
    
    console.log(LOG_PREFIX, '✅ SpeechListener initialized and running!');
    
  } catch (error) {
    console.error(LOG_PREFIX, '❌ Initialization failed:', error.message);
    console.error(LOG_PREFIX, 'Running in web mode - native features unavailable');
  }
})();



