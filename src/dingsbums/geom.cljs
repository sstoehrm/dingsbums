(ns dingsbums.geom
  "Pure geometry in world coordinates: camera transforms, hit-testing, handles,
  resize, rectangles, shapes and text fitting. A camera is {:x :y :zoom}:
  screen = (world - cam) * zoom."
  (:require [clojure.string :as str]
            [dingsbums.ops :as ops]))

(def min-size 20)
(def min-zoom 0.1)
(def max-zoom 4)
(def handle-px 8)
(def padding 8)

(defn text-padding
  "Space between an object's edge and its text: more on a sticky note."
  [kind]
  (if (= :sticky kind) 20 padding))
(def line-height 1.2)

(defn- abs* [n] (js/Math.abs n))
(defn- sq [n] (* n n))

;; camera

(defn screen->world [{:keys [x y zoom]} [sx sy]] [(+ x (/ sx zoom)) (+ y (/ sy zoom))])

(defn world->screen [{:keys [x y zoom]} [wx wy]] [(* (- wx x) zoom) (* (- wy y) zoom)])

(defn zoom-at
  "cam zoomed by factor around screen point [sx sy], zoom clamped to 0.1–4."
  [cam factor [sx sy]]
  (let [z (-> (* (:zoom cam) factor) (max min-zoom) (min max-zoom))
        [wx wy] (screen->world cam [sx sy])]
    {:x (- wx (/ sx z)) :y (- wy (/ sy z)) :zoom z}))

(defn pan
  "cam after the content was dragged by [dsx dsy] screen pixels."
  [cam dsx dsy]
  (-> cam (update :x - (/ dsx (:zoom cam))) (update :y - (/ dsy (:zoom cam)))))

;; rectangles

(defn rect-from-points [[x1 y1] [x2 y2]]
  {:x (min x1 x2) :y (min y1 y2) :w (abs* (- x2 x1)) :h (abs* (- y2 y1))})

(defn center [{:keys [x y w h]}] [(+ x (/ w 2)) (+ y (/ h 2))])

(defn inside? [{:keys [x y w h]} [px py]] (and (<= x px (+ x w)) (<= y py (+ y h))))

(defn contains-rect? [outer {:keys [x y w h]}]
  (and (inside? outer [x y]) (inside? outer [(+ x w) (+ y h)])))

