(ns dingsbums.geom-test
  (:require [dingsbums.test-env]
            [cljs.test :refer [deftest is testing]]
            [dingsbums.geom :as g]))

(def cam {:x 100 :y 50 :zoom 2})

(deftest camera-transforms
  (is (= [100 50] (g/screen->world cam [0 0])))
  (is (= [150 100] (g/screen->world cam [100 100])))
  (is (= [100 100] (g/world->screen cam [150 100])))
  (testing "zoom keeps the world point under the cursor"
    (let [c (g/zoom-at cam 2 [100 100])]
      (is (= 4 (:zoom c)))
      (is (= [150 100] (g/screen->world c [100 100])))))
  (is (= 4 (:zoom (g/zoom-at cam 10 [0 0]))) "clamped to 4")
  (is (= 0.1 (:zoom (g/zoom-at cam 0.001 [0 0]))) "clamped to 0.1")
  (is (= {:x 90 :y 50 :zoom 2} (g/pan cam 20 0)) "dragging right by 20px moves the camera 10 world units left"))

(def objs {"f" {:id "f" :kind :frame :x 0 :y 0 :w 500 :h 500 :z 9}
           "r" {:id "r" :kind :shape :shape :rect :x 10 :y 10 :w 100 :h 100 :z 1 :fill "#e57373"}
           "c" {:id "c" :kind :shape :shape :circle :x 200 :y 10 :w 100 :h 100 :z 2 :fill "#e57373"}
           "s" {:id "s" :kind :sticky :x 50 :y 50 :w 100 :h 100 :z 3}
           "rc" {:id "rc" :kind :connection :from "r" :to "c" :z 4}})

(deftest draw-order-frames-then-connections-then-the-rest
  (is (= ["f" "rc" "r" "c" "s"] (map :id (g/draw-order objs)))))

(deftest hit-testing
  (is (= "s" (:id (g/hit objs [60 60] 3))) "topmost wins")
  (is (= "r" (:id (g/hit objs [20 20] 3))))
  (is (= "c" (:id (g/hit objs [250 60] 3))) "inside the circle")
  (is (nil? (g/hit objs [205 15] 3)) "circle's bbox corner misses it, and the frame is hit only at its edge")
  (is (= "f" (:id (g/hit objs [2 300] 3))) "the frame's edge")
  (is (= "rc" (:id (g/hit objs [170 61] 3))) "near the connection line")
  (is (nil? (g/hit objs [170 70] 3)) "too far from the line")
  (is (nil? (g/hit objs [600 600] 3))))

(defn- hit-id [o p] (:id (g/hit {(:id o) o} p 3)))

