import type { AnalysisFile, Settings } from "../api";
import { type Chart, prepareChart, withModelPlacement } from "../chart";
import { type Bar, splitIntoBars } from "./bars";
import { type Section, splitIntoSections } from "./sections";
import { findShapes, type Shape } from "./shapes";
import { confidencePeaks, type InspectedNote, inspectNotes } from "./timing";

/** Everything the viewer shows about one difficulty of a song. */
export interface ChartAnalysis {
  chart: Chart;
  /** The same notes before patterns, snapping and overlap handling. */
  modelChart: Chart;
  confidence: number[];
  notes: InspectedNote[];
  bars: Bar[];
  sections: Section[];
  shapes: Shape[];
}

export function analyseChart(file: AnalysisFile, settings: Settings): ChartAnalysis {
  const chart = prepareChart(file.chart);
  const notes = inspectNotes(chart, file.confidence, settings);
  const bars = splitIntoBars(chart, notes, confidencePeaks(file.confidence, settings));

  return {
    chart,
    modelChart: withModelPlacement(chart, file.model_notes),
    confidence: file.confidence,
    notes,
    bars,
    sections: splitIntoSections(chart, bars),
    shapes: findShapes(chart),
  };
}
