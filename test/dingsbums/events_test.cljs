(ns dingsbums.events-test
  (:require [dingsbums.test-env]
            [cljs.test :refer [deftest is testing use-fixtures]]
            [hammer.core :refer [mount! dispatch-sync]]
            [hammer.state :as state]
            [hammer.testing :as t]
            [hammer.tubes :as tubes]
            [dingsbums.events :as ev]
            [dingsbums.geom :as geom]
            [dingsbums.log]
            [dingsbums.ops :as ops]
            [dingsbums.themes :as themes]))

(def board (assoc ev/initial-db :route :board :session "s1"))
(def sticky {:id "a" :kind :sticky :x 0 :y 0 :w 100 :h 100 :z 1 :fill "#fff176" :text "hi"})
(def shape {:id "b" :kind :shape :shape :rect :x 200 :y 0 :w 100 :h 100 :z 2})
(def with-objs (assoc board :objects {"a" sticky "b" shape}))

(defn- pe [sx sy & {:as opts}] (merge {:sx sx :sy sy :button 0 :shift? false :t 0} opts))

(defn- drag
  "Effect map of pointer-up after down at [x1 y1] and a move to [x2 y2]."
  [db [x1 y1] [x2 y2]]
  (let [db (:db (ev/pointer-down db (pe x1 y1)))
        db (or (:db (ev/pointer-move db (pe x2 y2 :t 100))) db)]
    (ev/pointer-up db (pe x2 y2 :t 100))))

(defn- objects-of [fx] (vals (get-in fx [:db :objects])))

(deftest key-actions
  (is (= [:history/undo] (ev/key-action {:key "z" :ctrl? true})))
  (is (= [:history/redo] (ev/key-action {:key "Z" :ctrl? true :shift? true})))
  (is (= [:history/redo] (ev/key-action {:key "y" :ctrl? true})))
  (is (= [:selection/group] (ev/key-action {:key "g" :ctrl? true})))
  (is (= [:selection/ungroup] (ev/key-action {:key "G" :ctrl? true :shift? true})))
  (is (= [:edit/start] (ev/key-action {:key "F2"})))
  (is (= [:selection/delete] (ev/key-action {:key "Delete"})))
  (is (= [:selection/delete] (ev/key-action {:key "Backspace"})))
  (is (= [:selection/clear] (ev/key-action {:key "Escape"})))
  (is (= [:space true] (ev/key-action {:key " "})))
  (is (= [:selection/layer :front] (ev/key-action {:key "Home"})))
  (is (= [:selection/layer :back] (ev/key-action {:key "End"})))
  (is (= [:selection/nudge -1 0 false] (ev/key-action {:key "ArrowLeft"})))
  (is (= [:selection/nudge 1 0 false] (ev/key-action {:key "ArrowRight"})))
  (is (= [:selection/nudge 0 -1 false] (ev/key-action {:key "ArrowUp"})))
  (is (= [:selection/nudge 0 1 false] (ev/key-action {:key "ArrowDown"})))
  (is (= [:selection/nudge 0 10 false] (ev/key-action {:key "ArrowDown" :shift? true})) "Shift: 10")
  (is (= [:selection/nudge 1 0 true] (ev/key-action {:key "ArrowRight" :repeat? true})) "held keys repeat")
  (is (nil? (ev/key-action {:key "ArrowLeft" :alt? true})) "Alt+arrow is the browser's back/forward")
  (is (nil? (ev/key-action {:key "ArrowLeft" :ctrl? true})))
  (is (nil? (ev/key-action {:key "c" :ctrl? true})) "browser copy untouched")
  (is (nil? (ev/key-action {:key "a"})))
  (is (nil? (ev/key-action {:key "m"})) "no timer tool: the timer has a window of its own"))

(deftest wheel
  (let [cam (fn [db e] (get-in (ev/wheel db (merge {:dx 0 :dy 0 :sx 0 :sy 0} e)) [:db :camera]))
        zoom (fn [db e] (:zoom (cam db e)))
        hand (assoc board :hand? true)]
    (is (= {:x 3 :y 40 :zoom 1} (cam board {:dx 3 :dy 40})))
    (is (= {:x 40 :y 0 :zoom 1} (cam board {:dy 40 :shift? true})) "shift scrolls sideways")
    (is (= {:x 40 :y 0 :zoom 1} (cam board {:dx 40 :shift? true})) "browsers that already swap the axes")
    (is (= 1.15 (zoom board {:dy -100 :ctrl? true})) "a mouse notch zooms in 15%")
    (is (= (/ 1 1.15) (zoom board {:dy 100 :ctrl? true})) "and out 15%")
    (is (= 1.15 (zoom board {:dy -1000 :ctrl? true})) "never more per event")
    (is (= (js/Math.exp 0.04) (zoom board {:dy -4 :ctrl? true})) "a trackpad pinch stays proportional")
    (is (= [5 6] (geom/world->screen (cam board {:dy -100 :ctrl? true :sx 5 :sy 6}) [5 6])) "at the pointer")
    (is (= 1.15 (zoom hand {:dy -100})) "hand mode: the wheel zooms")
    (is (= {:x 40 :y 0 :zoom 1} (cam hand {:dy 40 :shift? true})) "hand mode: shift still scrolls sideways")
    (is (= {:x 40 :y 0 :zoom 1} (cam hand {:dx 40})) "hand mode: a sideways wheel scrolls sideways"))
  (is (= 40 (ev/wheel-px 40 0 800)) "pixels")
  (is (= 48 (ev/wheel-px 3 1 800)) "lines (Firefox)")
  (is (= 800 (ev/wheel-px 1 2 800)) "pages"))

(deftest tool-keys
  (doseq [[k tool] {"v" :select "t" :text "f" :frame "n" :sticky "l" :connection
                    "d" :dot "c" :counter "x" :scale-x "y" :scale-xy}]
    (is (= [:tool/select tool] (ev/key-action {:key k})) k))
  (is (= [:tool/select :text] (ev/key-action {:key "T"})) "caps lock")
  (is (= [:tool/select :text] (ev/key-action {:key "T" :shift? true})) "with shift too: the tooltips show capitals")
  (is (= [:tool/shapes] (ev/key-action {:key "s"})))
  (is (= [:hand/toggle] (ev/key-action {:key "h"})))
  (is (nil? (ev/key-action {:key "f" :alt? true})) "Alt+letter is the browser's")
  (is (nil? (ev/key-action {:key "s" :repeat? true})) "holding a key does not cycle")
  (is (nil? (ev/hand-toggle ev/initial-db)) "not on the landing page")
  (is (= [:shape :rect] ((juxt :tool :shape-kind) (:db (ev/shapes-key board)))) "S picks the shape tool")
  (is (= :star (get-in (ev/shapes-key (assoc board :tool :shape :shape-kind :rect)) [:db :shape-kind])) "again: the next shape")
  (is (= :circle (get-in (ev/shapes-key (assoc board :tool :shape :shape-kind :arrow)) [:db :shape-kind])) "round"))

(deftest tool-toggle-and-hint
  (is (= :sticky (get-in (ev/select-tool board :sticky) [:db :tool])))
  (is (= :select (get-in (ev/select-tool (assoc board :tool :sticky) :sticky) [:db :tool])) "again: back to Select")
  (is (= :select (get-in (ev/select-tool board :select) [:db :tool])))
  (is (nil? (ev/tool-hint :select :rect)))
  (is (= "Click or drag on the board to place a sticky note · N or Esc to cancel" (ev/tool-hint :sticky :rect)))
  (is (= "Click or drag on the board to place a star · S for the next shape, Esc to cancel" (ev/tool-hint :shape :star)))
  (is (= "Drag from one object to another to connect them · L or Esc to cancel" (ev/tool-hint :connection :rect)))
  (is (= "Click or drag on the board to place a dot · D or Esc to cancel" (ev/tool-hint :dot :rect)))
  (doseq [t [:text :frame :counter :scale-x :scale-xy]] (is (string? (ev/tool-hint t :rect)) t)))

(deftest theme
  (let [fx (ev/theme-select board :nord)]
    (is (= :nord (get-in fx [:db :theme])))
    (is (= [:nord (:nord themes/themes)] (:theme/apply fx))))
  (is (= [nil (:parchment themes/themes)] (:theme/apply (ev/theme-select board nil))) "the default is parchment")
  (is (= [nil (:parchment themes/themes)] (:theme/apply (ev/theme-os board true))) "whatever the OS says")
  (is (= [:os (:light themes/themes)] (:theme/apply (ev/theme-select board :os))))
  (is (= [nil (:parchment themes/themes)] (:theme/apply (ev/theme-select board :parchment))) "parchment is the default")
  (is (= [:os (:dark themes/themes)] (:theme/apply (ev/theme-os (assoc board :theme :os) true))) "follow the OS")
  (let [fx (ev/theme-os (assoc board :theme :paper) true)]
    (is (true? (get-in fx [:db :os-dark?])))
    (is (= [:paper (:paper themes/themes)] (:theme/apply fx)) "a picked theme wins over the OS"))
  (is (= [nil (:parchment themes/themes)] (:theme/apply (ev/theme-select board :nope))) "unknown names are dropped"))

