(ns dingsbums.sessions-test
  (:require [clojure.test :refer [deftest is]]
            [dingsbums.log :as log]
            [dingsbums.ops :as ops]
            [dingsbums.sessions :as s]))

(def a {:id "a" :kind :sticky})
(def ab {:id "ab" :kind :connection :from "a" :to "b"})

(deftest create-and-object-ops
  (let [m (s/create {} "s1" 100)]
    (is (= {:objects {} :log {} :clients {} :greeted #{} :empty-since 100 :timer ops/default-timer}
           (dissoc (get m "s1") :lock)))
    (is (not= (get-in m ["s1" :lock]) (get-in (s/create m "s2" 100) ["s2" :lock])) "a lock of its own")
    (is (= {"a" a "ab" ab} (get-in (s/apply-op m "s1" [:op/upsert [a ab]] "Ada" 10) ["s1" :objects])))
    (is (= {} (get-in (-> m (s/apply-op "s1" [:op/upsert [a ab]] "Ada" 10) (s/apply-op "s1" [:op/delete ["a"]] "Ada" 20))
                      ["s1" :objects])))
    (is (= {"x" a} (get-in (s/replace-objects m "s1" {"x" a}) ["s1" :objects])))
    (is (= m (s/apply-op m "nope" [:op/upsert [a]] "Ada" 10)) "unknown session: no-op, nothing created")
    (let [voted (-> m (s/apply-op "s1" [:op/upsert [a]] "Ada" 10)
                    (s/apply-op "s1" [:op/vote ["a" :up "v1"]] "Ada" 20)
                    (s/apply-op "s1" [:op/vote ["a" :up "v1"]] "Ada" 21)
                    (s/apply-op "s1" [:op/vote ["a" :up "v2"]] "Bo" 22))]
      (is (= 2 (ops/tally (get-in voted ["s1" :objects "a"]) :up)) "one vote per voter")
      (is (= 1 (ops/tally (get-in (s/apply-op voted "s1" [:op/vote ["a" :down "v1"]] "Ada" 30) ["s1" :objects "a"]) :up))
          "switched"))
    (is (= m (s/join m "nope" :ch "u")))))

(deftest ops-are-applied-and-logged
  (let [m (-> {} (s/create "s1" 0) (s/apply-op "s1" [:op/upsert [a]] "Ada" 10) (s/apply-op "s1" [:op/delete ["a"]] "Bo" 20))]
    (is (= {} (get-in m ["s1" :objects])))
    (is (= [{:at 10 :by "Ada" :what :created} {:at 20 :by "Bo" :what :deleted}] (get-in m ["s1" :log "a"])))
    (is (= [["a" {:at 20 :by "Bo" :what :deleted}]] (get-in m ["s1" :logged])) "what the last op logged")
    (is (= m (s/apply-op m "nope" [:op/upsert [a]] "Ada" 30)))
    (is (= {"x" a} (get-in (s/replace-objects m "s1" {"x" a} {"x" [{:at 1 :by "Cy" :what :created}]}) ["s1" :objects])))
    (is (= {"x" [{:at 1 :by "Cy" :what :created}]}
           (get-in (s/replace-objects m "s1" {"x" a} {"x" [{:at 1 :by "Cy" :what :created}]}) ["s1" :log]))
        "an import brings its log")))

(deftest deleted-objects-keep-a-bounded-log
  (let [m (reduce (fn [m i] (-> m
                                (s/apply-op "s1" [:op/upsert [(assoc a :id (str "d" i))]] "Ada" (* 10 i))
                                (s/apply-op "s1" [:op/delete [(str "d" i)]] "Ada" (inc (* 10 i)))))
                  (-> {} (s/create "s1" 0) (s/apply-op "s1" [:op/upsert [a]] "Ada" 0))
                  (range (+ 5 log/deleted-kept)))
        lg (get-in m ["s1" :log])]
    (is (= (inc log/deleted-kept) (count lg)) "the live one and the most recently deleted")
    (is (contains? lg "a"))
    (is (not (contains? lg "d4")))
    (is (contains? lg "d5"))))

(deftest join-and-leave-track-idle-time
  (let [m (-> {} (s/create "s1" 100) (s/join "s1" :c1 "u1") (s/join "s1" :c2 "u2"))]
    (is (= {:c1 {:id "u1" :color 0} :c2 {:id "u2" :color 1}} (get-in m ["s1" :clients])))
    (is (nil? (get-in m ["s1" :empty-since])))
    (is (nil? (get-in (s/leave m "s1" :c1 500) ["s1" :empty-since])) "still one client")
    (is (= 600 (get-in (-> m (s/leave "s1" :c1 500) (s/leave "s1" :c2 600)) ["s1" :empty-since])))))

(deftest greeted-from-hello-to-leaving
  (let [m (-> {} (s/create "s1" 0) (s/join "s1" :c1 "u1"))]
    (is (= #{} (get-in m ["s1" :greeted])) "not on joining")
    (is (= #{:c1} (get-in (s/greet m "s1" :c1) ["s1" :greeted])))
    (is (= m (s/greet m "s1" :c2)) "unknown client: no-op")
    (is (= #{} (get-in (-> m (s/greet "s1" :c1) (s/leave "s1" :c1 5)) ["s1" :greeted])))))

(deftest expire-after-15-idle-minutes
  (let [m (-> {} (s/create "idle" 0) (s/create "busy" 0) (s/join "busy" :c "u"))]
    (is (= #{"idle" "busy"} (set (keys (s/expire m s/idle-ms)))) "exactly 15 min: kept")
    (is (= #{"busy"} (set (keys (s/expire m (inc s/idle-ms))))))))

(deftest presence-per-client
  (let [m (-> {} (s/create "s1" 0) (s/join "s1" :c1 "u1") (s/join "s1" :c2 "u2"))]
    (is (= {:id "u1" :color 0 :name "Ada" :cursor [1 2]}
           (get-in (-> m (s/set-presence "s1" :c1 {:name "Ada"}) (s/set-presence "s1" :c1 {:cursor [1 2]}))
                   ["s1" :clients :c1])))
    (is (= m (s/set-presence m "s1" :c3 {:name "x"})) "unknown client: no-op")
    (is (= m (s/set-presence m "nope" :c1 {:name "x"})))
    (is (= 0 (get-in (-> m (s/leave "s1" :c1 5) (s/join "s1" :c3 "u3")) ["s1" :clients :c3 :color]))
        "a freed colour goes to the next one to join")))

(deftest one-timer-per-session
  (let [m (s/create {} "s1" 0)
        running {:duration 60000 :ends 1700000000000}
        m2 (s/set-timer m "s1" running)]
    (is (= ops/default-timer (get-in m ["s1" :timer])) "five minutes, not running")
    (is (= running (get-in m2 ["s1" :timer])))
    (is (= {:duration 60000 :left 5} (get-in (s/set-timer m2 "s1" {:duration 60000 :left 5}) ["s1" :timer]))
        "the last one wins")
    (is (= m (s/set-timer m "nope" running)) "unknown session: no-op, nothing created")
    (is (= running (get-in (s/replace-objects m2 "s1" {"x" a}) ["s1" :timer])) "an import leaves it")))

(deftest ids-are-random-uuids
  (is (re-matches #"[0-9a-f-]{36}" (s/new-id)))
  (is (not= (s/new-id) (s/new-id))))
