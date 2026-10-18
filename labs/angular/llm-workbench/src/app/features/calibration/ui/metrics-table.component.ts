import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { GenericButtonStyle, GenericCard, GenericCallout, GenericDisclosure, GenericEmptyState } from '@2026-p4-fe/ui';

import { metricKey, type CalibrationMetric, type CalibrationMetricsResponse } from '../models/calibration.models';

/** Umbral PAR-14 del MAE ponderado final. */
export const MAE_THRESHOLD = 5;
/** Umbral PAR-14 del error individual máximo en cualquier dimensión. */
export const MAX_ERROR_THRESHOLD = 10;

const CHART_LABEL_WIDTH = 120;
const CHART_PLOT_WIDTH = 220;
const CHART_BAR_HEIGHT = 16;
const CHART_BAR_GAP = 12;
const CHART_PADDING = 8;
const PASS_COLOR = 'var(--tpi-success)';
const FAIL_COLOR = 'var(--tpi-danger)';

const DIMENSION_LABELS: Readonly<Record<string, string>> = Object.freeze({
  AUTONOMY: 'Autonomía',
  CLARITY: 'Claridad',
  PROGRESSION: 'Progresión',
  COMPLIANCE: 'Cumplimiento',
  EFFICIENCY: 'Eficiencia'
});

const DIMENSION_ORDER: readonly string[] = [
  'AUTONOMY',
  'CLARITY',
  'PROGRESSION',
  'COMPLIANCE',
  'EFFICIENCY'
];

/** Un decimal con coma, o un guion si no hay dato. */
export function formatDecimal(value: number | null): string {
  return value === null ? '—' : value.toLocaleString('es-AR', { maximumFractionDigits: 1 });
}

/** Etiqueta humana de una dimensión de rúbrica (fallback al código crudo). */
export function dimensionLabel(key: string): string {
  return DIMENSION_LABELS[key] ?? key;
}

/** `true` cuando el MAE final cumple el umbral PAR-14 (`<= 5`). */
export function maeQualifies(mae: number | null): boolean {
  return mae !== null && mae <= MAE_THRESHOLD;
}

/** `true` cuando el error individual máximo cumple el umbral PAR-14 (`<= 10`). */
export function maxErrorQualifies(error: number | null): boolean {
  return error !== null && error <= MAX_ERROR_THRESHOLD;
}

export interface MetricRow {
  readonly caseId: string;
  /** Posición del caso en la corrida, desde 1: más legible que su UUID. */
  readonly caseNumber: number;
  readonly subcriterionId: string;
  readonly dimensionLabel: string;
  readonly humanScore: number;
  readonly modelScore: number;
  readonly absoluteError: number;
  readonly threshold: number;
  readonly overThreshold: boolean;
  /** Se puede corregir el puntaje del docente: solo en la rúbrica global, que tiene dimensión. */
  readonly reviewable: boolean;
}

export interface DimensionRow {
  readonly key: string;
  readonly label: string;
  readonly value: number;
  readonly overThreshold: boolean;
}

export interface DimensionBar {
  readonly key: string;
  readonly label: string;
  readonly value: number;
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
  readonly overThreshold: boolean;
  readonly color: string;
}

export interface DimensionChart {
  readonly width: number;
  readonly plotWidth: number;
  readonly height: number;
  readonly thresholdX: number;
  readonly bars: readonly DimensionBar[];
}

function toMetricRow(metric: CalibrationMetric, caseNumber: number): MetricRow {
  const key = metricKey(metric);
  return {
    caseId: metric.caseId,
    caseNumber,
    subcriterionId: key,
    dimensionLabel: dimensionLabel(key),
    humanScore: metric.humanScore,
    modelScore: metric.modelScore,
    absoluteError: metric.absoluteError,
    threshold: metric.threshold,
    overThreshold: metric.absoluteError > metric.threshold,
    reviewable: metric.dimension !== null && metric.dimension !== undefined && metric.dimension !== ''
  };
}

/**
 * Proyecta `dimensionErrors` a filas ordenadas: primero las cinco dimensiones
 * canónicas de la rúbrica, luego cualquier clave adicional emitida por el backend.
 */
export function toDimensionRows(
  errors: Readonly<Record<string, number>> | undefined
): readonly DimensionRow[] {
  if (errors === undefined) {
    return [];
  }
  const known = DIMENSION_ORDER.map((key) => {
    const value = errors[key] ?? 0;
    return { key, label: dimensionLabel(key), value, overThreshold: value > MAX_ERROR_THRESHOLD };
  });
  const extras = Object.entries(errors)
    .filter(([key]) => !DIMENSION_ORDER.includes(key))
    .map(([key, value]) => ({
      key,
      label: dimensionLabel(key),
      value,
      overThreshold: value > MAX_ERROR_THRESHOLD
    }));
  return [...known, ...extras];
}

