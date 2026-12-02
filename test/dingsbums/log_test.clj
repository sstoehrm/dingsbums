(ns dingsbums.log-test
  (:require [clojure.test :refer [deftest is testing]]
            [dingsbums.log :as log]))

(def a {:id "a" :kind :sticky :x 0 :y 0 :w 100 :h 100 :z 1 :text "hi"})
(def b {:id "b" :kind :shape :shape :rect :x 200 :y 0 :w 100 :h 100 :z 2})
(def ab {:id "ab" :kind :connection :from "a" :to "b" :z 3})
(def objs {"a" a "b" b "ab" ab})

(defn- whats [objects lg ev] (mapv (comp :what second) (log/entries objects lg ev "Ada" 1000)))

(deftest what-an-op-did
  (is (= [[ "c" {:at 1000 :by "Ada" :what :created}]]
         (log/entries objs {} [:op/upsert [{:id "c" :kind :text}]] "Ada" 1000)))
  (is (= [:restored] (whats {} {"a" [{:at 1 :by "Bo" :what :deleted}]} [:op/upsert [a]])) "undo of a delete")
  (is (= [:edited] (whats objs {} [:op/upsert [(assoc a :text "ho")]])))
  (is (= [:filled] (whats objs {} [:op/upsert [(assoc a :fill "#fff")]])))
  (is (= [:coloured] (whats objs {} [:op/upsert [(assoc a :color "#000")]])))
  (is (= [:locked] (whats objs {} [:op/upsert [(assoc a :locked? true)]])))
  (is (= [:unlocked] (whats {"a" (assoc a :locked? true)} {} [:op/upsert [a]])))
  (is (= [:grouped] (whats objs {} [:op/upsert [(assoc a :group "g")]])))
  (is (= [:ungrouped] (whats {"a" (assoc a :group "g")} {} [:op/upsert [a]])))
  (is (= [:reordered] (whats objs {} [:op/upsert [(assoc a :z 9)]])))
  (is (= [:moved] (whats objs {} [:op/upsert [(assoc a :x 5)]])))
  (is (= [:resized] (whats objs {} [:op/upsert [(assoc a :x 5 :w 95)]])) "a resize from the left moves it too")
  (is (= [:changed] (whats objs {} [:op/upsert [(assoc b :shape :star)]])))
  (let [box {:id "m" :kind :counter :x 0 :y 0 :w 300 :h 200 :z 4}]
    (is (= [:hid] (whats {"m" box} {} [:op/upsert [(assoc box :hidden? true)]])) "a box's votes hidden")
    (is (= [:revealed] (whats {"m" (assoc box :hidden? true)} {} [:op/upsert [box]]))))
  (is (= [:edited :filled] (whats objs {} [:op/upsert [(assoc a :text "x" :fill "#fff")]])))
  (is (= [] (whats objs {} [:op/upsert [a]])) "no change, no entry")
  (is (= [:moved] (whats objs {} [:op/patch [{:id "a" :x 5 :y 0}]])))
  (is (= [:resized] (whats objs {} [:op/patch [{:id "a" :w 50}]])))
  (is (= [] (whats objs {} [:op/patch [{:id "a" :x 0} {:id "nope" :x 3}]])) "unchanged or unknown")
  (is (= #{["a" :deleted] ["ab" :deleted]}
         (set (map (fn [[id e]] [id (:what e)]) (log/entries objs {} [:op/delete ["a" "nope"]] "Ada" 1000))))
      "the connections go with it"))

