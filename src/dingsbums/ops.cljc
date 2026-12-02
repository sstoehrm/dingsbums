(ns dingsbums.ops
  "Object ops shared by server and client, and the check of a session's
  timer. objects is a map {id obj}."
  (:require [clojure.string :as str]))

(defn- finite? [x] (and (number? x) #?(:clj (Double/isFinite (double x)) :cljs (js/isFinite x))))

(defn id?
  "s is an id: 1–64 of [A-Za-z0-9_-]. Object ids are, and a voter's."
  [s]
  (boolean (and (string? s) (re-matches #"[A-Za-z0-9_-]{1,64}" s))))

(def max-votes "The most voters a sticky keeps." 10000)

(defn- votes?
  "m is a sticky's :votes: {voter-id :up-or-:down}, at most max-votes."
  [m]
  (and (map? m) (<= (count m) max-votes) (every? (fn [[k v]] (and (id? k) (#{:up :down} v))) m)))

(def ^:private field-ok
  "Every key an object may have, with the check its value must pass. A dot's
  or sticky's :owner is the voter id of the browser that placed it; a
  measuring box with :hidden? true shows each viewer only their own dots in it.
  A sticky's :votes are who liked (:up) or disliked (:down) it, one vote each;
  :up and :down count the votes from before voters were kept."
  {:id id?
   :kind #{:text :frame :shape :sticky :image :connection :dot :counter :scale-x :scale-xy}
   :shape #{:circle :rect :star :arrow}
   :side #{:top :bottom :left :right}
   :x number? :y number? :w number? :h number? :z number?
   :fill #(or (nil? %) (string? %))
   :text string? :color string? :src string? :from string? :to string? :group string?
   :locked? boolean? :owner id? :hidden? boolean?
   :up nat-int? :down nat-int? :votes votes?})

(def vote-keys "A sticky's votes: they change only by :op/vote." [:up :down :votes])

(defn tally
  "How many like (:up) or dislike (:down) sticky o: one per voter, plus those
  from before voters were kept."
  [o dir]
  (+ (get o dir 0) (count (filter #(= dir %) (vals (:votes o))))))

(defn valid-object?
  "o is a board object: an :id (1–64 of [A-Za-z0-9_-]) and a known :kind, only
  known keys, each value of the right type."
  [o]
  (and (map? o) (contains? o :id) (contains? o :kind)
       (every? (fn [[k v]] (when-let [ok (field-ok k)] (ok v))) o)))

(def ^:private geometry-keys #{:x :y :w :h})

(defn- valid-patch? [p]
  (and (map? p) (string? (:id p))
       (every? (fn [[k v]] (or (= k :id) (and (geometry-keys k) (number? v)))) p)))

(defn upsert
  "objects with each valid obj of objs put under its :id; invalid ones are
  skipped. One already there keeps its votes: a vote sent meanwhile would be
  lost, and they change only by :op/vote."
  [objects objs]
  (reduce (fn [m o]
            (if (valid-object? o)
              (assoc m (:id o) (if-let [old (get m (:id o))]
                                 (merge (apply dissoc o vote-keys) (select-keys old vote-keys))
                                 o))
              m))
          objects objs))

(defn vote
  "objects with voter's vote on sticky id set to dir, :up or :down, or taken
  back (nil): one vote per voter, max-votes voters. Anything else as it is."
  [objects [id dir voter]]
  (if (and (= :sticky (:kind (get objects id)))
           (let [vs (get-in objects [id :votes])] (or (contains? vs voter) (< (count vs) max-votes))))
    (update objects id (fn [o]
                         (let [vs (if dir (assoc (:votes o) voter dir) (dissoc (:votes o) voter))]
                           (if (seq vs) (assoc o :votes vs) (dissoc o :votes)))))
    objects))

(defn cascade-ids
  "The set of ids plus the ids of connections whose :from or :to is one of them."
  [objects ids]
  (let [ids (set ids)]
    (into ids (keep (fn [[id o]] (when (or (ids (:from o)) (ids (:to o))) id))) objects)))

(defn delete
  "objects without ids and without the connections touching them."
  [objects ids]
  (apply dissoc objects (cascade-ids objects ids)))

(defn patch
  "objects with each patch's geometry ({:id :x :y :w :h}, any subset) merged into
  the existing object of its :id; patches for missing ids are ignored."
  [objects patches]
  (reduce (fn [m p] (if (and (valid-patch? p) (contains? m (:id p))) (update m (:id p) merge (dissoc p :id)) m))
          objects patches))

(defn op?
  "ev is a well-formed [:op/upsert [obj ...]], [:op/patch [patch ...]], [:op/delete [id ...]]
  or [:op/vote [id dir voter]] (dir :up, :down or nil, voter a voter id)."
  [ev]
  (and (vector? ev) (= 2 (count ev)) (sequential? (second ev))
       (case (first ev)
         :op/upsert (every? valid-object? (second ev))
         :op/patch (every? valid-patch? (second ev))
         :op/delete (every? string? (second ev))
         :op/vote (let [[id dir voter :as v] (second ev)]
                    (and (= 3 (count v)) (string? id) (contains? #{:up :down nil} dir) (id? voter)))
         false)))

(def max-duration "The longest the timer can be set to, in ms: a day." (* 24 60 60 1000))
(def default-timer "A session's timer to begin with: five minutes, not running." {:duration (* 5 60 1000)})

(defn timer?
  "t is a session's timer: its set :duration (ms, more than 0, at most a
  day) and, running, the epoch ms it :ends at or, paused, the ms it had
  :left; not both, nothing else."
  [t]
  (let [ms? #(and (finite? %) (not (neg? %)))]
    (boolean (and (map? t) (every? #{:duration :ends :left} (keys t))
                  (finite? (:duration t)) (< 0 (:duration t) (inc max-duration))
                  (not (and (contains? t :ends) (contains? t :left)))
                  (or (not (contains? t :ends)) (ms? (:ends t)))
                  (or (not (contains? t :left)) (ms? (:left t)))))))

(def max-name-length 32)
(def default-name "The name of someone who gave none." "Guest")
(def ^:private name-junk
  "Control characters and surrogates. A whole pair matches first, to be kept: JS
  sees its halves (no lookbehind, old Safari can't parse it), Java one char."
  #"[\uD800-\uDBFF][\uDC00-\uDFFF]|[\x00-\x1f\x7f\uD800-\uDFFF]")
(def max-selection 10000)

(defn blank-junk
  "s with what a name must not contain, control characters and half a surrogate
  pair, as spaces."
  [s]
  (str/replace s name-junk #(if (= 2 (count %)) % " ")))

(defn valid-name?
  "s is a user's name: 1–32 UTF-16 code units (an emoji is two), no control
  characters or half surrogate pairs."
  [s]
  (and (string? s) (<= 1 (count s) max-name-length) (= s (blank-junk s))))

(def ^:private presence-ok
  "What a client may say about itself, with the check each value must pass. Its
  id and colour come from the server."
  {:name valid-name?
   :cursor #(or (nil? %) (and (vector? %) (= 2 (count %)) (every? finite? %)))
   :selection #(and (vector? %) (<= (count %) max-selection) (every? (:id field-ok) %))})

(defn presence?
  "p is a well-formed presence update: some of :name (1–32 UTF-16 code
  units, no control characters or half surrogate pairs), :cursor ([x y] in board
  coordinates, nil: off the board) and :selection (the ids the user has selected, at most 10000)."
  [p]
  (and (map? p) (seq p) (every? (fn [[k v]] (when-let [ok (presence-ok k)] (ok v))) p)))
