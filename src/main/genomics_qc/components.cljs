(ns genomics-qc.components
  "Presentational UI components. Components here take the data and event
  handlers they need as arguments; app state and data loading live in
  `genomics-qc.core`."
  (:require [reagent.core :as r]
            [ag-grid-react :refer [AgGridReact]]
            [react-resizable-panels :refer [Group Panel Separator]]
            [genomics-qc.run-id :as run-id]))

(def ag-grid-react (r/adapt-react-class AgGridReact))

;; Resizable layout
;;
;; Thin wrappers around react-resizable-panels. A `panel-group` lays out its
;; `panel` children in a row (:orientation "horizontal") or column
;; ("vertical"); put a `resize-handle` between panels to let users drag
;; the boundary. Panel sizes given as strings are percentages.

(def panel-group (r/adapt-react-class Group))

(def ^:private panel* (r/adapt-react-class Panel))

(defn panel
  "A resizable panel. Its content is given the panel's full height so
  tables inside can size themselves with height: 100%."
  [props & children]
  (into [panel* (update props :style #(merge {:height "100%"} %))] children))

(def separator (r/adapt-react-class Separator))

(defn resize-handle []
  [separator {:className "resize-handle"}])

;; Header

(defn header
  "Page header: title and app version on the left, logo on the right.
  Styled by the .app-header rules in style.css."
  [app-version]
  [:header.app-header
   [:div.app-title
    [:h1 "Genomics QC"]
    [:span.app-version app-version]]
   [:img {:src "images/logo.svg" :alt "Logo" :height "48px"}]])

;; Errors

(defn error-banner
  "Lists data files that failed to load, each with Retry and Dismiss.
  `errors` is a seq of [url request] pairs (see genomics-qc.requests/errors).
  Renders nothing when there are no errors."
  [{:keys [errors on-dismiss]}]
  (when (seq errors)
    [:div.error-banner {:role "alert"}
     (for [[url {:keys [label message retry]}] errors]
       ^{:key url}
       [:div.error-banner-item
        [:span [:strong "Couldn't load " label ": "] message]
        [:span.error-banner-actions
         [:button {:on-click retry} "Retry"]
         [:button {:on-click #(on-dismiss url) :aria-label "Dismiss"} "×"]]])]))

(def error-boundary
  "Catches errors thrown while rendering its children, so a bug in one panel
  shows a message there instead of blanking the whole page.

  The error has to live in React state set by getDerivedStateFromError:
  React re-renders the boundary straight after that, before
  componentDidCatch runs, so anything set later is too late."
  (r/create-class
   {:display-name "ErrorBoundary"
    :get-derived-state-from-error (fn [e] #js {:error e})
    :component-did-catch (fn [_this e _info]
                           (js/console.error "Render error caught by boundary" e))
    :reagent-render
    (fn [& children]
      (let [^js this (r/current-component)
            ^js state (.-state this)
            error (when state (.-error state))]
        (if error
          [:div.panel-error
           [:p [:strong "Something went wrong displaying this panel."]]
           [:p.panel-error-detail (str (or (ex-message error) (.-message ^js error) error))]
           [:button {:on-click #(.setState this #js {:error nil})} "Try again"]]
          (into [:<>] children))))}))

;; ID cells
;;
;; IDs like 230103_M00123_129_000000000-70E83 contain "-", which the browser
;; treats as a word break, so double-clicking only selects part of the ID.
;; These cells select the whole ID on double-click instead, and can show a
;; button that copies it.

(defn- select-contents!
  "Select all the text inside DOM element `el`."
  [el]
  (some-> (js/window.getSelection) (.selectAllChildren el)))

(defn- copy-button
  "Copies `text` to the clipboard and briefly shows a tick. Needs a secure
  context (https or localhost); clipboard failures fall back to selecting
  the text so the user can press Ctrl+C."
  [_text _select-fallback!]
  (let [copied? (r/atom false)]
    (fn [text select-fallback!]
      [:button.copy-button
       {:type "button"
        :title "Copy to clipboard"
        :aria-label (str "Copy " text)
        :on-click (fn [e]
                    (.stopPropagation e)
                    (-> (js/navigator.clipboard.writeText text)
                        (.then (fn []
                                 (reset! copied? true)
                                 (js/setTimeout #(reset! copied? false) 1500)))
                        (.catch (fn [_] (select-fallback!)))))}
       (if @copied? "✓" "⧉")])))

(defn- id-cell
  [{:keys [value copy-button?]}]
  (let [text-el (atom nil)
        select! #(some-> @text-el select-contents!)]
    [:span.id-cell
     [:span.id-cell-text {:ref #(reset! text-el %)
                          :on-double-click select!}
      value]
     (when (and copy-button? value js/navigator.clipboard)
       [copy-button value select!])]))

(defn id-cell-renderer
  "Returns a cellRenderer for ID columns: double-clicking selects the whole
  ID. With `copy-button?`, a copy button appears when the row is hovered."
  [& {:keys [copy-button?]}]
  (fn [^js params]
    (r/as-element [id-cell {:value (.-value params)
                            :copy-button? copy-button?}])))

;; Tables

(def default-col-def
  ;; :minWidth stops sizeColumnsToFit squeezing headers into unreadable
  ;; stubs in a narrow table; it scrolls sideways instead.
  {:minWidth 100
   :sortable true
   :resizable true
   :filter true
   :floatingFilter true
   :wrapHeaderText true
   :autoHeaderHeight true})

(defn- table
  "An ag-grid table that fills its container. `opts` is merged over the
  defaults shared by every table on the page. `loading?` shows ag-grid's
  loading overlay; `no-rows-message` is shown when there are no rows;
  `on-first-data-rendered` is called with the grid event once rows appear."
  [{:keys [loading? no-rows-message on-first-data-rendered]} opts]
  [:div {:class "ag-theme-balham"
         :style {:height "100%"}}
   [ag-grid-react
    (merge {:loading (boolean loading?)
            :overlayNoRowsTemplate (or no-rows-message "No rows")
            :defaultColDef default-col-def
            :theme "legacy"
            :pagination false
            :enableCellTextSelection true
            :onFirstDataRendered (fn [^js e]
                                   (.sizeColumnsToFit (.-api e))
                                   (when on-first-data-rendered (on-first-data-rendered e)))
            :onGridSizeChanged (fn [^js e] (.sizeColumnsToFit (.-api e)))}
           opts)]])

(def numeric-col
  {:type "numericColumn"
   :filter "agNumberColumnFilter"})

(def sequencing-runs-table-column-defs
  [{:field "sequencing_run_id"
    :headerName "Sequencing Run ID"
    :minWidth 200
    :filter "agTextColumnFilter"
    :cellRenderer (id-cell-renderer :copy-button? true)
    :tooltipField "sequencing_run_id"
    ;; Sort by run date, so 8-digit-date (YYYYMMDD) i100 run IDs sort
    ;; alongside 6-digit-date (YYMMDD) MiSeq/NextSeq ones.
    :comparator run-id/compare-run-ids
    :sort "desc"}])

(defn sequencing-runs-table
  "Sequencing runs table. One run may be selected at a time.
  Also takes :loading?, :no-rows-message and :on-first-data-rendered
  (see `table`)."
  [{:keys [row-data on-selection-changed] :as props}]
  [table props
   {:columnDefs sequencing-runs-table-column-defs
    :rowData row-data
    :getRowId (fn [^js params] (.. params -data -sequencing_run_id))
    :tooltipShowMode "whenTruncated"
    :rowSelection {:mode "singleRow"
                   :checkboxes true}
    :onSelectionChanged on-selection-changed}])

(def library-sequence-qc-table-column-defs
  [{:field "library_id"
    :headerName "Library ID"
    :minWidth 120
    :filter "agTextColumnFilter"
    :cellRenderer (id-cell-renderer)
    :pinned "left"}
   {:field "project_id" :headerName "Project ID" :filter "agTextColumnFilter"}
   {:field "inferred_species_name" :headerName "Inferred Species" :filter "agTextColumnFilter"}
   (merge numeric-col {:field "inferred_species_genome_size_mb" :headerName "Genome Size (Mb)" :maxWidth 140})
   (merge numeric-col {:field "total_bases" :headerName "Total Bases (Mb)" :maxWidth 140})
   (merge numeric-col {:field "percent_bases_above_q30" :headerName "Bases Above Q30 (%)" :maxWidth 160})
   (merge numeric-col {:field "estimated_depth" :headerName "Est. Depth Coverage" :maxWidth 172})])

(defn library-sequence-qc-table
  "Library sequence QC for the selected run."
  [{:keys [row-data] :as props}]
  [table props
   {:columnDefs library-sequence-qc-table-column-defs
    :rowData row-data
    :getRowId (fn [^js params] (.. params -data -library_id))}])