(deftest themes-are-only-colours
  (let [ks (set (keys (:parchment themes/themes)))]
    (is (= :parchment (first themes/names)))
    (is (every? #(= ks (set (keys %))) (vals themes/themes)) "every theme sets the same keys")
    (is (every? #(re-matches #"#[0-9a-fA-F]{3,8}" %) (mapcat vals (vals themes/themes))) "and only colours")
    (is (every? themes/pref? (cons :os themes/names)))
    (is (not (themes/pref? :nope)))))

(deftest routing
  (let [fx (ev/route-changed with-objs "")]
    (is (= :landing (get-in fx [:db :route])))
    (is (= {} (get-in fx [:db :objects])))
    (is (contains? fx :hammer.tubes/destroy)))
  (is (nil? (get-in (ev/route-changed (assoc with-objs :sel-menu {:menu :layer :for #{"a"}}) "s2") [:db :sel-menu]))
      "leaving closes an open menu")
  (is (false? (get-in (ev/route-changed (assoc board :loading? true) "") [:db :loading?])) "left while loading")
  (let [fx (ev/route-changed ev/initial-db " abc ")]
    (is (= [:checking "abc"] ((juxt :route :session) (:db fx))))
    (is (true? (get-in fx [:db :loading?])) "the loading screen shows until the snapshot")
    (is (= "api/sessions/abc" (get-in fx [:http :uri])) "relative: works under a proxy's path prefix")
    (is (= [:session/exists "abc"] (get-in fx [:http :on-success]))))
  (is (nil? (ev/route-changed board "s1")) "already on that board")
  (is (nil? (ev/session-exists (assoc board :session "other") "s1")) "stale answer for a session we left")
  (is (= {:url "ws://localhost/ws" :params {:session "s1"}}
         (select-keys (:hammer.tubes/create (ev/session-exists (assoc board :route :checking) "s1")) [:url :params])))
  (let [fx (ev/session-not-found (assoc board :route :checking :loading? true) "s1")]
    (is (= [:landing "Session not found" false] ((juxt :route :error :loading?) (:db fx))))
    (is (= "" (:set-hash fx))))
  (let [fx (ev/session-missing with-objs)]
    (is (= [:landing "Session expired or not found" {}] ((juxt :route :error :objects) (:db fx))))
    (is (false? (get-in (ev/session-missing (assoc board :loading? true)) [:db :loading?])))
    (is (contains? fx :hammer.tubes/destroy)))
  (is (= "x" (:set-hash (ev/landing-join (assoc ev/initial-db :join-input " x ")))))
  (is (nil? (ev/landing-join (assoc ev/initial-db :join-input "  "))))
  (is (= "new" (:set-hash (ev/session-created ev/initial-db {:id "new"})))))

(deftest ws-url
  (is (= "ws://localhost/ws" (ev/ws-url)))
  (is (= "wss://example.com/dingsbums/ws" (ev/ws-url "https://example.com/dingsbums/#s1")) "under a proxy's path prefix")
  (is (= "ws://example.com:8080/ws" (ev/ws-url "http://example.com:8080/"))))

(deftest creating-objects
  (testing "click creates a default-size object centered on the point"
    (let [fx (drag (assoc board :tool :sticky) [300 300] [300 300])
          [o] (objects-of fx)]
      (is (= {:kind :sticky :x 200 :y 200 :w 200 :h 200} (select-keys o [:kind :x :y :w :h])))
      (is (= :select (get-in fx [:db :tool])))
      (is (= #{(:id o)} (get-in fx [:db :selection])))
      (is (= [[:op/upsert [o]]] (:tube/send fx)))))
  (testing "drag spans the rect; text starts editing"
    (let [fx (drag (assoc board :tool :text) [10 10] [110 60])
          [o] (objects-of fx)]
      (is (= {:kind :text :x 10 :y 10 :w 100 :h 50} (select-keys o [:kind :x :y :w :h])))
      (is (= {:id (:id o) :draft ""} (get-in fx [:db :editing])))))
  (testing "shapes take the picked shape"
    (is (= :star (:shape (first (objects-of (drag (assoc board :tool :shape :shape-kind :star) [0 0] [0 0]))))))
    (is (= :circle (get-in (ev/select-shape board :circle) [:db :shape-kind]))))
  (testing "dots and measuring boxes"
    (is (= [{:kind :dot :x 288 :y 288 :w 24 :h 24 :fill "#e57373"}]
           (map #(select-keys % [:kind :x :y :w :h :fill]) (objects-of (drag (assoc board :tool :dot) [300 300] [300 300])))))
    (is (= [{:x 288 :y 288 :w 24 :h 24}]
           (map #(select-keys % [:x :y :w :h]) (objects-of (drag (assoc board :tool :dot) [300 300] [340 310]))))
        "a dot keeps its size: a shaky click still places it where it started")
    (doseq [k [:counter :scale-x :scale-xy]]
      (is (= [k] (map :kind (objects-of (drag (assoc board :tool k) [0 0] [0 0])))) k)))
  (testing "the tool at the press counts, not a key pressed mid-drag"
    (let [db (:db (ev/pointer-down (assoc board :tool :sticky) (pe 0 0)))
          fx (ev/pointer-up (:db (ev/select-tool db :select)) (pe 0 0 :t 100))]
      (is (= [:sticky] (map :kind (objects-of fx))))))
  (testing "connection from a to b; released on nothing it cancels"
    (let [c (first (filter #(= :connection (:kind %))
                           (objects-of (drag (assoc with-objs :tool :connection) [50 50] [201 50]))))]
      (is (= ["a" "b"] ((juxt :from :to) c))))
    (is (= 2 (count (objects-of (drag (assoc with-objs :tool :connection) [50 50] [900 900])))))))

(deftest selecting-and-moving
  (testing "drag moves, sends at most every 33 ms, one history entry"
    (let [db (:db (ev/pointer-down with-objs (pe 10 10)))
          fx1 (ev/pointer-move db (pe 20 10 :t 10))
          fx2 (ev/pointer-move (:db fx1) (pe 30 10 :t 40))
          fx3 (ev/pointer-up (:db fx2) (pe 30 10 :t 50))]
      (is (= #{"a"} (:selection db)))
      (is (nil? (:tube/send fx1)) "throttled")
      (is (= [[:op/patch [{:id "a" :x 20 :y 0 :w 100 :h 100}]]] (:tube/send fx2)))
      (is (= [[:op/patch [{:id "a" :x 20 :y 0 :w 100 :h 100}]]] (:tube/send fx3)) "final position on pointer-up")
      (is (= 1 (count (get-in fx3 [:db :history :undo]))))))
  (testing "locked objects are selected but stay put"
    (let [fx (drag (assoc-in with-objs [:objects "a" :locked?] true) [10 10] [60 60])]
      (is (= #{"a"} (get-in fx [:db :selection])))
      (is (= 0 (get-in fx [:db :objects "a" :x])))
      (is (nil? (:tube/send fx)))))
  (testing "clicking a group member selects the group; shift toggles"
    (let [db (-> with-objs (assoc-in [:objects "a" :group] "g") (assoc-in [:objects "b" :group] "g"))]
      (is (= #{"a" "b"} (:selection (:db (ev/pointer-down db (pe 10 10))))))
      (is (= #{} (:selection (:db (ev/pointer-down (assoc db :selection #{"a" "b"}) (pe 10 10 :shift? true))))))))
  (testing "rubber band"
    (is (= #{"a"} (get-in (drag with-objs [-10 -10] [150 150]) [:db :selection])))
    (is (= #{} (get-in (drag (assoc with-objs :selection #{"a"}) [500 500] [500 500]) [:db :selection]))
        "click on empty clears"))
  (testing "corner handle resizes the single selected object"
    (let [fx (drag (assoc with-objs :selection #{"a"}) [100 100] [150 120])]
      (is (= {:x 0 :y 0 :w 150 :h 120} (select-keys (get-in fx [:db :objects "a"]) [:x :y :w :h])))
      (is (= 1 (count (get-in fx [:db :history :undo]))))))
  (testing "an image: its corner keeps the aspect ratio, its edge stretches it"
    (let [db (assoc board :objects {"i" {:id "i" :kind :image :x 0 :y 0 :w 100 :h 50 :src "data:image/png;base64,AA"}}
                    :selection #{"i"})]
      (is (= [0 0 200 100] ((juxt :x :y :w :h) (get-in (drag db [100 50] [200 60]) [:db :objects "i"]))))
      (is (= [0 0 160 50] ((juxt :x :y :w :h) (get-in (drag db [100 25] [160 70]) [:db :objects "i"]))))
      (is (= [0 0 100 80] ((juxt :x :y :w :h) (get-in (drag db [50 50] [90 80]) [:db :objects "i"]))))))
  (testing "a dot has no handles: dots in a vote stay alike"
    (let [db (assoc board :objects {"d" {:id "d" :kind :dot :x 0 :y 0 :w 20 :h 20}} :selection #{"d"})]
      (is (= [20 20] ((juxt :w :h) (get-in (drag db [20 20] [60 60]) [:db :objects "d"])))))))

(deftest grip-moving
  (testing "the toolbar's grip moves the selection from wherever it is grabbed, zoomed out too"
    (let [db (assoc with-objs :selection #{"a" "b"} :sel-menu {:menu :layer :for #{"a" "b"}}
                              :camera {:x 0 :y 0 :zoom 0.5} :message "Image too large")
          down (ev/grip-down db (pe 400 -40))
          fx1 (ev/pointer-move (:db down) (pe 420 -30 :t 40))
          fx2 (ev/pointer-up (:db fx1) (pe 420 -30 :t 50))]
      (is (= :move (get-in down [:db :drag :type])))
      (is (nil? (get-in down [:db :sel-menu])) "an open menu closes")
      (is (nil? (get-in down [:db :message])) "the message goes, as on the board")
      (is (= [[40 20] [240 20]] (map (juxt :x :y) (map #(get-in fx2 [:db :objects %]) ["a" "b"]))))
      (is (= 2 (count (second (first (:tube/send fx1))))) "sent live")
      (is (= 1 (count (get-in fx2 [:db :history :undo]))))))
  (testing "nothing to move: locked or only connections; not the right button"
    (is (nil? (ev/grip-down (-> with-objs (assoc :selection #{"a"}) (assoc-in [:objects "a" :locked?] true)) (pe 0 0))))
    (is (nil? (ev/grip-down (assoc with-objs :selection #{"c"}
                                             :objects {"c" {:id "c" :kind :connection :from "a" :to "b"}})
                            (pe 0 0))))
    (is (nil? (ev/grip-down (assoc with-objs :selection #{"a"}) (pe 0 0 :button 2))))))

(deftest remote-changes-during-a-drag
  (let [db (:db (ev/pointer-down with-objs (pe 10 10)))
        db (:db (ev/remote-delete db ["a"]))
        fx (ev/pointer-move db (pe 50 10 :t 100))
        fx2 (ev/pointer-up (:db fx) (pe 50 10 :t 100))]
    (is (nil? (get-in fx [:db :objects "a"])) "a drag does not resurrect an object deleted by someone else")
    (is (nil? (:tube/send fx)))
    (is (nil? (:tube/send fx2))))
  (let [db (:db (ev/pointer-down (assoc with-objs :selection #{"a"}) (pe 100 100)))
        db (:db (ev/remote-delete db ["a"]))
        fx (ev/pointer-move db (pe 150 150 :t 100))]
    (is (nil? (get-in fx [:db :objects "a"])) "nor does a resize"))
  (is (= 7 (get-in (ev/remote-patch with-objs [{:id "a" :x 7}]) [:db :objects "a" :x]))))

(deftest stale-answers-are-ignored
  (is (= [:session/not-found "abc"] (get-in (ev/route-changed ev/initial-db "abc") [:http :on-failure])))
  (is (nil? (ev/session-not-found (assoc board :session "good") "bad" {})) "a late 404 for a session we left")
  (is (= :landing (get-in (ev/session-not-found (assoc board :route :checking :session "bad") "bad" {}) [:db :route])))
  (is (nil? (ev/import-failed (assoc board :session "other") "s1" {})) "a late import answer from another session")
  (is (some? (ev/import-failed board "s1" {})))
  (is (nil? (ev/session-created board {:id "new"})) "already on a board"))

(deftest hand-mode
  (let [hand (assoc with-objs :hand? true :selection #{"a"})
        band (fn [db mods]
               (let [db (:db (ev/pointer-down db (merge (pe 190 -10) mods)))
                     db (:db (ev/pointer-move db (pe 350 150 :t 100)))]
                 (ev/pointer-up db (pe 350 150 :t 100))))]
    (testing "dragging empty canvas pans and keeps the selection"
      (let [fx (drag hand [500 500] [550 520])]
        (is (= {:x -50 :y -20 :zoom 1} (get-in fx [:db :camera])))
        (is (= #{"a"} (get-in fx [:db :selection])))))
    (is (= #{} (get-in (drag hand [500 500] [501 501]) [:db :selection])) "a click on empty canvas clears")
    (let [fx (drag hand [201 10] [251 10])]
      (is (= [#{"b"} 250] [(get-in fx [:db :selection]) (get-in fx [:db :objects "b" :x])]) "objects still select and move"))
    (is (= #{"a" "b"} (get-in (band hand {:shift? true}) [:db :selection])) "shift-drag bands, adding")
    (is (= #{"b"} (get-in (band hand {:ctrl? true}) [:db :selection])) "ctrl-drag bands, replacing")
    (is (= 3 (count (objects-of (drag (assoc hand :tool :sticky) [500 500] [500 500])))) "creating tools still create"))
  (let [fx (ev/hand-toggle board)]
    (is (true? (get-in fx [:db :hand?])))
    (is (true? (:hand/store fx)) "remembered in this browser"))
  (is (false? (get-in (ev/hand-toggle (assoc board :hand? true)) [:db :hand?])))
  (is (true? (get-in (ev/route-changed (assoc board :hand? true) "") [:db :hand?])) "survives leaving a session"))

(deftest presses-go-through-see-through-objects
  (let [frame {:id "f" :kind :frame :x 0 :y 0 :w 400 :h 300 :z 0}
        db (assoc board :objects {"f" frame})
        hand (assoc db :hand? true)]
    (testing "inside a frame, hand mode pans"
      (let [fx (drag hand [200 150] [250 170])]
        (is (= {:x -50 :y -20 :zoom 1} (get-in fx [:db :camera])))
        (is (= frame (get-in fx [:db :objects "f"])))))
    (testing "inside a frame, a press starts a band, not a move"
      (is (= :band (get-in (ev/pointer-down db (pe 200 150)) [:db :drag :type])))
      (let [fx (drag db [200 150] [250 170])]
        (is (= frame (get-in fx [:db :objects "f"])))
        (is (nil? (:tube/send fx))))
      (is (= #{"f"} (get-in (drag db [-10 -10] [410 310]) [:db :selection])) "a band around it still selects it"))
    (testing "its border selects and moves it"
      (doseq [d [db hand]]
        (let [fx (drag d [2 150] [52 150])]
          (is (= [#{"f"} 50] [(get-in fx [:db :selection]) (get-in fx [:db :objects "f" :x])])))))
    (testing "the tolerance is in screen pixels"
      (is (= :band (get-in (ev/pointer-down db (pe 10 150)) [:db :drag :type])) "10 px from the edge")
      (is (= :move (get-in (ev/pointer-down (assoc db :camera {:x 0 :y 0 :zoom 0.5}) (pe 5 75)) [:db :drag :type]))
          "10 world units from the edge, zoomed out"))
    (testing "a selected frame's corner still resizes it"
      (is (= [450 320] ((juxt :w :h) (get-in (drag (assoc db :selection #{"f"}) [400 300] [450 320]) [:db :objects "f"])))))
    (testing "a connection ends on a frame's outline, not inside it"
      (let [db (assoc db :tool :connection :objects {"f" frame "a" (assoc sticky :x 500)})
            conns (fn [fx] (filter #(= :connection (:kind %)) (objects-of fx)))]
        (is (= [["a" "f"]] (map (juxt :from :to) (conns (drag db [550 50] [398 150])))))
        (is (empty? (conns (drag db [550 50] [200 150]))))))))

(deftest navigation
  (let [db (:db (ev/pointer-down board (pe 100 100 :button 1)))
        db (:db (ev/pointer-move db (pe 150 120)))]
    (is (= {:x -50 :y -20 :zoom 1} (:camera db)) "middle-drag pans"))
  (is (= :pan (get-in (ev/pointer-down (assoc board :space? true) (pe 0 0)) [:db :drag :type])) "space+drag pans")
  (is (nil? (ev/pointer-down board (pe 0 0 :button 2))) "right button ignored")
  (is (= {:x 10 :y 20 :zoom 1} (get-in (ev/camera-pan board 10 20) [:db :camera])) "wheel scrolls")
  (is (= 2 (get-in (ev/camera-zoom board 2 0 0) [:db :camera :zoom])))
  (let [cam (get-in (ev/zoom-step board 2) [:db :camera])]
    (is (= 2 (:zoom cam)) "+ and - zoom")
    (is (= [256 192] [(:x cam) (:y cam)]) "around the middle of the viewport")))

(deftest text-editing
  (let [fx (ev/dblclick with-objs (pe 10 10))
        db (:db (ev/edit-input (:db fx) "hello"))
        fx2 (ev/edit-commit db)]
    (is (= {:id "a" :draft "hi"} (get-in fx [:db :editing])))
    (is (= "hello" (get-in fx2 [:db :objects "a" :text])))
    (is (nil? (get-in fx2 [:db :editing])))
    (is (= [[:op/upsert [(assoc sticky :text "hello")]]] (:tube/send fx2)))
    (is (= "hi" (get-in (ev/edit-cancel db) [:db :objects "a" :text])) "Esc aborts"))
  (is (nil? (ev/dblclick (assoc-in with-objs [:objects "a" :locked?] true) (pe 10 10))) "locked: no edit")
  (is (nil? (ev/dblclick with-objs (pe 201 10))) "shapes have no text")
  (is (= {:id "a" :draft "hi"} (get-in (ev/edit-start (assoc with-objs :selection #{"a"})) [:db :editing])) "F2")
  (testing "clicking the canvas commits the edit"
    (let [fx (ev/pointer-down (assoc with-objs :editing {:id "a" :draft "new"}) (pe 900 900))]
      (is (= "new" (get-in fx [:db :objects "a" :text])))
      (is (= [[:op/upsert [(assoc sticky :text "new")]]] (:tube/send fx)))))
  (testing "an aborted new text object is removed"
    (is (empty? (objects-of (ev/edit-cancel (:db (drag (assoc board :tool :text) [0 0] [0 0]))))))))

(deftest selection-menus
  (let [db (assoc with-objs :selection #{"a"})
        opened (:db (ev/menu-toggle db :fill))
        open (fn [db] (ev/open-menu (:sel-menu db) (:selection db)))]
    (is (= :fill (open opened)))
    (is (nil? (open (:db (ev/menu-toggle opened :fill)))) "the same button closes it")
    (is (= :layer (open (:db (ev/menu-toggle opened :layer)))) "the other button switches")
    (is (nil? (open (assoc opened :selection #{"b"}))) "another selection: closed")
    (is (= :fill (open (:db (ev/selection-fill opened "#e57373")))) "stays open for more picks")
    (is (nil? (open (:db (ev/pointer-down opened (pe 500 500))))) "pressing the board closes it")))

(deftest selection-actions
  (let [db (assoc with-objs :selection #{"a" "b"})]
    (let [os (objects-of (ev/selection-group db))]
      (is (= 1 (count (set (map :group os)))))
      (is (every? :group os)))
    (let [fx (ev/selection-delete db)]
      (is (empty? (get-in fx [:db :objects])))
      (is (= #{} (get-in fx [:db :selection])))
      (is (= #{"a" "b"} (set (second (first (:tube/send fx)))))))
    (is (every? :locked? (objects-of (ev/selection-lock db true))))
    (is (= "#e57373" (get-in (ev/selection-fill db "#e57373") [:db :objects "b" :fill])))
    (is (= "#64b5f6" (get-in (ev/selection-text-color db "#64b5f6") [:db :objects "a" :color])))
    (let [box {:id "m" :kind :counter :x 0 :y 0 :w 100 :h 100 :z 1}
          fx (ev/selection-side (assoc db :objects {"m" box} :selection #{"m"}) :top)]
      (is (= [[:op/upsert [(assoc box :side :top)]]] (:tube/send fx)) "the side of a box"))
    (let [box {:id "m" :kind :scale-x :x 0 :y 0 :w 100 :h 100 :z 1}
          db (assoc db :objects {"m" box} :selection #{"m"})
          filled (ev/selection-fill db "#81c784")]
      (is (= [[:op/upsert [(assoc box :fill "#81c784")]]] (:tube/send filled)) "the fill of a box")
      (is (= [[:op/upsert [(assoc box :fill nil)]]] (:tube/send (ev/selection-fill (:db filled) nil))) "and none again")
      (is (empty? (:tube/send (ev/selection-fill (assoc-in db [:objects "m" :locked?] true) "#81c784"))) "locked"))
    (let [fx (ev/selection-layer (assoc db :selection #{"a"}) :front)]
      (is (= ["b" "a"] (mapv :id (geom/draw-order (get-in fx [:db :objects])))))
      (is (= [[:op/upsert [(assoc sticky :z 3)]]] (:tube/send fx)))
      (is (= 1 (count (get-in fx [:db :history :undo])))))
    (is (= {:selection #{} :tool :select} (select-keys (:db (ev/selection-clear (assoc db :tool :text))) [:selection :tool])))))

(deftest arrow-keys-nudge
  (let [fx (ev/selection-nudge (assoc with-objs :selection #{"a" "b"}) 10 -1 false)]
    (is (= [[10 -1] [210 -1]] (map #(mapv (get-in fx [:db :objects %]) [:x :y]) ["a" "b"])))
    (is (= #{{:id "a" :x 10 :y -1 :w 100 :h 100} {:id "b" :x 210 :y -1 :w 100 :h 100}}
           (set (second (first (:tube/send fx))))))
    (is (= {"a" sticky "b" shape} (get-in (ev/history-undo (:db fx)) [:db :objects])) "one undo step back"))
  (testing "an image sends its geometry, never its :src"
    (let [img {:id "i" :kind :image :x 0 :y 0 :w 10 :h 10 :z 1 :src "data:image/png;base64,AAAA"}
          fx (ev/selection-nudge (assoc board :objects {"i" img} :selection #{"i"}) 1 0 false)]
      (is (= [[:op/patch [{:id "i" :x 1 :y 0 :w 10 :h 10}]]] (:tube/send fx)))))
  (testing "locked objects stay put; nothing selected or a drag going on: nothing happens"
    (is (nil? (ev/selection-nudge (-> with-objs (assoc :selection #{"a"}) (assoc-in [:objects "a" :locked?] true)) 1 0 false)))
    (is (nil? (ev/selection-nudge with-objs 1 0 false)))
    (is (nil? (ev/selection-nudge (:db (ev/pointer-down with-objs (pe 10 10))) 1 0 false)))))

(deftest undo-redo-events
  (let [fx (ev/selection-delete (assoc with-objs :selection #{"a"}))
        fx2 (ev/history-undo (:db fx))
        fx3 (ev/history-redo (:db fx2))]
    (is (= sticky (get-in fx2 [:db :objects "a"])))
    (is (= [[:op/upsert [sticky]]] (:tube/send fx2)))
    (is (= [[:op/delete ["a"]]] (:tube/send fx3)))
    (is (= #{} (get-in fx3 [:db :selection])))))

(deftest remote-events
  (let [db (assoc with-objs :selection #{"a" "b"} :history {:undo [{:before {} :after {}}] :redo []})
        db2 (:db (ev/snapshot db {"b" shape}))]
    (is (= {"b" shape} (:objects db2)))
    (is (= #{"b"} (:selection db2)))
    (is (= {:undo [] :redo []} (:history db2)))
    (is (false? (:loading? (:db (ev/snapshot (assoc db :loading? true) {})))) "the snapshot ends loading")
    (is (= #{"b"} (:selection (:db (ev/remote-delete db ["a"])))))
    (is (= 5 (get-in (ev/remote-upsert db [(assoc sticky :x 5)]) [:db :objects "a" :x])))
    (is (nil? (get-in (ev/remote-delete (assoc db :editing {:id "a" :draft "x"}) ["a"]) [:db :editing]))
        "an edit of a remotely deleted object is dropped")))

(deftest pasting
  (let [o (first (objects-of (ev/paste-text (assoc board :viewport [800 600]) "hello")))]
    (is (= {:kind :text :text "hello" :x 250 :y 250 :w 300 :h 100} (select-keys o [:kind :text :x :y :w :h]))))
  (let [o (first (objects-of (ev/paste-image (assoc board :viewport [800 600]) "data:image/png;base64,AA" 1200 300)))]
    (is (= [600 150] [(:w o) (:h o)]) "scaled to fit 600×600"))
  (is (= "Image too large (max 15 MB)"
         (get-in (ev/paste-image board (apply str (repeat 15000001 "a")) 10 10) [:db :message])))
  (is (nil? (ev/paste-text ev/initial-db "x")) "ignored on the landing screen")
  (is (nil? (ev/paste-text (assoc board :loading? true) "x")) "ignored until the snapshot, which would drop it")
  (is (nil? (ev/paste-image (assoc board :loading? true) "data:image/png;base64,AA" 10 10))))

(deftest svg-images
  (let [{:keys [src w h]} (ev/svg-image "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"40\" height=\"20\"><rect width=\"40\" height=\"20\"/></svg>")]
    (is (re-find #"^data:image/svg\+xml;base64," src) "base64, the form an export takes apart")
    (is (= [40 20] [w h]))
    (is (re-find #"<rect" (ev/svg-text src))))
  (let [{:keys [src w h]} (ev/svg-image "<svg viewBox=\"0 0 300 100\"><circle r=\"5\"/></svg>")]
    (is (= [300 100] [w h]) "no size: the viewBox gives it")
    (is (re-find #"width=\"300\"" (ev/svg-text src)) "and is written in, so every browser can draw it")
    (is (re-find #"xmlns=\"http://www.w3.org/2000/svg\"" (ev/svg-text src)) "markup from HTML gets its namespace"))
  (is (= [300 150] ((juxt :w :h) (ev/svg-image "<svg width=\"100%\"></svg>"))) "neither: the browser default")
  (is (= [200 100] ((juxt :w :h) (ev/svg-image "<svg width=\"50%\" viewBox=\"0 0 200 100\"></svg>"))) "percentages are no size")
  (is (= [96 48] ((juxt :w :h) (ev/svg-image "<svg width=\"1in\" height=\"0.5in\"></svg>"))) "absolute units in px")
  (is (= [10 10] ((juxt :w :h) (ev/svg-image "<?xml version=\"1.0\"?>\n<!-- made -->\n<svg width=\"10px\" height=\"10\"></svg>\n"))))
  (is (re-find #"Grüße ✓" (ev/svg-text (:src (ev/svg-image "<svg><text>Grüße ✓</text></svg>")))) "any text survives base64")
  (let [t (js/Date.now)]
    (is (nil? (ev/svg-image (str (apply str (repeat 40 "<!-- c -->\n")) "<p>"))))
    (is (< (- (js/Date.now) t) 1000) "many comments and no SVG: no backtracking for minutes"))
  (is (= [10 10] ((juxt :w :h) (ev/svg-image "<?xml version=\"1.0\"?>\n<!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\" \"x.dtd\" [\n<!ENTITY ns_flows \"http://ns.adobe.com/Flows/1.0/\">\n]>\n<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"/>")))
      "a DOCTYPE with entities, as Illustrator writes")
  (is (= [300 1] ((juxt :w :h) (ev/svg-image "<svg width=\"1e999\" height=\"1\" viewBox=\"0 0 1e999 1\"/>"))) "no infinite size")
  (is (some? (ev/svg-image "<svg><image xlink:href=\"data:,\"/></svg>")) "markup out of a DOM inspector, xlink undeclared")
  (is (nil? (ev/svg-image "hello")))
  (is (nil? (ev/svg-image "<p>not svg</p>")))
  (is (re-find #"<unclosed/></svg>" (ev/svg-text (:src (ev/svg-image "<svg><unclosed></svg>")))) "sloppy markup as a page shows it, well-formed")
  (is (nil? (ev/svg-image "<svg></svg><p>more</p>")) "not just an SVG")
  (is (nil? (ev/svg-image "<svg></svg> and text")))
  (is (re-find #"=\"http://www.w3.org/1999/xlink\"" (ev/svg-text (:src (ev/svg-image "<svg><image xlink:href=\"data:,\"/></svg>")))) "xlink declared, under some prefix")
  (is (nil? (ev/svg-image "see <svg></svg> here")) "text that mentions svg")
  (is (nil? (ev/svg-image nil)))
  (is (nil? (ev/svg-text "data:image/png;base64,AA")) "not an SVG")
  (is (= "<svg/>" (ev/svg-text "data:image/svg+xml;charset=utf-8,%3Csvg%2F%3E")) "URL-encoded SVG too"))

(def line {:id "c" :kind :connection :from "a" :to "b" :z 3})
(def picture {:id "d" :kind :image :x 0 :y 300 :w 60 :h 40 :z 4 :src "data:image/png;base64,AA"})
(def copyable (assoc board :viewport [800 600] :objects {"a" sticky "b" shape "c" line "d" picture}))

(defn- round-trip
  "The objects a copy of sel in db yields when read back from the clipboard."
  [db sel]
  (ev/read-copied (:data (ev/copy-payload (assoc db :selection sel)))))

(deftest copying
  (is (nil? (ev/copy-payload copyable)) "nothing selected: the browser copies")
  (is (= "hi" (:text (ev/copy-payload (assoc copyable :selection #{"a" "d"})))) "plain text for other apps")
  (is (= #{"a" "b" "c"} (set (map :id (round-trip copyable #{"a" "b"})))) "the connection between them comes along")
  (is (= #{"a"} (set (map :id (round-trip copyable #{"a" "c"})))) "a connection with an end left behind does not")
  (is (= [picture] (round-trip copyable #{"d"})) "an image, with its source")
  (is (nil? (ev/read-copied "{:dingsbums/objects [{:id \"x\" :kind :evil}]}")) "invalid objects are dropped")
  (is (nil? (ev/read-copied "(not a map")) "garbage")
  (is (nil? (ev/read-copied nil))))

(deftest copying-images
  (is (= (:src picture) (:image (ev/copy-payload (assoc copyable :selection #{"d"})))) "a single image goes out as a picture too")
  (is (nil? (:image (ev/copy-payload (assoc copyable :selection #{"a" "d"})))) "not mixed with other objects")
  (let [{:keys [data]} (ev/copy-payload (assoc copyable :selection #{"d"}))
        html (ev/copy-html data (:src picture))]
    (is (= [picture] (ev/read-copied (ev/html-copied html))) "the copy rides along in the HTML")
    (is (re-find #"<img src=\"data:image/png" html) "apps that take HTML see the picture"))
  (let [vector (assoc picture :src (:src (ev/svg-image "<svg width=\"4\" height=\"4\"/>")))
        p (ev/copy-payload (assoc copyable :objects {"d" vector} :selection #{"d"}))]
    (is (re-find #"^<svg" (:text p)) "an SVG goes out as its markup for text editors")
    (is (= (:src vector) (:image p)) "and as a picture"))
  (is (nil? (ev/html-copied "<p>hello <img src=\"x.png\"></p>")) "HTML from elsewhere")
  (is (nil? (ev/html-copied nil))))

(deftest pasting-objects
  (let [copied (round-trip copyable #{"a" "b"})
        fx (ev/paste-objects copyable copied)
        objects (get-in fx [:db :objects])
        new-ids (get-in fx [:db :selection])
        news (map objects new-ids)
        by-kind (into {} (map (juxt :kind identity)) news)]
    (is (= 7 (count objects)) "originals stay, three copies")
    (is (= 3 (count new-ids)) "the copies are selected")
    (is (not-any? #{"a" "b" "c"} new-ids) "with fresh ids")
    (is (= [(:id (:sticky by-kind)) (:id (:shape by-kind))] ((juxt :from :to) (:connection by-kind)))
        "the connection joins the copies")
    (is (= [20 20] ((juxt :x :y) (:sticky by-kind))) "offset from visible originals")
    (is (= [220 20] ((juxt :x :y) (:shape by-kind))) "keeping the layout")
    (is (= [5 6 7] (sort (map :z news))) "on top, in their order")
    (is (= 3 (count (:tube/send fx))) "one upsert each")
    (is (nil? (ev/paste-objects (:db fx) [])) "nothing to paste")
    (is (= (:objects copyable) (get-in (ev/history-undo (:db fx)) [:db :objects])) "one undo removes them")
    (let [fx2 (ev/paste-objects (:db fx) copied)
          sticky2 (some #(when (= :sticky (:kind %)) %) (map (get-in fx2 [:db :objects]) (get-in fx2 [:db :selection])))]
      (is (= [40 40] ((juxt :x :y) sticky2)) "pasting again cascades")))
  (let [fx (ev/paste-objects (assoc copyable :camera {:x 5000 :y 5000 :zoom 1}) [sticky])
        o (get-in fx [:db :objects (first (get-in fx [:db :selection]))])]
    (is (= [5350 5250] ((juxt :x :y) o)) "originals out of view: the middle of the view"))
  (let [grouped (map #(assoc % :group "g" :locked? true) [sticky shape])
        news (vals (apply dissoc (get-in (ev/paste-objects copyable grouped) [:db :objects]) (keys (:objects copyable))))]
    (is (apply = (map :group news)) "copies form a group")
    (is (not= "g" (:group (first news))) "of their own")
    (is (not-any? :locked? news) "unlocked"))
  (is (= "Image too large (max 15 MB)"
         (get-in (ev/paste-objects copyable [(assoc picture :src (apply str (repeat 15000001 "a")))]) [:db :message])))
  (is (nil? (ev/paste-objects copyable [(assoc sticky :x ##Inf)])) "geometry must be finite")
  (let [fx (ev/paste-objects copyable [sticky shape (assoc line :group "h")])]
    (is (every? #(or (not (contains? % :group)) (string? (:group %))) (vals (get-in fx [:db :objects])))
        "a grouped connection keeps a valid group"))
  (is (nil? (ev/paste-objects ev/initial-db [sticky])) "ignored on the landing screen"))

;; who is here

(deftest user-name
  (testing "asked for on a board until given; saved in this browser"
    (is (ev/name-dialog? :board nil nil))
    (is (not (ev/name-dialog? :landing nil nil)))
    (is (not (ev/name-dialog? :board "Ada" nil)))
    (is (ev/name-dialog? :board "Ada" "Ad") "renaming")
    (let [fx (ev/name-save (:db (ev/name-input board "  Ada  ")))]
      (is (= ["Ada" nil] ((juxt :name :naming) (:db fx))))
      (is (= "Ada" (:name/store fx)))
      (is (nil? (:tube/send fx)) "offline: the next hello tells it")))
  (is (nil? (ev/name-save (:db (ev/name-input board "   ")))) "a blank name is not taken")
  (is (nil? (ev/name-save board)) "nor no name")
  (is (= "a b" (get-in (ev/name-save (:db (ev/name-input board "a\tb"))) [:db :name])) "no control characters")
  (is (= 32 (count (get-in (ev/name-save (:db (ev/name-input board (apply str (repeat 40 "x"))))) [:db :name]))))
  (testing "shortening never cuts an emoji in half"
    (let [x31 (apply str (repeat 31 "x"))]
      (is (= x31 (ev/clean-name (str x31 "\uD83D\uDE00"))))
      (is (= (apply str (repeat 30 "x")) (ev/clean-name (str (apply str (repeat 30 "x")) " \uD83D\uDE00"))) "nor ends in a space")
      (is (= (str "Ada" "\uD83D\uDE00") (ev/clean-name "Ada\uD83D\uDE00")))
      (is (= "A b" (ev/clean-name "A\uDE00b\uD83D")) "a stray half is dropped like a control character")
      (is (every? ops/valid-name? (map #(ev/clean-name (str (apply str (repeat % "x")) (apply str (repeat 20 "\uD83D\uDE00")))) (range 33))))))
  (testing "in the browser, as on the server"
    (let [h "\uD83D" l "\uDE00" e (str h l)]
      (doseq [[s blanked] [[(str "a" e "b") (str "a" e "b")] [(str e "\t" e) (str e " " e)]
                           [(str h "a") " a"] [(str "a" h "b") "a b"] [(str "a" h) "a "]
                           [(str l "a") " a"] [(str "a" l "b") "a b"] [(str "a" l) "a "]
                           [(str e l) (str e " ")] [(str h e) (str " " e)] [(str l h) "  "]]]
        (is (= blanked (ops/blank-junk s)) "only stray halves of an emoji become spaces")
        (is (= (= s blanked) (ops/valid-name? s))))))
  (is (= [[:presence/update {:name "Bo"}]]
         (:tube/send (ev/name-save (:db (ev/name-input (assoc board :online? true) "Bo"))))))
  (testing "renaming starts from the name and can be cancelled"
    (let [db (assoc board :name "Ada")]
      (is (= "Ada" (get-in (ev/name-edit db) [:db :naming])))
      (is (nil? (get-in (ev/name-cancel (:db (ev/name-edit db))) [:db :naming])))))
  (is (nil? (ev/name-cancel board)) "without a name the dialog stays")
  (is (nil? (get-in (ev/route-changed (assoc board :name "Ada" :naming "x") "") [:db :naming])) "leaving closes it"))

(deftest presence
  (let [online (assoc with-objs :online? true)]
    (testing "the pointer's board position goes out, at most every 33 ms"
      (let [db (assoc online :camera {:x 100 :y 0 :zoom 2})
            fx1 (ev/pointer-move db (pe 10 20 :t 100))
            fx2 (ev/pointer-move (:db fx1) (pe 12 20 :t 110))
            fx3 (ev/pointer-move (or (:db fx2) (:db fx1)) (pe 14 20 :t 140))]
        (is (= [[:presence/update {:cursor [105 10]}]] (:tube/send fx1)))
        (is (nil? (:tube/send fx2)) "throttled")
        (is (= [[:presence/update {:cursor [107 10]}]] (:tube/send fx3)))
        (testing "a throttled position still goes out a moment later"
          (let [fx4 (ev/pointer-move (:db fx3) (pe 16 20 :t 150))
                fx5 (ev/pointer-move (:db fx4) (pe 18 20 :t 160))
                fx6 (ev/cursor-flush (:db fx5) 193)]
            (is (= ev/send-interval (:cursor/flush-later fx4)))
            (is (nil? (:cursor/flush-later fx5)) "one flush at a time")
            (is (= [[:presence/update {:cursor [109 10]}]] (:tube/send fx6)) "the latest position")
            (is (nil? (ev/cursor-flush (:db fx6) 200)) "nothing left")
            (is (nil? (ev/cursor-flush (:db (ev/pointer-leave (:db fx5))) 193)) "left the board meanwhile")
            (let [b (assoc (:db (ev/route-changed (:db fx5) "s2")) :route :board :online? true)]
              (is (nil? (ev/cursor-flush b 193)) "nor to the next board's peers")
              (is (= ##-Inf (:cursor-sent b)) "and the throttle starts over"))
            (is (nil? (:tube/send (ev/pointer-move (:db fx6) (pe 20 20 :t 200)))) "the flush counts as a send")
            (is (some? (:tube/send (ev/pointer-move (:db fx6) (pe 20 20 :t 226)))))))))
    (is (nil? (ev/pointer-move with-objs (pe 10 20 :t 100))) "offline: nothing")
    (is (= [[:presence/update {:cursor nil}]] (:tube/send (ev/pointer-leave online))) "off the board")
    (is (nil? (ev/pointer-leave with-objs)))
    (let [db (:db (ev/pointer-down online (pe 10 10)))
          fx (ev/pointer-move db (pe 50 10 :t 100))]
      (is (= [[:op/patch [{:id "a" :x 40 :y 0 :w 100 :h 100}]] [:presence/update {:cursor [50 10]}]] (:tube/send fx))
          "a drag sends its patch and the cursor")))
  (testing "hello is preceded by my name and selection, so the others never see me nameless"
    (is (= [[:presence/update {:name "Ada" :selection ["a" "b"]}] [:session/hello]]
           (:tube/send (ev/tube-connected (assoc board :name "Ada" :selection #{"b" "a"})))))
    (is (= [[:session/hello]] (:tube/send (ev/tube-connected board)))))
  (testing "who is here"
    (let [db (:db (ev/presence-roster board "me" [{:id "me" :color 0} {:id "u2" :color 1 :name "Bo"}]))]
      (is (= {:id "me" :color 0} (:you db)))
      (is (= {"u2" {:id "u2" :color 1 :name "Bo"}} (:peers db)))
      (is (= {:id "u2" :color 1 :name "Bo" :cursor [1 2]}
             (get-in (ev/presence-update db {:id "u2" :cursor [1 2]}) [:db :peers "u2"])) "updates are merged in")
      (is (= #{"u2" "u3"} (set (keys (:peers (:db (ev/presence-update db {:id "u3" :color 2})))))))
      (is (nil? (ev/presence-update db {:id "me" :color 0 :name "x"})) "not myself")
      (is (nil? (ev/presence-update db {:id "u4" :name "Cy"})) "a part of someone not here yet: their hello brings all")
      (is (= {} (get-in (ev/presence-left db "u2") [:db :peers])))
      (is (= {} (get-in (ev/tube-disconnected db) [:db :peers])) "offline: nobody is known")
      (is (= [nil {}] ((juxt :you :peers) (:db (ev/route-changed db ""))))))))

;; who changed what, and when

(deftest element-log
  (let [e (fn [at by what] {:at at :by by :what what})
        db (:db (ev/log-all board {"a" [(e 1 "Ada" :created)]}))]
    (is (= {"a" [(e 1 "Ada" :created)]} (:log db)))
    (let [db (:db (ev/log-add db [["a" (e 2 "Bo" :moved)] ["b" (e 2 "Bo" :created)]]))]
      (is (= [(e 1 "Ada" :created) (e 2 "Bo" :moved)] (get-in db [:log "a"])))
      (is (= [(e 2 "Bo" :created)] (get-in db [:log "b"])))
      (is (= {} (get-in (ev/route-changed db "") [:db :log])) "leaving the board drops it")
      (is (= 2 (count (get-in (ev/log-add db [["a" (e 2 "Bo" :moved)]]) [:db :log "a"]))) "an entry already there: once"))
    (testing "the lines for a selection: newest first, a group's change once with a count"
      (let [lg {"a" [(e 1000 "Ada" :created) (e 9000 "Bo" :moved)] "b" [(e 5000 "Ada" :created) (e 9000 "Bo" :moved)]}]
        (is (= [{:at 9000 :by "Bo" :what :moved :n 2} {:at 5000 :by "Ada" :what :created :n 1}
                {:at 1000 :by "Ada" :what :created :n 1}]
               (ev/log-lines lg #{"a" "b"})))
        (is (= [{:at 9000 :by "Bo" :what :moved :n 1} {:at 1000 :by "Ada" :what :created :n 1}] (ev/log-lines lg #{"a"})))
        (is (= [] (ev/log-lines lg #{"nope"})))
        (is (= [{:at 6900 :by "Bo" :what :filled :n 3} {:at 1000 :by "Bo" :what :filled :n 1}]
               (ev/log-lines {"a" [(e 5000 "Bo" :filled)] "b" [(e 5003 "Bo" :filled)] "c" [(e 6900 "Bo" :filled)]
                              "d" [(e 1000 "Bo" :filled)]}
                             #{"a" "b" "c" "d"}))
            "one op per object: a group's change within 2 s is one line")
        (let [ids (map str (range 20))
              ls (ev/log-lines (zipmap ids (map #(vector (e 7000 (if (even? %) "Ada" "Bo") :moved)) (range 20))) ids)]
          (is (= [{:at 7000 :by "Ada" :what :moved :n 10} {:at 7000 :by "Bo" :what :moved :n 10}] ls)
              "two people's changes interleaved in one ms: a line each")
          (is (apply distinct? (map (juxt :at :by :what) ls)) "each line its own key"))))
    (testing "times: today just the clock, else the day too"
      (let [at (.getTime (js/Date. 2026 9 23 9 5))]
        (is (= "09:05" (ev/format-time at (.getTime (js/Date. 2026 9 23 18 0)))))
        (is (= "23 Oct 09:05" (ev/format-time at (.getTime (js/Date. 2026 9 24 8 0)))))
        (is (= "23 Oct 2026 09:05" (ev/format-time at (.getTime (js/Date. 2027 0 2 8 0)))) "another year")))
    (is (every? string? (map ev/log-label dingsbums.log/actions)) "every action has words")
    (is (= ["hid the votes" "revealed the votes"] (map ev/log-label [:hid :revealed])))))

;; tube wiring, through hammer with a fake WebSocket

(def sockets (atom []))

(defn- fake-ws [url]
  (let [ws #js {:url url :sent #js [] :readyState 0}]
    (set! (.-send ws) (fn [s] (.push (.-sent ws) s)))
    (set! (.-close ws) (fn [] (set! (.-readyState ws) 3)))
    (swap! sockets conj ws)
    ws))

(defn- push! [^js ws ev] ((.-onmessage ws) #js {:data (pr-str ev)}))

(use-fixtures :each {:before #(do (t/reset-app!) (reset! sockets []) (tubes/set-websocket! fake-ws))
                     :after #(do (t/reset-app!) (tubes/set-websocket! nil))})

(deftest tube-sync
  (mount! [:div] (js/document.createElement "div") (assoc ev/initial-db :route :checking :session "s1"))
  (dispatch-sync [:session/exists "s1" nil])
  (let [^js ws (first @sockets)
        sent #(vec (.-sent ws))]
    (is (= "ws://localhost/ws?session=s1" (.-url ws)))
    (set! (.-readyState ws) 1)
    ((.-onopen ws) #js {})
    (t/flush!)
    (is (= ["[:session/hello]"] (sent)) "hello goes out after any queued ops")
    (is (:online? @state/app-db))
    (push! ws [:session/snapshot {"a" sticky}])
    (push! ws [:evil/event 1])
    (t/flush!)
    (is (= {"a" sticky} (:objects @state/app-db)) "snapshot applied; the unknown event was dropped")
    (dispatch-sync [:pointer/down (pe 10 10)])
    (dispatch-sync [:pointer/up (pe 10 10)])
    (is (= (pr-str [:presence/update {:selection ["a"]}]) (last (sent))) "the others see what I selected")
    (dispatch-sync [:selection/delete])
    (is (= [(pr-str [:op/delete ["a"]]) (pr-str [:presence/update {:selection []}])] (take-last 2 (sent))))
    (push! ws [:presence/roster "me" [{:id "me" :color 0} {:id "u2" :color 1}]])
    (push! ws [:presence/update {:id "u2" :color 1 :name "Bo"}])
    (t/flush!)
    (is (= {"u2" {:id "u2" :color 1 :name "Bo"}} (:peers @state/app-db)) "presence comes in")
    (push! ws [:log/all {"a" [{:at 1 :by "Bo" :what :created}]}])
    (push! ws [:log/add [["a" {:at 2 :by "Bo" :what :moved}]]])
    (t/flush!)
    (is (= [:created :moved] (mapv :what (get-in @state/app-db [:log "a"]))) "and the log")
    (dispatch-sync [:history/undo])
    (is (= (pr-str [:op/upsert [sticky]]) (last (sent))))
    (push! ws [:timer/state {:duration 60000 :left 5}])
    (t/flush!)
    (is (= {:duration 60000 :left 5} (:timer @state/app-db)) "the timer comes in")
    (dispatch-sync [:timer/start 1000])
    (is (= (pr-str [:timer/update {:duration 60000 :ends 1005}]) (last (sent))) "and goes out")
    (dispatch-sync [:clock/tick 1500])
    (is (= 1005 (:timer-chimed @state/app-db)) "a chime without Web Audio does nothing")
    (t/check-errors!)))

(def timer {:duration 300000})
(def running {:duration 300000 :ends 301000})

(deftest the-timer
  (testing "one per board, five minutes to begin with; the server's state is everyone's"
    (is (= ops/default-timer (:timer ev/initial-db)))
    (is (contains? ev/remote-events :timer/state))
    (is (= running (get-in (ev/timer-received board running) [:db :timer]))))
  (testing "start, stop and reset change it here and go to the server, but not into the undo history"
    (let [fx (ev/timer-start board 1000)]
      (is (= running (get-in fx [:db :timer])))
      (is (= [[:timer/update running]] (:tube/send fx)))
      (is (= {:undo [] :redo []} (get-in fx [:db :history])))
      (is (= 1000 (get-in fx [:db :now])) "shows the start at once")
      (let [fx (ev/timer-stop (:db fx) 61000)
            paused {:duration 300000 :left 240000}]
        (is (= paused (get-in fx [:db :timer])))
        (is (= [[:timer/update paused]] (:tube/send fx)))
        (is (= {:duration 300000 :ends 340000} (get-in (ev/timer-start (:db fx) 100000) [:db :timer]))
            "on from where it stopped")
        (let [fx (ev/timer-reset (:db fx))]
          (is (= timer (get-in fx [:db :timer])))
          (is (= [[:timer/update timer]] (:tube/send fx)))
          (is (= {:undo [] :redo []} (get-in fx [:db :history])))))))
  (testing "nothing to do: nothing"
    (is (nil? (ev/timer-stop board 1000)))
    (is (nil? (ev/timer-reset board)))
    (is (nil? (ev/timer-start (assoc board :timer running) 1000)) "already running"))
  (testing "another board starts with its own"
    (let [db (:db (ev/route-changed (assoc board :timer running :timer-chimed 301000 :now 5) "s2"))]
      (is (= ops/default-timer (:timer db)))
      (is (nil? (:timer-chimed db)))
      (is (= 0 (:now db))))))

(deftest timer-time-input
  (testing "typing keeps a draft; a valid time is set, resets the timer and goes to the server"
    (let [db (:db (ev/timer-input (assoc board :timer {:duration 300000 :left 5}) "4:30"))
          _ (is (= "4:30" (:timer-draft db)))
          fx (ev/timer-set db)]
      (is (= {:duration 270000} (get-in fx [:db :timer])))
      (is (nil? (get-in fx [:db :timer-draft])))
      (is (= [[:timer/update {:duration 270000}]] (:tube/send fx)))
      (is (= {:undo [] :redo []} (get-in fx [:db :history])) "no undo step")))
  (testing "the same time on a paused timer resets it"
    (is (= timer (get-in (ev/timer-set (:db (ev/timer-input (assoc board :timer {:duration 300000 :left 5}) "5"))) [:db :timer]))))
  (testing "the time it already is: nothing to send"
    (let [fx (ev/timer-set (:db (ev/timer-input board "5:00")))]
      (is (nil? (:tube/send fx)))
      (is (nil? (get-in fx [:db :timer-draft])))))
  (testing "an invalid time is dropped with a hint"
    (let [fx (ev/timer-set (:db (ev/timer-input board "soon")))]
      (is (= timer (get-in fx [:db :timer])))
      (is (nil? (:tube/send fx)))
      (is (nil? (get-in fx [:db :timer-draft])))
      (is (string? (get-in fx [:db :message])))))
  (testing "no draft (nothing typed): nothing"
    (is (nil? (ev/timer-set board))))
  (testing "Escape drops the draft"
    (is (nil? (get-in (ev/timer-cancel (:db (ev/timer-input board "1"))) [:db :timer-draft]))))
  (testing "someone starting the timer drops my draft: the field is off while it runs"
    (is (nil? (get-in (ev/timer-received (assoc board :timer-draft "1") running) [:db :timer-draft])))
    (is (= "1" (get-in (ev/timer-received (assoc board :timer-draft "1") {:duration 300000 :left 5}) [:db :timer-draft])))))

(deftest clock-ticks
  (let [db (assoc board :now 1000 :timer running)]
    (is (nil? (ev/clock-tick (assoc board :now 1000) 5000)) "not running: nothing to redraw")
    (is (nil? (ev/clock-tick (assoc db :timer {:duration 300000 :left 5}) 5000)) "paused: nothing")
    (is (nil? (ev/clock-tick db 1500)) "the same second shown: nothing")
    (is (= {:db (assoc db :now 2000)} (ev/clock-tick db 2000)) "the next second, no chime")
    (testing "running out chimes, once"
      (let [fx (ev/clock-tick (assoc db :now 300900) 301100)]
        (is (= 301100 (get-in fx [:db :now])) "shows 0:00")
        (is (true? (:timer/chime fx)))
        (is (nil? (ev/clock-tick (:db fx) 301400)) "then it rests")
        (testing "and again for the next run"
          (let [again (assoc (:db fx) :timer {:duration 300000 :ends 700000})]
            (is (nil? (:timer/chime (ev/clock-tick again 400000))))
            (is (true? (:timer/chime (ev/clock-tick (:db (ev/clock-tick again 699500)) 700100))))))))
    (testing "a tab that ticks seldom, hidden, chimes once it sees the timer ran out"
      (is (true? (:timer/chime (ev/clock-tick (assoc db :now 250000) 330000)))))
    (testing "joining or reloading into a timer that ran out: a chime only within 2 s of the end"
      (let [joined (assoc db :now 0)]
        (is (true? (:timer/chime (ev/clock-tick joined 302500))))
        (let [fx (ev/clock-tick joined 304000)]
          (is (nil? (:timer/chime fx)))
          (is (= 304000 (get-in fx [:db :now])) "shows 0:00")
          (is (nil? (ev/clock-tick (:db fx) 304250)) "and stays quiet"))))
    (testing "back online after a run I missed, with the time of an older one: quiet too"
      (let [back (:db (ev/timer-received (assoc board :now 5000) {:duration 60000 :ends 900000}))]
        (is (nil? (:timer/chime (ev/clock-tick back 2000000))))))
    (testing "a run started elsewhere while I watch chimes at its end"
      (let [db (:db (ev/timer-received (assoc board :now 5000) {:duration 60000 :ends 900000}))
            db (:db (ev/clock-tick db 841000))]
        (is (true? (:timer/chime (ev/clock-tick db 960000))))))
    (testing "my own start coming back keeps the time"
      (is (= 1000 (get-in (ev/timer-received db running) [:db :now]))))))

(deftest sticky-reactions
  (let [db (assoc with-objs :online? true :selection #{"a"} :voter "me")
        votes #(get-in % [:db :objects "a" :votes])]
    (testing "Like or Dislike in the toolbar is my one vote on each selected sticky, for everyone"
      (let [fx (ev/selection-vote db :up)]
        (is (= {"me" :up} (votes fx)))
        (is (= [[:op/vote ["a" :up "me"]]] (:tube/send fx)))
        (is (= #{"a"} (get-in fx [:db :selection])) "it stays selected")
        (is (= [] (get-in fx [:db :history :undo])) "not undone: a vote is a vote")
        (is (= {"me" :down} (votes (ev/selection-vote (:db fx) :down))) "the other one switches it")
        (let [again (ev/selection-vote (:db fx) :up)]
          (is (nil? (votes again)) "the same again takes it back")
          (is (= [[:op/vote ["a" nil "me"]]] (:tube/send again))))))
    (testing "the others' votes stay"
      (let [theirs (assoc-in db [:objects "a" :votes] {"you" :up})]
        (is (= {"you" :up "me" :up} (votes (ev/selection-vote theirs :up))))
        (is (= {"you" :up} (votes (ev/selection-vote (:db (ev/selection-vote theirs :up)) :up))))))
    (testing "several stickies at once"
      (let [two (-> db (assoc-in [:objects "c"] (assoc sticky :id "c" :x 300)) (assoc :selection #{"a" "c"}))
            fx (ev/selection-vote two :down)]
        (is (= [{"me" :down} {"me" :down}] (map #(get-in fx [:db :objects % :votes]) ["a" "c"])))
        (is (= #{[:op/vote ["a" :down "me"]] [:op/vote ["c" :down "me"]]} (set (:tube/send fx))))
        (testing "taken back only when I voted so on all of them; else given to those without it"
          (let [half (assoc-in two [:objects "a" :votes] {"me" :down})
                fx (ev/selection-vote half :down)]
            (is (= [[:op/vote ["c" :down "me"]]] (:tube/send fx)))
            (is (= [nil nil] (map #(get-in (ev/selection-vote (:db fx) :down) [:db :objects % :votes]) ["a" "c"])))))))
    (testing "on a locked note too"
      (is (= {"me" :up} (get-in (ev/selection-vote (assoc-in db [:objects "a" :locked?] true) :up) [:db :objects "a" :votes]))))
    (testing "only stickies take them"
      (is (nil? (ev/selection-vote (assoc db :selection #{"b"}) :up)))
      (is (nil? (ev/selection-vote (assoc db :selection #{"a" "b"}) :up)) "the toolbar offers them for stickies only")
      (is (nil? (ev/selection-vote (assoc db :selection #{}) :up))))
    (testing "which of the selected I voted so"
      (is (false? (ev/voted? db :up)))
      (is (true? (ev/voted? (assoc-in db [:objects "a" :votes] {"me" :up}) :up)))
      (is (false? (ev/voted? (assoc-in db [:objects "a" :votes] {"you" :up}) :up))))
    (testing "a click on the note, where the buttons were, selects it"
      (is (= #{"a"} (get-in (ev/pointer-down (assoc db :selection #{}) (pe 90 90)) [:db :selection]))))
    (testing "the others' votes"
      (is (= {"you" :down} (get-in (ev/remote-vote db ["a" :down "you"]) [:db :objects "a" :votes]))))
    (testing "copies start without votes"
      (is (not-any? #(some % [:up :down :votes]) (objects-of (ev/paste-objects board [(assoc sticky :up 3 :down 1 :votes {"me" :up})])))))
    (is (= ["liked" "disliked" "took back a vote"] (map ev/log-label [:voted-up :voted-down :unvoted])))))

(deftest showing-the-timer
  (is (false? (:timer? ev/initial-db)) "hidden unless shown")
  (let [fx (ev/timer-toggle board)]
    (is (true? (get-in fx [:db :timer?])))
    (is (true? (:timer/store fx)) "remembered in this browser")
    (is (nil? (:tube/send fx)) "only here: nothing goes to the others")
    (is (= (:timer board) (get-in fx [:db :timer])) "the timer itself is untouched")
    (is (false? (get-in (ev/timer-toggle (:db fx)) [:db :timer?])) "and hidden again"))
  (is (nil? (ev/timer-toggle ev/initial-db)) "not on the landing page")
  (is (true? (get-in (ev/route-changed (assoc board :timer? true) "") [:db :timer?])) "survives leaving a session")
  (is (= ev/timer-storage-key "dingsbums-timer")))

;; hidden votes

(def ballot {:id "m" :kind :counter :x 0 :y 0 :w 300 :h 200 :z 1})
(defn- vote [id cx cy owner] (cond-> {:id id :kind :dot :x (- cx 12) :y (- cy 12) :w 24 :h 24 :z 2} owner (assoc :owner owner)))
(def voting (assoc board :voter "me" :objects {"m" (assoc ballot :hidden? true) "mine" (vote "mine" 50 50 "me")
                                                "theirs" (vote "theirs" 150 100 "you")
                                                "out" (vote "out" 400 100 "you")}))

(deftest a-voter-id-per-browser
  (let [fx (ev/voter-ensure board)
        v (get-in fx [:db :voter])]
    (is (ops/id? v) "a fresh one, like an object id")
    (is (= v (:voter/store fx)) "kept in this browser"))
  (is (nil? (ev/voter-ensure (assoc board :voter "me"))) "the stored one stays")
  (is (= "abc-1" (ev/voter-id "abc-1")))
  (is (nil? (ev/voter-id "not an id")) "junk in storage is no id")
  (is (nil? (ev/voter-id nil))))

(deftest dots-and-stickies-are-owned
  (let [o (first (objects-of (drag (assoc board :tool :dot :voter "me") [300 300] [300 300])))]
    (is (= "me" (:owner o)) "a placed dot is mine"))
  (is (not (contains? (first (objects-of (drag (assoc board :tool :dot) [300 300] [300 300]))) :owner))
      "no voter id: no owner, never nil")
  (is (= ["me"] (map :owner (objects-of (drag (assoc board :tool :sticky :voter "me") [300 300] [300 300]))))
      "a placed sticky is mine too")
  (is (not (contains? (first (objects-of (drag (assoc board :tool :sticky) [300 300] [300 300]))) :owner))
      "a sticky without a voter id: nobody's")
  (doseq [tool [:shape :frame :text :counter]]
    (is (not-any? :owner (objects-of (drag (assoc board :tool tool :voter "me") [300 300] [400 400]))) tool))
  (let [copied [(vote "d" 50 50 "you") (assoc sticky :owner "you") (vote "e" 80 80 nil)
                (assoc shape :owner "you") (dissoc (assoc sticky :id "s2" :x 150) :owner)]
        news (vals (get-in (ev/paste-objects (assoc board :voter "me") copied) [:db :objects]))]
    (is (= {:dot ["me" "me"] :sticky ["me" "me"] :shape [nil]} (update-vals (group-by :kind news) #(mapv :owner %)))
        "pasted dots and stickies become mine, nothing else")
    (is (every? ops/valid-object? news)))
  (is (not-any? :owner (vals (get-in (ev/paste-objects board [(vote "d" 50 50 "you") (assoc sticky :owner "you")])
                                     [:db :objects])))
      "pasted without a voter id: nobody's"))

(deftest marking-what-i-placed
  (is (true? (:mine? ev/initial-db)) "on unless turned off")
  (let [fx (ev/mine-toggle board)]
    (is (false? (get-in fx [:db :mine?])))
    (is (false? (:mine/store fx)) "remembered in this browser")
    (is (nil? (:tube/send fx)) "only here: nothing goes to the others")
    (is (= (:history board) (get-in fx [:db :history])) "and no undo step")
    (let [fx (ev/mine-toggle (:db fx))]
      (is (true? (get-in fx [:db :mine?])) "and on again")
      (is (true? (:mine/store fx)))))
  (is (nil? (ev/mine-toggle ev/initial-db)) "not on the landing page")
  (is (false? (get-in (ev/route-changed (assoc board :mine? false) "") [:db :mine?])) "survives leaving a session")
  (is (= ev/mine-storage-key "dingsbums-mine"))
  (is (true? (ev/mine-on? nil)) "nothing stored: on")
  (is (false? (ev/mine-on? "0")) "turned off")
  (is (true? (ev/mine-on? "junk"))))

(deftest hiding-and-revealing-boxes
  (let [db (assoc board :objects {"m" ballot "a" sticky} :selection #{"m" "a"})
        fx (ev/selection-hide db true)]
    (is (= [[:op/upsert [(assoc ballot :hidden? true)]]] (:tube/send fx)) "sent to everyone")
    (is (= 1 (count (get-in fx [:db :history :undo]))) "one undo step")
    (is (= ballot (get-in (ev/history-undo (:db fx)) [:db :objects "m"])) "undone")
    (is (= [[:op/upsert [ballot]]] (:tube/send (ev/selection-hide (:db fx) false))) "revealed")
    (is (nil? (:tube/send (ev/selection-hide (assoc-in db [:objects "m" :locked?] true) true))) "locked boxes stay")))

(deftest the-others-hidden-dots-are-out-of-reach
  (let [db (:db (ev/pointer-down voting (pe 150 100)))]
    (is (= [#{} :band] [(:selection db) (get-in db [:drag :type])])
        "a click on their dot meets empty board: the box is hit only near its outline"))
  (is (= #{"mine"} (get-in (ev/pointer-down voting (pe 50 50)) [:db :selection])) "mine I can take")
  (is (= #{"mine"} (get-in (drag voting [-10 -10] [250 150]) [:db :selection])) "a band takes mine only")
  (is (= #{"mine" "theirs" "out"} (get-in (drag (assoc-in voting [:objects "m" :hidden?] false) [-10 -10] [500 150]) [:db :selection]))
      "revealed: all")
  (is (= #{"theirs"} (get-in (drag (assoc voting :voter "you") [-10 -10] [250 150]) [:db :selection])) "they see theirs")
  (is (= #{"mine"} (get-in (drag (assoc-in voting [:objects "theirs" :group] "g") [-10 -10] [250 150]) [:db :selection]))
      "not even through a group")
  (testing "a box hidden meanwhile drops their dots from my selection"
    (let [db (assoc-in voting [:objects "m" :hidden?] false)
          db (assoc db :selection #{"theirs" "out"})]
      (is (= #{"out"} (get-in (ev/remote-upsert db [(assoc ballot :hidden? true)]) [:db :selection])))
      (is (= #{} (get-in (ev/remote-patch (assoc voting :selection #{"out"}) [{:id "out" :x 50 :y 50}]) [:db :selection]))
          "or one moved into a hidden box")
      (is (= #{"m"} (get-in (ev/selection-hide (assoc db :selection #{"m" "theirs"}) true) [:db :selection])) "or hidden by me")
      (is (= #{} (get-in (ev/selection-nudge (assoc voting :selection #{"out"}) -250 0 false) [:db :selection]))
          "or nudged in by me")
      (is (= #{} (get-in (drag (assoc voting :selection #{"out"}) [400 100] [150 100]) [:db :selection]))
          "or dragged in by me"))))