(deftest what-a-vote-did
  (is (= [:voted-up] (whats objs {} [:op/vote ["a" :up "v1"]])))
  (is (= [:voted-down] (whats objs {} [:op/vote ["a" :down "v1"]])))
  (let [liked (assoc objs "a" (assoc a :votes {"v1" :up}))]
    (is (= [:voted-down] (whats liked {} [:op/vote ["a" :down "v1"]])) "switched")
    (is (= [:unvoted] (whats liked {} [:op/vote ["a" nil "v1"]])) "taken back")
    (is (= [] (whats liked {} [:op/vote ["a" :up "v1"]])) "the same again: nothing happened")
    (is (= [:voted-up] (whats liked {} [:op/vote ["a" :up "v2"]])) "someone else"))
  (is (= [] (whats objs {} [:op/vote ["a" nil "v1"]])) "no vote to take back")
  (is (= [] (whats objs {} [:op/vote ["b" :up "v1"]])) "not a sticky: nothing happened"))

(deftest repeats-are-left-out-for-a-minute
  (let [lg (log/add {} (log/entries objs {} [:op/patch [{:id "a" :x 5}]] "Ada" 1000))]
    (testing "a drag sends many patches: one entry"
      (is (= [] (log/entries (assoc-in objs ["a" :x] 5) lg [:op/patch [{:id "a" :x 6}]] "Ada" 30000))))
    (is (= [:moved] (mapv (comp :what second) (log/entries objs lg [:op/patch [{:id "a" :x 6}]] "Ada" 61000)))
        "a minute later: again")
    (is (= ["Bo"] (mapv (comp :by second) (log/entries objs lg [:op/patch [{:id "a" :x 6}]] "Bo" 2000)))
        "someone else: again")
    (testing "the last entry dated later (the clock stepped back)"
      (let [es (log/entries (assoc-in objs ["a" :x] 5) lg [:op/patch [{:id "a" :x 6}]] "Ada" 500)]
        (is (= [:moved] (mapv (comp :what second) es)) "again")
        (is (= [] (log/entries (assoc-in objs ["a" :x] 6) (log/add lg es) [:op/patch [{:id "a" :x 7}]] "Ada" 800))
            "and the rest of that drag is one entry")))))

(deftest add-keeps-the-newest
  (let [lg (reduce (fn [lg i] (log/add lg [["a" {:at i :by "Ada" :what :moved}]])) {} (range 60))]
    (is (= log/cap (count (get lg "a"))))
    (is (= 59 (:at (peek (get lg "a")))))
    (is (instance? clojure.lang.PersistentVector (get lg "a")) "a fresh vector: a subvec would keep all of them")))

(deftest prune-keeps-the-most-recently-deleted
  (let [gone (fn [i] [(str "d" i) [{:at i :by "Ada" :what :created} {:at (+ i 1000) :by "Ada" :what :deleted}]])
        lg (into {"a" [{:at 1 :by "Ada" :what :created}]} (map gone) (range (inc log/deleted-kept)))
        pruned (log/prune lg {"a" a})]
    (is (contains? pruned "a") "live objects keep theirs")
    (is (= (inc log/deleted-kept) (count pruned)))
    (is (not (contains? pruned "d0")) "the oldest deletion goes")
    (is (contains? pruned (str "d" log/deleted-kept)))
    (is (= [:created] (whats {} pruned [:op/upsert [(assoc a :id "d0")]])) "its undo reads as created")
    (is (= [:restored] (whats {} pruned [:op/upsert [(assoc a :id "d1")]])))
    (is (identical? pruned (log/prune pruned {"a" a})) "none to drop: the log as it is")))

(deftest read-keeps-only-valid-entries-of-objects
  (let [ok {:at 5 :by "Ada" :what :created}]
    (is (= {"a" [ok]}
           (log/read {"a" [ok {:at -1 :by "Ada" :what :created} {:at 5 :by "" :what :created}
                           {:at 101 :by "Ada" :what :moved} {:at 9007199254740993 :by "Ada" :what :moved}
                           {:at 5 :by "Ada" :what :exploded} {:at 5 :by "Ada" :what :created :x 1} "junk"]
                      "gone" [ok]
                      "b" "junk"}
                     objs 100))
        "nothing from after now")
    (is (= {} (log/read nil objs 100)) "an export from before the log")
    (is (= {} (log/read [1 2] objs 100)))))
