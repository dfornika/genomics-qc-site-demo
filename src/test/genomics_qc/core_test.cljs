(ns genomics-qc.core-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [genomics-qc.core :as core]))

(deftest bases-to-megabases-test
  (is (= 537.971 (core/bases-to-megabases 537970763)))
  (is (= 0 (core/bases-to-megabases 0)))
  (testing "missing values stay missing"
    (is (nil? (core/bases-to-megabases nil)))))

(deftest round-to-test
  (is (= 0.88 (core/round-to 2 0.883559)))
  (is (nil? (core/round-to 2 nil))))

(def db-state
  {:selected-sequencing-run-id "R1"
   :library-qc {"R1" [{:library_id "A"
                       :inferred_species_genome_size_mb 5.6
                       :total_bases 537970763
                       :percent_bases_above_q30 84.6123
                       :estimated_depth 96.0712}]
                "R2" [{:library_id "B"}]}})

(deftest library-qc-row-data-test
  (let [[row & more] (core/library-qc-row-data db-state)]
    (testing "only the selected run"
      (is (nil? more)))
    (is (= 5.6 (:inferred_species_genome_size_mb row)))
    (is (= 537.971 (:total_bases row)))
    (is (= 84.61 (:percent_bases_above_q30 row)))
    (is (= 96.07 (:estimated_depth row))))
  (testing "missing values stay missing"
    (is (nil? (:total_bases (first (core/library-qc-row-data
                                    (assoc db-state :selected-sequencing-run-id "R2")))))))
  (testing "nothing selected"
    (is (empty? (core/library-qc-row-data {})))))

(deftest data-shape-test
  (is (core/records? [{:a 1}]))
  (is (core/records? []))
  (is (not (core/records? {:a 1})))
  (is (not (core/records? ["x"])))
  (is (core/sequencing-runs? [{:sequencing_run_id "R1"}]))
  (is (not (core/sequencing-runs? [{:run_id "R1"}]))))

(deftest no-rows-message-test
  (is (= "Select a run to see QC results"
         (core/qc-no-rows-message {} "library QC")))
  (is (= "No library QC for the selected run"
         (core/qc-no-rows-message {:selected-sequencing-run-id "R1"} "library QC")))
  (is (= "Sequencing runs couldn't be loaded (see the message above)"
         (core/runs-no-rows-message {:requests {"data/sequencing-runs.json" {:status :error}}})))
  (is (= "No sequencing runs" (core/runs-no-rows-message {}))))
