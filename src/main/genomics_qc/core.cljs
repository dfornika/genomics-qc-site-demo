(ns genomics-qc.core
  (:require [reagent.core :as r]
            [reagent.dom.client :as rdomc]
            [ag-grid-community :as ag-grid-community]
            [genomics-qc.components :as c]
            [genomics-qc.requests :as requests]))

;; The main application state is stored in this atom, named `db` by
;; convention. As updates are made to it, the UI re-renders to reflect
;; the new state.
(defonce db (r/atom {}))

(def app-version "v0.1.0")

;; Data loading
;;
;; Every load goes through `requests/fetch-json!`, which records progress
;; and failures under :requests in the db (see genomics-qc.requests).

(defn records?
  "True if `x` is a sequence of maps, the shape of every QC data file."
  [x]
  (and (sequential? x) (every? map? x)))

(defn sequencing-runs?
  [x]
  (and (records? x) (every? :sequencing_run_id x)))

(def sequencing-runs-url "data/sequencing-runs.json")

(defn load-sequencing-runs
  "Load the list of sequencing runs and store it in the app db."
  []
  (requests/fetch-json! db sequencing-runs-url
                        {:label "Sequencing runs"
                         :valid? sequencing-runs?
                         :tags {:kind :sequencing-runs}
                         :on-success #(swap! db assoc :sequencing-runs %)}))

(defn load-library-qc
  "Load library sequence QC data for a run and store it in the app db."
  [run-id]
  (requests/fetch-json! db (str "data/library-qc/" run-id "-library-qc.json")
                        {:label (str "Library QC for " run-id)
                         :valid? records?
                         :tags {:kind :library-qc :run-id run-id}
                         :on-success #(swap! db assoc-in [:library-qc run-id] %)}))

;; Event handlers

(defn get-selected-rows
  "Get selected rows from event object. e is the event object, with type: selectionChanged."
  [^js e]
  (map (fn [^js node] (js->clj (.-data node) :keywordize-keys true))
       (.getSelectedNodes (.-api e))))

(defn sequencing-run-selected
  "Run selected event handler. e is the event object, with type:
  selectionChanged. Loads QC data for the selected run unless it's
  already loaded."
  [e]
  (let [run-id (:sequencing_run_id (first (get-selected-rows e)))]
    (when (and run-id (not (get-in @db [:library-qc run-id])))
      (load-library-qc run-id))
    (swap! db assoc :selected-sequencing-run-id run-id)))

(defn restore-run-selection
  "Select the run recorded in the db once the runs grid has rows. The grid
  forgets its selection when it remounts (in development, Reagent remounts
  the whole app on every hot reload), and this keeps the checkbox in step
  with the QC table."
  [^js e]
  (when-let [run-id (:selected-sequencing-run-id @db)]
    (some-> (.getRowNode (.-api e) run-id) (.setSelected true))))

;; Row data for tables

(defn bases-to-megabases
  "Convert a count of bases to megabases, rounded to 3 decimal places.
  Missing values stay missing rather than becoming 0."
  [n]
  (when (number? n)
    (/ (js/Math.round (/ n 1000)) 1000)))

(defn round-to
  "Round `n` to `places` decimal places. Non-numbers become nil."
  [places n]
  (when (number? n)
    (let [m (js/Math.pow 10 places)]
      (/ (js/Math.round (* n m)) m))))

(defn library-qc-row-data
  "Library QC rows for the selected run, with values rounded for display.
  Values stay numbers (not strings), so columns sort and filter correctly."
  [db-state]
  (let [run-id (:selected-sequencing-run-id db-state)]
    (for [row (get-in db-state [:library-qc run-id])]
      (-> row
          (update :inferred_species_genome_size_mb #(round-to 3 %))
          (update :total_bases bases-to-megabases)
          (update :percent_bases_above_q30 #(round-to 2 %))
          (update :estimated_depth #(round-to 2 %))))))

;; Loading and empty states

(defn runs-no-rows-message [db-state]
  (if (= :error (get-in db-state [:requests sequencing-runs-url :status]))
    "Sequencing runs couldn't be loaded (see the message above)"
    "No sequencing runs"))

(defn qc-no-rows-message
  "What to show in an empty QC table. `what` names the data, e.g. \"library QC\"."
  [db-state what]
  (if (nil? (:selected-sequencing-run-id db-state))
    "Select a run to see QC results"
    (str "No " what " for the selected run")))

(defn qc-loading?
  "True while a `kind` (e.g. :library-qc) request for the selected run is
  still in flight."
  [db-state kind]
  (requests/loading? db-state {:kind kind :run-id (:selected-sequencing-run-id db-state)}))

(defn dismiss-error! [url]
  (swap! db requests/dismiss url))

;; Layout
;;
;; The page is a flex column (.app in style.css): the header and any error
;; banner take the height they need and .app-body fills the rest. Inside the
;; body, resizable panels put the runs and library QC tables side by side,
;; with a handle between them to drag. Each table has its own error
;; boundary, so a rendering bug in one leaves the other working.

(defn app
  "Root component."
  []
  (let [db-state @db]
    [:div.app
     [c/header app-version]
     [c/error-banner {:errors (requests/errors db-state)
                      :on-dismiss dismiss-error!}]
     [:div.app-body
      [c/panel-group {:orientation "horizontal" :style {:height "100%"}}
       [c/panel {:id "runs"
                 ;; Wide enough for a full 8-digit-date run ID; keeps its
                 ;; width when the window is resized.
                 :defaultSize "400px"
                 :minSize "200px"
                 :groupResizeBehavior "preserve-pixel-size"}
        [c/error-boundary
         [c/sequencing-runs-table {:row-data (:sequencing-runs db-state)
                                   :loading? (requests/loading? db-state {:kind :sequencing-runs})
                                   :no-rows-message (runs-no-rows-message db-state)
                                   :on-first-data-rendered restore-run-selection
                                   :on-selection-changed sequencing-run-selected}]]]
       [c/resize-handle]
       [c/panel {:id "library-qc" :minSize "30"}
        [c/error-boundary
         [c/library-sequence-qc-table {:row-data (library-qc-row-data db-state)
                                       :loading? (qc-loading? db-state :library-qc)
                                       :no-rows-message (qc-no-rows-message db-state "library QC")}]]]]]]))

;;

(defonce root
  (when (exists? js/document)
    (rdomc/create-root (.getElementById js/document "app"))))

(defn render
  "Render the app into the root app div."
  []
  (rdomc/render root [app]))

(defn ^:dev/after-load re-render
  "Hot-reload hook called by shadow-cljs after code changes.
  Re-renders from root so that new component definitions take effect.
  State is preserved because it lives in `defonce` app state db atom."
  []
  (render))

(defn ^:export init
  "Exported entry point called by shadow-cljs on page load."
  []
  (.registerModules ag-grid-community/ModuleRegistry #js [ag-grid-community/AllCommunityModule])
  (load-sequencing-runs)
  (render))