(deftest see-through-objects-are-hit-near-their-outline
  (testing "frames, measuring boxes and unfilled rects: the border, either side"
    (doseq [o [{:kind :frame} {:kind :counter} {:kind :scale-x} {:kind :scale-xy} {:kind :shape :shape :rect}]
            :let [o (merge {:id "o" :x 0 :y 0 :w 200 :h 100 :z 1} o)]]
      (is (= "o" (hit-id o [2 50])) (:kind o))
      (is (= "o" (hit-id o [-2 50])) "just outside")
      (is (= "o" (hit-id o [100 98])) "the bottom")
      (is (= "o" (hit-id o [201 101])) "a corner")
      (is (nil? (hit-id o [100 50])) "the inside is see-through")
      (is (nil? (hit-id o [100 -5])) "beyond the tolerance")))
  (let [rect {:id "r" :kind :shape :shape :rect :x 0 :y 0 :w 200 :h 100 :z 1}]
    (is (= "r" (hit-id (assoc rect :fill "#000000") [100 50])) "a filled shape is hit inside")
    (is (= "s" (:id (g/hit {"r" (assoc rect :z 2) "s" {:id "s" :kind :sticky :x 50 :y 25 :w 100 :h 50 :z 1}}
                           [100 50] 3)))
        "a press inside an unfilled shape reaches what is below"))
  (is (nil? (hit-id {:id "b" :kind :counter :x 0 :y 0 :w 200 :h 100 :z 1 :fill "#000000"} [100 50]))
      "a filled box is still grabbed by its outline")
  (testing "an unfilled circle: near its outline"
    (let [o {:id "c" :kind :shape :shape :circle :x 0 :y 0 :w 400 :h 60 :z 1}
          ;; the outline point at 60° from the center, and its outward normal
          t (/ js/Math.PI 3)
          [qx qy] [(+ 200 (* 200 (js/Math.cos t))) (+ 30 (* 30 (js/Math.sin t)))]
          nx (/ (js/Math.cos t) 200) ny (/ (js/Math.sin t) 30)
          n (js/Math.hypot nx ny)
          at (fn [d] [(+ qx (* d (/ nx n))) (+ qy (* d (/ ny n)))])]
      (is (= "c" (hit-id o [200 1])) "the top")
      (is (= "c" (hit-id o [-2 30])) "just outside the left end")
      (is (= "c" (hit-id o (at 0))) "an oblique point")
      (is (= "c" (hit-id o (at 2.5))))
      (is (= "c" (hit-id o (at -2.5))))
      (is (nil? (hit-id o (at 6))) "twice the tolerance out")
      (is (nil? (hit-id o (at -6))) "twice the tolerance in")
      (is (nil? (hit-id o [200 30])) "the center")
      (is (nil? (hit-id o [395 55])) "the bbox corner")
      (is (= "c" (hit-id (assoc o :fill "#000000") [200 30])) "filled: hit inside")))
  (testing "an unfilled star or arrow: near its edges"
    (let [star {:id "s" :kind :shape :shape :star :x 0 :y 0 :w 100 :h 100 :z 1}
          inner (nth (g/shape-points star) 1)
          arrow {:id "a" :kind :shape :shape :arrow :x 0 :y 0 :w 100 :h 100 :z 1}]
      (is (= "s" (hit-id star [50 1])) "the top point")
      (is (= "s" (hit-id star inner)) "an inner corner")
      (is (nil? (hit-id star [50 50])) "the center")
      (is (nil? (hit-id star [5 5])) "inside its bbox, outside the star")
      (is (= "s" (hit-id (assoc star :fill "#000000") [50 50])) "filled: as before")
      (is (= "a" (hit-id arrow [99 50])) "the tip")
      (is (= "a" (hit-id arrow [30 31])) "the shaft's edge")
      (is (= "a" (hit-id arrow [1 50])) "the tail: the edge closing the polygon")
      (is (nil? (hit-id arrow [30 50])) "inside the shaft")
      (is (nil? (hit-id arrow [90 10])) "inside its bbox, outside the arrow"))))

(deftest backdrop-is-the-filled-object-under-a-text
  (let [sticky {:id "s" :kind :sticky :x 0 :y 0 :w 200 :h 200 :z 1}
        hollow {:id "h" :kind :shape :shape :rect :x 0 :y 0 :w 200 :h 200 :z 2}
        circle {:id "c" :kind :shape :shape :circle :x 0 :y 0 :w 200 :h 200 :z 3 :fill "#000000"}
        text {:id "t" :kind :text :x 0 :y 0 :w 40 :h 40 :z 5}
        os (fn [& xs] (into {} (map (juxt :id identity)) xs))]
    (is (= "s" (:id (g/backdrop (os sticky text) text))))
    (is (= "s" (:id (g/backdrop (os sticky hollow text) text))) "an unfilled shape is see-through")
    (is (= "s" (:id (g/backdrop (os sticky circle text) text))) "center in the circle's bbox corner misses it")
    (is (= "c" (:id (g/backdrop (os sticky circle (assoc text :x 80 :y 80)) (assoc text :x 80 :y 80)))))
    (is (nil? (g/backdrop (os (assoc sticky :z 9) text) text)) "drawn above the text")
    (is (nil? (g/backdrop (os sticky (assoc text :x 500)) (assoc text :x 500))) "off the sticky")
    (is (nil? (g/backdrop (os {:id "f" :kind :frame :x 0 :y 0 :w 300 :h 300 :z 0} text) text)) "frames are unfilled")
    (let [box {:id "b" :kind :counter :x 0 :y 0 :w 300 :h 300 :z 0}]
      (is (nil? (g/backdrop (os box text) text)) "an unfilled box is see-through")
      (is (= "b" (:id (g/backdrop (os (assoc box :fill "#000000") text) text))) "a filled box is behind it"))))