(defn bounds
  "The smallest rect around rects, or nil for none."
  [rects]
  (when (seq rects)
    (let [x1 (apply min (map :x rects)) y1 (apply min (map :y rects))
          x2 (apply max (map #(+ (:x %) (:w %)) rects)) y2 (apply max (map #(+ (:y %) (:h %)) rects))]
      {:x x1 :y y1 :w (- x2 x1) :h (- y2 y1)})))

;; objects

(defn endpoints
  "[[ax ay] [bx by]]: centers of a connection's ends, nil when one is missing."
  [objects {:keys [from to]}]
  (let [a (get objects from) b (get objects to)]
    (when (and a b) [(center a) (center b)])))

(defn obj-rect
  "o's rect; a connection's spans its endpoints."
  [objects o]
  (if (= :connection (:kind o))
    (when-let [[a b] (endpoints objects o)] (rect-from-points a b))
    (select-keys o [:x :y :w :h])))

(defn border-point
  "Where the line from point [fx fy] to the rect's center crosses its border."
  [{:keys [w h] :as r} [fx fy]]
  (let [[cx cy] (center r)
        dx (- fx cx) dy (- fy cy)
        tx (if (zero? dx) js/Infinity (/ (/ w 2) (abs* dx)))
        ty (if (zero? dy) js/Infinity (/ (/ h 2) (abs* dy)))
        t (min 1 tx ty)]
    [(+ cx (* dx t)) (+ cy (* dy t))]))

(def box-kinds
  "Boxes that measure the dots in them: a counter counts them, a scale
  averages their position on one axis (x) or two (x, y)."
  #{:counter :scale-x :scale-xy})

(defn layer [{:keys [kind]}] (cond (or (= :frame kind) (box-kinds kind)) 0 (= :connection kind) 1 :else 2))

(defn draw-order
  "Objects bottom to top: frames and measuring boxes, then connections, then
  everything else; :z within (none counts as 0)."
  [objects]
  (sort-by (juxt layer #(:z % 0)) (vals objects)))

(defn- vote-size "The height of a sticky's reaction badges." [{:keys [w h]}] (* 0.13 (min w h)))
(defn- vote-gap [o] (* 0.4 (vote-size o)))

(defn- badge-width
  "A badge's width for count n at height s: the thumb, then the digits (0.62 s
  monospace, about 0.6 of that across each)."
  [s n]
  (* s (+ 1.25 (* 0.62 0.6 (count (str n))))))

(defn vote-badges
  "{dir rect}: a sticky's likes (:up) and dislikes (:down) badges, side by side
  in its bottom right corner in proportion to it, only for those it has. Kept
  inside a narrow note by shrinking them."
  [{:keys [x y w h] :as o}]
  (let [dirs (filter #(pos? (ops/tally o %)) [:up :down])]
    (if (empty? dirs)
      {}
      (let [s0 (vote-size o)
            room (- w (* 0.4 s0 (inc (count dirs))))
            need (reduce + (map #(badge-width s0 (ops/tally o %)) dirs))
            s (if (> need room) (* s0 (/ room need)) s0)
            gap (* 0.4 s0)
            by (- (+ y h) gap s)]
        (loop [[d & more] (reverse dirs) right (- (+ x w) gap) acc {}]
          (if-not d
            acc
            (let [bw (badge-width s (ops/tally o d))]
              (recur more (- right bw gap) (assoc acc d {:x (- right bw) :y by :w bw :h s})))))))))

(defn text-rect
  "The part of o its text goes in: a sticky with likes or dislikes ends above
  their badges."
  [{:keys [kind] :as o}]
  (cond-> (select-keys o [:x :y :w :h])
    (and (= :sticky kind) (seq (vote-badges o))) (update :h - (vote-size o) (vote-gap o))))

;; shapes

(defn shape-points
  "Polygon corners of a :star or :arrow filling the object's rect."
  [{:keys [x y w h shape]}]
  (case shape
    :star (let [[cx cy] (center {:x x :y y :w w :h h})]
            (vec (for [i (range 10)]
                   (let [r (if (even? i) 1 0.4)
                         a (- (* i (/ js/Math.PI 5)) (/ js/Math.PI 2))]
                     [(+ cx (* r (/ w 2) (js/Math.cos a))) (+ cy (* r (/ h 2) (js/Math.sin a)))]))))
    :arrow [[x (+ y (* 0.3 h))] [(+ x (* 0.6 w)) (+ y (* 0.3 h))] [(+ x (* 0.6 w)) y]
            [(+ x w) (+ y (/ h 2))]
            [(+ x (* 0.6 w)) (+ y h)] [(+ x (* 0.6 w)) (+ y (* 0.7 h))] [x (+ y (* 0.7 h))]]
    nil))

(defn- seg-dist
  "Distance from p to the segment a–b."
  [[px py] [ax ay] [bx by]]
  (let [dx (- bx ax) dy (- by ay)
        len2 (+ (sq dx) (sq dy))
        t (if (zero? len2) 0 (-> (/ (+ (* (- px ax) dx) (* (- py ay) dy)) len2) (max 0) (min 1)))]
    (js/Math.sqrt (+ (sq (- px (+ ax (* t dx)))) (sq (- py (+ ay (* t dy))))))))

(defn- see-through?
  "Frames, measuring boxes and shapes without a fill: the board shows through them."
  [{:keys [kind fill]}]
  (or (= :frame kind) (box-kinds kind) (and (= :shape kind) (nil? fill))))

(defn- ellipse-dist
  "Roughly how far p is from the outline of the ellipse filling o's rect:
  exact on it, close enough near it."
  [o [px py]]
  (let [[cx cy] (center o)
        a (/ (:w o) 2) b (/ (:h o) 2)
        dx (- px cx) dy (- py cy)
        f (+ (sq (/ dx a)) (sq (/ dy b)) -1)
        g (* 2 (js/Math.hypot (/ dx (sq a)) (/ dy (sq b))))]
    (if (zero? g) js/Infinity (/ (abs* f) g))))

(defn- outline-dist
  "How far p is from o's outline: its ellipse, star or arrow, else its rect."
  [{:keys [x y w h shape] :as o} p]
  (if (= :circle shape)
    (ellipse-dist o p)
    (let [pts (or (shape-points o) [[x y] [(+ x w) y] [(+ x w) (+ y h)] [x (+ y h)]])]
      (apply min (map #(seg-dist p %1 %2) pts (rest (cycle pts)))))))

(defn- hit? [objects o [px py :as p] tol]
  (cond
    (= :connection (:kind o))
    (when-let [[a b] (endpoints objects o)] (<= (seg-dist p a b) tol))

    (see-through? o) (<= (outline-dist o p) tol)

    (or (= :dot (:kind o)) (and (= :shape (:kind o)) (= :circle (:shape o))))
    (let [[cx cy] (center o)]
      (<= (+ (sq (/ (- px cx) (/ (:w o) 2))) (sq (/ (- py cy) (/ (:h o) 2)))) 1))

    :else (inside? o p)))

(defn hit
  "The topmost object at world point p, or nil. Connections, frames, measuring
  boxes and unfilled shapes count only within tol (world units) of their line."
  [objects p tol]
  (->> (draw-order objects) reverse (filter #(hit? objects % p tol)) first))

(defn- filled? [o] (or (= :sticky (:kind o)) (and (or (= :shape (:kind o)) (box-kinds (:kind o))) (:fill o))))

(defn backdrop
  "The topmost sticky, filled shape or filled measuring box drawn below o at
  its center, or nil: what o's text is read against. Images count as
  see-through. A box is grabbed by its outline, but its fill is all of it."
  [objects o]
  (let [p (center o)]
    (->> (draw-order objects)
         (take-while #(not= (:id o) (:id %)))
         reverse
         (filter #(and (filled? %) (if (box-kinds (:kind %)) (inside? % p) (hit? objects % p 0))))
         first)))

(defn ids-in-rect
  "Ids of the objects lying fully inside rect."
  [objects rect]
  (keep (fn [[id o]] (when-let [r (obj-rect objects o)] (when (contains-rect? rect r) id))) objects))

;; measuring boxes

(defn dots-in
  "The dots whose center lies in box; its right and bottom edge belong to the
  next box, so touching boxes never both count a dot."
  [objects {:keys [x y w h]}]
  (filter #(and (= :dot (:kind %))
                (let [[cx cy] (center %)] (and (<= x cx) (< cx (+ x w)) (<= y cy) (< cy (+ y h)))))
          (vals objects)))

(defn hidden-ids
  "Ids of what the viewer with voter id me doesn't see: the dots in a hidden box
  (by dots-in) that aren't theirs, and the connections to them. Without a
  voter id no dot is mine; a dot without :owner is nobody's."
  [objects me]
  (let [dots (into #{} (comp (filter #(and (box-kinds (:kind %)) (:hidden? %)))
                             (mapcat #(dots-in objects %))
                             (remove #(and me (= me (:owner %))))
                             (map :id))
                   (vals objects))]
    (into dots (keep (fn [[id o]] (when (or (dots (:from o)) (dots (:to o))) id))) (when (seq dots) objects))))

(defn visible-objects
  "objects as the viewer with voter id me sees them: without hidden-ids. What
  is drawn, hit and band selected; the same map when nothing is hidden."
  [objects me]
  (let [ids (hidden-ids objects me)]
    (if (empty? ids) objects (apply dissoc objects ids))))

(defn average
  "[x y]: the mean position of dots in box, each 0–1 from its left and its
  bottom edge; nil for no dots."
  [{:keys [x y w h]} dots]
  (when (seq dots)
    (let [n (count dots)
          mean (fn [f] (/ (reduce + (map f dots)) n))]
      [(mean #(/ (- (first (center %)) x) w))
       (mean #(- 1 (/ (- (second (center %)) y) h)))])))

;; handles

(def corners #{:nw :ne :sw :se})

(defn handles
  "The resize handles of o, {k [x y]}: its corners, and on an image the middle
  of each edge too (a corner keeps its aspect ratio, an edge stretches it)."
  [{:keys [x y w h kind]}]
  (cond-> {:nw [x y] :ne [(+ x w) y] :sw [x (+ y h)] :se [(+ x w) (+ y h)]}
    (= :image kind) (assoc :n [(+ x (/ w 2)) y] :e [(+ x w) (+ y (/ h 2))]
                           :s [(+ x (/ w 2)) (+ y h)] :w [x (+ y (/ h 2))])))

(defn handle-at
  "The handle of o within tol of p, or nil; corners first."
  [o [px py] tol]
  (some (fn [[k [hx hy]]] (when (and (<= (abs* (- px hx)) tol) (<= (abs* (- py hy)) tol)) k))
        (sort-by (comp not corners key) (handles o))))

(defn- keep-aspect
  "r (o resized freely by corner k) scaled to o's aspect ratio by the larger
  of its two changes, no side below min-size, the opposite corner fixed."
  [o k r]
  (let [{:keys [x y w h]} o
        s (max (/ (:w r) w) (/ (:h r) h) (/ min-size (min w h)))
        w' (* w s) h' (* h s)]
    (assoc o :x (if (#{:nw :sw} k) (- (+ x w) w') x) :y (if (#{:nw :ne} k) (- (+ y h) h') y) :w w' :h h')))

(defn resize
  "o with handle k dragged to [px py], min 20×20: a corner moves two edges, the
  opposite corner stays, and an image keeps its aspect ratio; an edge handle
  moves that edge only."
  [o k [px py]]
  (let [{:keys [x y w h]} o
        x2 (+ x w) y2 (+ y h)
        left #(min px (- x2 min-size)) top #(min py (- y2 min-size))
        right #(max px (+ x min-size)) bottom #(max py (+ y min-size))
        [nx1 ny1 nx2 ny2] (case k
                            :nw [(left) (top) x2 y2]
                            :ne [x (top) (right) y2]
                            :sw [(left) y x2 (bottom)]
                            :se [x y (right) (bottom)]
                            :n [x (top) x2 y2]
                            :s [x y x2 (bottom)]
                            :w [(left) y x2 y2]
                            :e [x y (right) y2])
        r (assoc o :x nx1 :y ny1 :w (- nx2 nx1) :h (- ny2 ny1))]
    (if (and (= :image (:kind o)) (corners k)) (keep-aspect o k r) r)))

;; text

(defn- break-word
  "word split into chunks no wider than max-w (at least one char each)."
  [measure word size max-w]
  (loop [cs (seq word) cur "" out []]
    (if-let [c (first cs)]
      (let [t (str cur c)]
        (if (and (seq cur) (> (measure t size) max-w))
          (recur (rest cs) (str c) (conj out cur))
          (recur (rest cs) t out)))
      (conj out cur))))

(defn wrap
  "text word-wrapped to max-w at font size; explicit newlines kept."
  [measure text size max-w]
  (vec (mapcat (fn [para]
                 (loop [words (mapcat #(if (> (measure % size) max-w) (break-word measure % size max-w) [%])
                                      (str/split para #" +"))
                        line nil
                        out []]
                   (if-let [w (first words)]
                     (let [t (if line (str line " " w) w)]
                       (if (and line (> (measure t size) max-w))
                         (recur (rest words) w (conj out line))
                         (recur (rest words) t out)))
                     (conj out (or line "")))))
               (str/split-lines text))))

(defn- largest
  "The {:size :lines} of the largest size in 6..200 for which (fits size)
  returns lines, or nil."
  [fits]
  (loop [lo 6 hi 200 best nil]
    (if (> lo hi)
      best
      (let [mid (quot (+ lo hi) 2)]
        (if-let [lines (fits mid)]
          (recur (inc mid) hi {:size mid :lines lines})
          (recur lo (dec mid) best))))))

(defn fit-text
  "{:size :lines}: the largest font size in 6..200 at which text, wrapped, fits
  w×h minus pad on every side (line height 1.2×size). Words break only when one
  is too wide at every size; size 6 when nothing fits."
  ([measure text w h] (fit-text measure text w h padding))
  ([measure text w h pad]
   (let [mw (- w (* 2 pad))
         mh (- h (* 2 pad))
         words (str/split text #"\s+")
         fits (fn [size] (let [lines (wrap measure text size mw)]
                           (when (<= (* (count lines) size line-height) mh) lines)))
         whole (fn [size] (when (every? #(<= (measure % size) mw) words) (fits size)))]
     (or (largest whole)
         (largest fits)
         {:size 6 :lines (wrap measure text 6 mw)}))))
