(ns dingsbums.ops-test
  (:require [clojure.test :refer [deftest is testing]]
            [dingsbums.ops :as ops]))

(def a {:id "a" :kind :sticky :x 0 :y 0 :w 10 :h 10})
(def b {:id "b" :kind :shape :x 50 :y 0 :w 10 :h 10})
(def ab {:id "ab" :kind :connection :from "a" :to "b"})
(def objs {"a" a "b" b "ab" ab})

(deftest upsert-puts-valid-objects-by-id
  (is (= {"a" a} (ops/upsert {} [a])))
  (is (= {"a" (assoc a :x 5)} (ops/upsert {"a" a} [(assoc a :x 5)])))
  (is (= {} (ops/upsert {} [{:id 1 :kind :x} {:id "x"} "junk" {:id "" :kind :text}
                            {:id (apply str (repeat 65 "x")) :kind :text}]))))

(deftest delete-cascades-to-connections
  (is (= {"b" b} (ops/delete objs ["a"])))
  (is (= {"a" a "b" b} (ops/delete objs ["ab"])))
  (is (= objs (ops/delete objs ["nope"]))))

(deftest op-shapes
  (is (ops/op? [:op/upsert [a]]))
  (is (ops/op? [:op/delete ["a"]]))
  (is (not (ops/op? [:op/delete [1]])))
  (is (not (ops/op? [:op/upsert [{:id "x"}]])))
  (is (not (ops/op? [:op/upsert a])))
  (is (not (ops/op? [:session/hello])))
  (is (not (ops/op? '(:op/delete ["a"]))))
  (is (not (ops/op? "[:op/delete]"))))

(deftest objects-are-type-checked
  (is (ops/valid-object? {:id "c-1_X" :kind :shape :shape :star :x 1 :y 2.5 :w 3 :h 4 :z 7 :fill nil
                          :group "g" :locked? true}))
  (is (ops/valid-object? {:id "c" :kind :connection :from "a" :to "b" :z 1}))
  (is (ops/valid-object? {:id "i" :kind :image :x 0 :y 0 :w 1 :h 1 :src "data:image/png;base64,AA"}))
  (is (not (ops/valid-object? {:id "q" :kind :sticky :z "x"})) "a string :z would break sorting for every client")
  (is (not (ops/valid-object? {:id "q" :kind :text :text 42})))
  (is (ops/valid-object? {:id "q" :kind :text :text "x" :color "#e57373"}))
  (is (not (ops/valid-object? {:id "q" :kind :text :color 42})))
  (is (not (ops/valid-object? {:id "q" :kind :blob})) "unknown kind")
  (is (not (ops/valid-object? {:id "q" :kind :shape :shape :hexagon})))
  (is (not (ops/valid-object? {:id "q" :kind :text :nested [[[[1]]]]})) "unknown keys")
  (is (not (ops/valid-object? {:id "../../x" :kind :image})) "ids become tar entry names")
  (is (not (ops/valid-object? {:id "éé" :kind :text}))))

(deftest patches-move-existing-objects-only
  (is (= {"a" (assoc a :x 7 :w 3)} (ops/patch {"a" a} [{:id "a" :x 7 :w 3}])))
  (is (= {"a" a} (ops/patch {"a" a} [{:id "gone" :x 7}])) "no resurrection")
  (is (= {"a" a} (ops/patch {"a" a} [{:id "a" :x "7"} {:id "a" :text "x"}])) "geometry numbers only")
  (is (ops/op? [:op/patch [{:id "a" :x 1 :y 2}]]))
  (is (not (ops/op? [:op/patch [{:id "a" :fill "red"}]]))))

(deftest presence-updates-are-validated
  (is (ops/presence? {:name "Ada"}))
  (is (ops/presence? {:cursor [1 2.5] :selection ["a" "b"]}))
  (is (ops/presence? {:cursor nil :selection []}))
  (is (not (ops/presence? {})))
  (is (not (ops/presence? [:name "Ada"])))
  (is (not (ops/presence? {:name ""})))
  (is (not (ops/presence? {:name (apply str (repeat 33 "x"))})))
  (is (not (ops/presence? {:name "a\nb"})) "no control characters")
  (is (ops/presence? {:name (apply str (repeat 16 "\uD83D\uDE00"))}) "32 UTF-16 units, an emoji is two")
  (is (not (ops/presence? {:name "Ada\uD83D"})) "no half an emoji")
  (is (not (ops/presence? {:name "\uDE00Ada"})))
  (let [h "\uD83D" l "\uDE00" e (str h l)]
    (doseq [[s blanked] [[(str "a" e "b") (str "a" e "b")] [(str e "\t" e) (str e " " e)]
                         [(str h "a") " a"] [(str "a" h "b") "a b"] [(str "a" h) "a "]
                         [(str l "a") " a"] [(str "a" l "b") "a b"] [(str "a" l) "a "]
                         [(str e l) (str e " ")] [(str h e) (str " " e)] [(str l h) "  "]]]
      (is (= blanked (ops/blank-junk s)) "only stray halves of an emoji become spaces")
      (is (= (= s blanked) (ops/valid-name? s)))))
  (is (not (ops/presence? {:cursor [1]})))
  (is (not (ops/presence? {:cursor ["1" 2]})))
  (is (not (ops/presence? {:cursor [1 ##NaN]})))
  (is (not (ops/presence? {:selection "a"})))
  (is (not (ops/presence? {:selection [1]})))
  (is (not (ops/presence? {:selection ["no spaces"]})) "ids like object ids")
  (is (ops/presence? {:selection (vec (repeat ops/max-selection "a"))}))
  (is (not (ops/presence? {:selection (vec (repeat (inc ops/max-selection) "a"))})) "bounded")
  (is (not (ops/presence? {:color 3})) "the server picks the colour")
  (is (not (ops/presence? {:id "someone-else"}))))

(deftest dots-and-measuring-boxes-are-objects
  (is (ops/valid-object? {:id "d" :kind :dot :x 0 :y 0 :w 24 :h 24 :fill "#e57373"}))
  (doseq [k [:counter :scale-x :scale-xy]]
    (is (ops/valid-object? {:id "m" :kind k :x 0 :y 0 :w 300 :h 200}) k))
  (doseq [s [:top :bottom :left :right]]
    (is (ops/valid-object? {:id "m" :kind :counter :side s}) s))
  (is (not (ops/valid-object? {:id "m" :kind :counter :side :middle})))
  (is (not (ops/valid-object? {:id "m" :kind :counter :side "top"}))))

(deftest timers-are-no-objects
  (is (not (ops/valid-object? {:id "t" :kind :timer :x 0 :y 0 :w 240 :h 120})))
  (is (not (ops/valid-object? {:id "s" :kind :sticky :duration 300000}))))

(deftest the-session-timer
  (is (ops/timer? ops/default-timer))
  (is (= {:duration 300000} ops/default-timer) "five minutes")
  (is (ops/timer? {:duration 300000 :ends 1700000000000}) "running")
  (is (ops/timer? {:duration 300000 :left 12345.5}) "paused")
  (is (ops/timer? {:duration 300000 :left 0}))
  (is (ops/timer? {:duration ops/max-duration}))
  (doseq [bad [0 -1 ##NaN ##Inf "300000" nil (inc ops/max-duration)]]
    (is (not (ops/timer? {:duration bad})) (pr-str bad)))
  (doseq [k [:ends :left] bad [-1 ##NaN ##Inf ##-Inf "5" nil]]
    (is (not (ops/timer? {:duration 1000 k bad})) (pr-str k bad)))
  (is (not (ops/timer? {:duration 1000 :ends 5 :left 5})) "running or paused, not both")
  (is (not (ops/timer? {:duration 1000 :id "t"})) "only its own keys")
  (is (not (ops/timer? {:ends 5})) "a duration")
  (is (not (ops/timer? [:duration 1000])))
  (is (not (ops/timer? nil))))

(deftest sticky-votes
  (is (ops/valid-object? (assoc a :up 3 :down 0)) "counts from before votes had voters")
  (doseq [bad [-1 1.5 ##NaN "3"]]
    (is (not (ops/valid-object? (assoc a :up bad))) (pr-str bad)))
  (is (ops/valid-object? (assoc a :votes {"v1" :up "v2" :down})))
  (doseq [bad [{"v1" :sideways} {"v 1" :up} {1 :up} {"v1" nil} ["v1" :up] (zipmap (map str (range 10001)) (repeat :up))]]
    (is (not (ops/valid-object? (assoc a :votes bad))) (pr-str (take 2 bad))))
  (testing "one vote per voter: set, switched or taken back, on stickies only"
    (is (= {"v1" :up} (get-in (ops/vote objs ["a" :up "v1"]) ["a" :votes])))
    (is (= {"v1" :up} (get-in (-> objs (ops/vote ["a" :up "v1"]) (ops/vote ["a" :up "v1"])) ["a" :votes])) "again: still one")
    (is (= {"v1" :up "v2" :up} (get-in (-> objs (ops/vote ["a" :up "v1"]) (ops/vote ["a" :up "v2"])) ["a" :votes])))
    (is (= {"v1" :down} (get-in (-> objs (ops/vote ["a" :up "v1"]) (ops/vote ["a" :down "v1"])) ["a" :votes])) "switched")
    (is (= a (get (-> objs (ops/vote ["a" :up "v1"]) (ops/vote ["a" nil "v1"])) "a")) "taken back, the last one: no :votes")
    (is (= {"v2" :down} (get-in (-> objs (ops/vote ["a" :up "v1"]) (ops/vote ["a" :down "v2"]) (ops/vote ["a" nil "v1"]))
                                ["a" :votes])))
    (let [full {"a" (assoc a :votes (zipmap (map #(str "v" %) (range ops/max-votes)) (repeat :up)))}]
      (is (= full (ops/vote full ["a" :up "new"])) "full: no one new")
      (is (= :down (get-in (ops/vote full ["a" :down "v1"]) ["a" :votes "v1"])) "full: switching still works")
      (is (= (dec ops/max-votes) (count (get-in (ops/vote full ["a" nil "v1"]) ["a" :votes]))) "and taking back")
      (is (ops/valid-object? (get (ops/vote full ["a" :up "new"]) "a"))))
    (is (= objs (ops/vote objs ["b" :up "v1"])) "not a sticky")
    (is (= objs (ops/vote objs ["gone" :up "v1"]))))
  (testing "counts: one per voter, plus those from before voters were kept"
    (let [o (assoc a :votes {"v1" :up "v2" :up "v3" :down} :up 2)]
      (is (= 4 (ops/tally o :up)))
      (is (= 1 (ops/tally o :down)))
      (is (= 0 (ops/tally a :up)))))
  (testing "the op: a note, :up, :down or nil (none), and the voter"
    (is (ops/op? [:op/vote ["a" :up "v1"]]))
    (is (ops/op? [:op/vote ["a" :down "v1"]]))
    (is (ops/op? [:op/vote ["a" nil "v1"]]))
    (is (not (ops/op? [:op/vote ["a" :up]])) "no voter: an older client's count, not taken")
    (is (not (ops/op? [:op/vote ["a" :up "v 1"]])) "not a voter id")
    (is (not (ops/op? [:op/vote ["a" :sideways "v1"]])))
    (is (not (ops/op? [:op/vote ["a"]])))
    (is (not (ops/op? [:op/vote [1 :up "v1"]]))))
  (testing "votes change only by votes: an upsert keeps the votes there are"
    (let [voted {"a" (assoc a :up 5 :votes {"v1" :down})}]
      (is (= (assoc a :text "new" :up 5 :votes {"v1" :down}) (get (ops/upsert voted [(assoc a :text "new")]) "a")))
      (is (= (assoc a :up 5 :votes {"v1" :down}) (get (ops/upsert voted [(assoc a :up 2 :votes {"v1" :up "v9" :up})]) "a"))
          "stale or made-up votes")
      (is (= (get voted "a") (get (ops/upsert voted [a]) "a")) "none")
      (is (= (assoc a :votes {"v1" :up}) (get (ops/upsert {} [(assoc a :votes {"v1" :up})]) "a"))
          "a new one (an undone delete) brings its own"))))

(deftest dots-have-an-owner-and-boxes-can-be-hidden
  (is (ops/valid-object? {:id "d" :kind :dot :owner "0b6e1c2a-4f5d-4e7a-9a43-1f2b3c4d5e6f"}))
  (is (not (ops/valid-object? {:id "d" :kind :dot :owner 7})))
  (is (not (ops/valid-object? {:id "d" :kind :dot :owner ""})))
  (is (not (ops/valid-object? {:id "d" :kind :dot :owner (apply str (repeat 65 "x"))})))
  (is (not (ops/valid-object? {:id "d" :kind :dot :owner "no spaces"})))
  (is (not (ops/valid-object? {:id "d" :kind :dot :owner nil})) "no owner is no key, not nil")
  (is (ops/valid-object? {:id "s" :kind :sticky :owner "abc-1"}) "a sticky has one too")
  (is (ops/valid-object? {:id "m" :kind :counter :hidden? true}))
  (is (ops/valid-object? {:id "m" :kind :scale-x :hidden? false}))
  (is (not (ops/valid-object? {:id "m" :kind :counter :hidden? "true"})))
  (is (ops/id? "abc-1_X"))
  (is (not (ops/id? "")))
  (is (not (ops/id? nil))))