(deftest handles-and-resize
  (let [o {:x 0 :y 0 :w 100 :h 50}]
    (is (= :se (g/handle-at o [102 49] 4)))
    (is (= :nw (g/handle-at o [-3 2] 4)))
    (is (nil? (g/handle-at o [50 25] 4)))
    (is (= {:x 0 :y 0 :w 150 :h 80} (g/resize o :se [150 80])))
    (is (= {:x -10 :y -10 :w 110 :h 60} (g/resize o :nw [-10 -10])))
    (is (= {:x 0 :y 0 :w 20 :h 20} (g/resize o :se [-50 -50])) "min 20×20, opposite corner fixed")
    (is (= {:x 80 :y 30 :w 20 :h 20} (g/resize o :nw [500 500]))))
  (testing "only images have handles on their edges"
    (is (= #{:nw :ne :sw :se} (set (keys (g/handles {:kind :sticky :x 0 :y 0 :w 100 :h 50})))))
    (is (= #{:nw :ne :sw :se :n :e :s :w} (set (keys (g/handles {:kind :image :x 0 :y 0 :w 100 :h 50})))))
    (is (= [100 25] (:e (g/handles {:kind :image :x 0 :y 0 :w 100 :h 50}))))
    (is (= :e (g/handle-at {:kind :image :x 0 :y 0 :w 100 :h 50} [101 26] 4)))
    (is (nil? (g/handle-at {:kind :sticky :x 0 :y 0 :w 100 :h 50} [101 26] 4)) "not on a sticky"))
  (let [img {:kind :image :x 0 :y 0 :w 100 :h 50}]
    (testing "an image's corners keep its aspect ratio, the opposite corner fixed"
      (is (= {:kind :image :x 0 :y 0 :w 200 :h 100} (g/resize img :se [200 60])) "the larger change wins")
      (is (= {:kind :image :x 0 :y 0 :w 300 :h 150} (g/resize img :se [120 150])))
      (is (= {:kind :image :x -100 :y -50 :w 200 :h 100} (g/resize img :nw [-100 -10])))
      (is (= {:kind :image :x 0 :y -50 :w 200 :h 100} (g/resize img :ne [200 0])))
      (is (= {:kind :image :x 50 :y 0 :w 50 :h 25} (g/resize img :sw [50 10])) "smaller")
      (is (= {:kind :image :x 0 :y 0 :w 40 :h 20} (g/resize img :se [-50 -50])) "no side below 20"))
    (testing "its edges stretch one side, the opposite edge fixed"
      (is (= {:kind :image :x 0 :y 0 :w 180 :h 50} (g/resize img :e [180 999])))
      (is (= {:kind :image :x -30 :y 0 :w 130 :h 50} (g/resize img :w [-30 999])))
      (is (= {:kind :image :x 0 :y 0 :w 100 :h 90} (g/resize img :s [999 90])))
      (is (= {:kind :image :x 0 :y 10 :w 100 :h 40} (g/resize img :n [999 10])))
      (is (= {:kind :image :x 0 :y 30 :w 100 :h 20} (g/resize img :n [999 45])) "min 20"))))

(deftest rects
  (is (= {:x 10 :y 5 :w 20 :h 15} (g/rect-from-points [30 20] [10 5])))
  (is (= {:x 0 :y 0 :w 300 :h 110} (g/bounds [{:x 0 :y 0 :w 10 :h 10} {:x 200 :y 10 :w 100 :h 100}])))
  (is (nil? (g/bounds [])))
  (is (= #{"r" "s"} (set (g/ids-in-rect objs {:x 0 :y 0 :w 160 :h 160}))))
  (is (= {:x 60 :y 60 :w 190 :h 0} (g/obj-rect objs (objs "rc"))) "a connection's rect spans its endpoints")
  (is (= [100 50] (g/border-point {:x 100 :y 0 :w 100 :h 100} [0 50])) "where a line from the left enters"))

(deftest shapes
  (is (= 10 (count (g/shape-points {:shape :star :x 0 :y 0 :w 100 :h 100}))))
  (is (= [200 50] (nth (g/shape-points {:shape :arrow :x 100 :y 0 :w 100 :h 100}) 3)) "arrow tip"))

(def measure (fn [s size] (* (count s) size 0.5)))

(deftest text-fitting
  (is (= {:size 40 :lines ["hello" "world"]} (g/fit-text measure "hello world" 116 116)))
  (is (= ["ab c"] (:lines (g/fit-text measure "ab c" 1000 30))) "height-bound: one line")
  (is (= 6 (:size (g/fit-text measure (apply str (repeat 500 "x ")) 40 40))) "never below 6")
  (is (= {:size 40 :lines ["hello" "world"]} (g/fit-text measure "hello world" 140 140 20)) "wider padding")
  (is (= [20 8] [(g/text-padding :sticky) (g/text-padding :text)]) "stickies get more room")
  (is (= {:size 40 :lines ["Ideas"]} (g/fit-text measure "Ideas" 116 116)) "shrinks rather than break a word")
  (is (< 1 (count (:lines (g/fit-text measure (apply str (repeat 100 "x")) 116 116)))) "breaks a word too long for any size")
  (is (= ["a" "" "b"] (g/wrap measure "a\n\nb" 10 1000)) "newlines kept")
  (is (= ["abcdef" "ghij"] (g/wrap measure "abcdefghij" 10 30)) "long words break by character"))

(deftest measuring-boxes-hold-their-dots
  (let [box {:id "m" :kind :scale-xy :x 0 :y 0 :w 100 :h 200 :z 5}
        dot (fn [id cx cy] {:id id :kind :dot :x (- cx 10) :y (- cy 10) :w 20 :h 20 :z 1})
        os {"m" box "d1" (dot "d1" 20 150) "d2" (dot "d2" 80 50) "out" (dot "out" 110 50)
            "s" {:id "s" :kind :sticky :x 10 :y 10 :w 20 :h 20 :z 2}}]
    (is (= #{"d1" "d2"} (set (map :id (g/dots-in os box)))) "only dots, by their center")
    (is (= [0.5 0.5] (g/average box (g/dots-in os box))) "x from the left, y from the bottom")
    (is (= [0.2 0.25] (g/average box [(os "d1")])))
    (is (nil? (g/average box [])))
    (is (= [[] ["e"]] (map (fn [b] (map :id (g/dots-in {"e" (dot "e" 100 200)} b)))
                               [{:id "m" :x 0 :y 0 :w 100 :h 200} {:id "m2" :x 100 :y 200 :w 50 :h 50}]))
        "a dot on the corner two boxes share counts in one only")
    (is (= ["m" "d1"] (map :id (g/draw-order (select-keys os ["m" "d1"])))) "boxes draw below the dots, like frames")
    (is (= "d1" (:id (g/hit os [20 150] 3))))
    (is (nil? (g/hit os [11 141] 3)) "a dot is round: its bbox corner misses it")
    (is (= "m" (:id (g/hit os [1 141] 3))) "the box is hit near its edge")))

(deftest sticky-reaction-badges
  (let [s {:id "s" :kind :sticky :x 0 :y 0 :w 200 :h 200}]
    (testing "none until someone likes or dislikes it: the text has the whole note"
      (is (= {} (g/vote-badges s)))
      (is (= {} (g/vote-badges (assoc s :up 0 :down 0))))
      (is (= {:x 0 :y 0 :w 200 :h 200} (g/text-rect s))))
    (testing "a badge per reaction it has, in the bottom right corner, likes left of dislikes"
      (is (= [:up] (keys (g/vote-badges (assoc s :up 2)))))
      (is (= [:down] (keys (g/vote-badges (assoc s :down 1)))))
      (is (= #{:up :down} (set (keys (g/vote-badges (assoc s :votes {"v1" :up "v2" :down}))))) "one per voter")
      (is (= (g/vote-badges (assoc s :up 2)) (g/vote-badges (assoc s :votes {"v1" :up "v2" :up}))) "counted alike")
      (let [v (assoc s :up 2 :down 1)
            {:keys [up down]} (g/vote-badges v)]
        (is (< (+ (:x up) (:w up)) (:x down)))
        (is (= (:y up) (:y down)))
        (is (g/contains-rect? v up))
        (is (g/contains-rect? v down))
        (testing "the text keeps clear of them"
          (is (<= (+ (:y (g/text-rect v)) (:h (g/text-rect v))) (:y up))))))
    (testing "they scale with the note and fit a narrow one"
      (let [n (assoc s :w 40 :h 300 :up 12 :down 3)
            {:keys [up down]} (g/vote-badges n)]
        (is (g/contains-rect? n up))
        (is (g/contains-rect? n down))
        (is (< (:h up) (:h (:up (g/vote-badges (assoc s :up 12))))))))
    (is (= {:x 0 :y 0 :w 200 :h 50} (g/text-rect {:kind :text :x 0 :y 0 :w 200 :h 50 :up 3})) "only stickies have them")))

(deftest hidden-boxes-hide-the-others-dots
  (let [box {:id "m" :kind :counter :x 0 :y 0 :w 100 :h 100 :z 1 :hidden? true}
        dot (fn [id cx cy owner] (cond-> {:id id :kind :dot :x (- cx 10) :y (- cy 10) :w 20 :h 20 :z 2}
                                   owner (assoc :owner owner)))
        os {"m" box "mine" (dot "mine" 20 20 "me") "theirs" (dot "theirs" 50 50 "you")
            "nobody" (dot "nobody" 80 80 nil) "edge" (dot "edge" 100 50 "you") "out" (dot "out" 150 50 "you")
            "line" {:id "line" :kind :connection :from "out" :to "theirs" :z 3}}
        ids (fn [os] (set (keys os)))]
    (is (= #{"m" "mine" "edge" "out"} (ids (g/visible-objects os "me")))
        "the others' and nobody's dots in it go, and connections to them; its right edge is outside (dots-in)")
    (is (= #{"m" "theirs" "edge" "out" "line"} (ids (g/visible-objects os "you"))))
    (is (= #{"m" "edge" "out"} (ids (g/visible-objects os nil))) "no voter id: no dot is mine, ownerless ones neither")
    (let [shown (assoc-in os ["m" :hidden?] false)]
      (is (identical? shown (g/visible-objects shown "me")) "shown: everything, the same map"))
    (is (= #{"theirs" "nobody" "line"} (g/hidden-ids os "me")))
    (is (nil? (g/hit (g/visible-objects os "me") [50 50] 3)) "a hidden dot is not hit; the box only near its outline")
    (is (= ["mine"] (filter #{"mine" "theirs" "nobody"} (g/ids-in-rect (g/visible-objects os "me") {:x 0 :y 0 :w 99 :h 99})))
        "nor band selected")))
