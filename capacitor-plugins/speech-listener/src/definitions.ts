export interface SpeechListenerPlugin {
  setLanguage(opts: { language: string }): Promise<void>;
  setCooldown(opts: { cooldownMs: number }): Promise<void>;
  setKeywords(opts: { keywordsCsv: string }): Promise<void>;
  setSfxMap(opts: { sfxMapJson: string }): Promise<void>;

  // performance knobs
  setPreloadTopN(opts: { n: number }): Promise<void>;       // how many to preload eagerly
  setMaxLoaded(opts: { max: number }): Promise<void>;       // max sounds kept in SoundPool LRU

  startListening(): Promise<void>;
  stopListening(): Promise<void>;
  primeAudio(): Promise<void>;

  addListener(
    eventName: 'onKeywordDetected',
    listenerFunc: (data: { word: string }) => void
  ): Promise<void>;
  addListener(
    eventName: 'onStatus',
    listenerFunc: (data: { status: string; detail?: string }) => void
  ): Promise<void>;
}