/**
 * Construye la geometría SVG del gráfico de barras horizontales por dimensión.
 *
 * Función pura: se testea sin renderizar y evita dependencias de charting
 * (Gate G-CHARTS). La línea de referencia marca el umbral individual (`10`).
 */
export function buildDimensionChart(
  rows: readonly DimensionRow[],
  maxValue: number
): DimensionChart {
  const scale = maxValue > 0 ? CHART_PLOT_WIDTH / maxValue : 0;
  const bars: readonly DimensionBar[] = rows.map((row, index) => ({
    key: row.key,
    label: row.label,
    value: row.value,
    x: CHART_LABEL_WIDTH,
    y: CHART_PADDING + index * (CHART_BAR_HEIGHT + CHART_BAR_GAP),
    width: Math.max(0, Math.min(CHART_PLOT_WIDTH, row.value * scale)),
    height: CHART_BAR_HEIGHT,
    overThreshold: row.overThreshold,
    color: row.overThreshold ? FAIL_COLOR : PASS_COLOR
  }));
  const height =
    rows.length === 0
      ? 0
      : CHART_PADDING * 2 +
        rows.length * CHART_BAR_HEIGHT +
        (rows.length - 1) * CHART_BAR_GAP;
  return {
    width: CHART_LABEL_WIDTH + CHART_PLOT_WIDTH + CHART_PADDING,
    plotWidth: CHART_PLOT_WIDTH,
    height,
    thresholdX: CHART_LABEL_WIDTH + Math.min(CHART_PLOT_WIDTH, MAX_ERROR_THRESHOLD * scale),
    bars
  };
}

/**
 * Tabla y visualización SVG nativa de las métricas PAR-14.
 * TODO(ui-kit): GenericChart no permite dibujar la línea de referencia del umbral PAR-14.
 * TODO(ui-kit): GenericTable no ofrece estilo semántico por fila para señalar errores sobre el umbral.
 *
 * Muestra el MAE ponderado final (`≤ 5`), el error individual máximo (`≤ 10`),
 * el error máximo por dimensión y el desglose por caso, y si la corrida califica para
 * activación. Componente presentacional: recibe la respuesta ya resuelta.
 */
@Component({
  selector: 'wb-metrics-table',
  standalone: true,
  imports: [GenericButtonStyle, GenericCard, GenericCallout, GenericDisclosure, GenericEmptyState],
  templateUrl: './metrics-table.component.html',
  styleUrl: './metrics-table.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class MetricsTableComponent {
  readonly metrics = input<CalibrationMetricsResponse | null>(null);
  /** Muestra el botón para corregir un puntaje del docente; lo habilita quien tiene permiso de hacerlo. */
  readonly reviewEnabled = input(false);
  /** El docente pidió revisar el puntaje de una celda en desacuerdo. */
  readonly reviewRequested = output<MetricRow>();

  readonly maeThreshold = MAE_THRESHOLD;
  readonly maxErrorThreshold = MAX_ERROR_THRESHOLD;

  readonly hasMetrics = computed(() => this.metrics() !== null);
  readonly maeFinal = computed<number | null>(() => this.metrics()?.maeFinal ?? null);
  readonly maxIndividualError = computed<number | null>(
    () => this.metrics()?.maxIndividualError ?? null
  );

  readonly rows = computed<readonly MetricRow[]>(() => {
    const caseNumbers = new Map<string, number>();
    return (this.metrics()?.caseMetrics ?? []).map((metric) => {
      if (!caseNumbers.has(metric.caseId)) {
        caseNumbers.set(metric.caseId, caseNumbers.size + 1);
      }
      return toMetricRow(metric, caseNumbers.get(metric.caseId) ?? 0);
    });
  });
  readonly maeText = computed(() => formatDecimal(this.maeFinal()));
  /** Celdas (caso y dimensión) donde el modelo superó el error tolerado, de mayor a menor desvío. */
  readonly disagreements = computed(() =>
    this.rows()
      .filter((row) => row.overThreshold)
      .sort((left, right) => right.absoluteError - left.absoluteError)
  );
  requestReview(row: MetricRow): void {
    this.reviewRequested.emit(row);
  }

  readonly dimensionRows = computed<readonly DimensionRow[]>(() =>
    toDimensionRows(this.metrics()?.dimensionErrors)
  );
  readonly maxDimensionValue = computed(() =>
    this.dimensionRows().reduce((max, row) => Math.max(max, row.value), 0)
  );
  readonly chart = computed(() => buildDimensionChart(this.dimensionRows(), this.maxDimensionValue()));

  readonly maePass = computed(() => maeQualifies(this.maeFinal()));
  readonly maxErrorPass = computed(() => maxErrorQualifies(this.maxIndividualError()));
  readonly qualified = computed(() => this.maePass() && this.maxErrorPass());
  readonly backendPassed = computed(() => this.metrics()?.passed ?? false);
}
