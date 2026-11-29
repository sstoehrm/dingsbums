(ns dingsbums.sound
  "The timer's chime, made with the Web Audio API: no audio files. Browsers
  keep audio off until a user gesture, so core.cljs calls unlock! on each.")

(defonce ^:private context (atom nil))

(defn unlock!
  "Creates the one AudioContext, or resumes it when the browser suspended it.
  Call it from a pointerdown or keydown. A no-op without Web Audio."
  []
  (when-let [ctor (or (.-AudioContext js/window) (.-webkitAudioContext js/window))]
    (let [^js ctx (or @context (reset! context (new ctor)))]
      (when (= "suspended" (.-state ctx)) (.catch (.resume ctx) (fn [_] nil))))))

(defn chime!
  "Two soft bell notes, a fifth apart, from one oscillator. Silent until a
  gesture has unlocked audio: a suspended context would play it at the next."
  []
  (when-let [^js ctx @context]
    (when (= "running" (.-state ctx))
      (let [t (.-currentTime ctx)
            osc (.createOscillator ctx)
            gain (.createGain ctx)
            ^js f (.-frequency osc)
            ^js g (.-gain gain)
            ;; each note dies away before the next: gain events stay in time order
            note (fn [at hz len]
                   (.setValueAtTime f hz at)
                   (.setValueAtTime g 0.0001 at)
                   (.exponentialRampToValueAtTime g 0.25 (+ at 0.015))
                   (.exponentialRampToValueAtTime g 0.0001 (+ at len)))]
        (set! (.-type osc) "sine")
        (note t 880 0.34)
        (note (+ t 0.35) 1320 0.9)
        (.connect osc gain)
        (.connect gain (.-destination ctx))
        (.start osc t)
        (.stop osc (+ t 1.3))))))
