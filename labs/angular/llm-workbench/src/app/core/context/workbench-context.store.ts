import { Injectable, computed, inject, signal } from '@angular/core';

import {
  DATA_SOURCE_MODE,
  isDataSourceMode,
  type DataSourceMode
} from '../config/data-source.token';
import {
  DEFAULT_COURSE_COHORTE_ID,
  DEFAULT_TEACHER_ACTOR_ID
} from '../config/workbench-config';
import type { ProblemDetail } from '../http/problem-detail.model';

/** Modo de fuente de datos conmutable en caliente (`LIVE` | `MOCK`). */
export type WorkbenchMode = DataSourceMode;

/** Claves de `sessionStorage` donde se recuerda el contexto entre recargas. */
export const WORKBENCH_CONTEXT_STORAGE_KEYS = Object.freeze({
  mode: 'wb.context.mode',
  courseId: 'wb.context.courseId',
  actorId: 'wb.context.actorId'
});

function readStored(key: string): string | null {
  try {
    return globalThis.sessionStorage.getItem(key);
  } catch {
    return null;
  }
}

function writeStored(key: string, value: string): void {
  try {
    globalThis.sessionStorage.setItem(key, value);
  } catch {
    // El contexto es best-effort: si el almacenamiento no está disponible, el
    // Workbench sigue operando con el estado en memoria.
  }
}

function removeStored(key: string): void {
  try {
    globalThis.sessionStorage.removeItem(key);
  } catch {
    // Idem writeStored.
  }
}

function resolveMode(stored: string | null, injected: DataSourceMode | null): WorkbenchMode {
  if (isDataSourceMode(stored)) {
    return stored;
  }
  return injected ?? 'LIVE';
}

/**
 * Contexto transversal del Workbench.
 *
 * Concentra el modo de datos, el curso y el actor con los que opera la UI, más
 * las señales de diagnóstico (`activeProblem`, `traceId`) que alimentan el
 * banner RFC 7807. Cualquier componente o interceptor lee y escribe acá, de modo
 * que conmutar modo/curso/actor no requiere rebuild ni recarga.
 */
@Injectable({ providedIn: 'root' })
export class WorkbenchContextStore {
  private readonly injectedMode = inject(DATA_SOURCE_MODE, { optional: true });

  private readonly modeState = signal<WorkbenchMode>(
    resolveMode(readStored(WORKBENCH_CONTEXT_STORAGE_KEYS.mode), this.injectedMode)
  );
  private readonly courseIdState = signal<string>(
    readStored(WORKBENCH_CONTEXT_STORAGE_KEYS.courseId) ?? DEFAULT_COURSE_COHORTE_ID
  );
  private readonly actorIdState = signal<string>(
    readStored(WORKBENCH_CONTEXT_STORAGE_KEYS.actorId) ?? DEFAULT_TEACHER_ACTOR_ID
  );
  private readonly activeProblemState = signal<ProblemDetail | null>(null);
  private readonly traceIdState = signal<string | null>(null);

  /** Modo de datos vigente. */
  readonly mode = this.modeState.asReadonly();
  /** Curso/cohorte sobre el que opera el Workbench. */
  readonly courseId = this.courseIdState.asReadonly();
  /** Docente delegado que firma las operaciones. */
  readonly actorId = this.actorIdState.asReadonly();
  /** Último problema RFC 7807 pendiente de mostrar en el banner. */
  readonly activeProblem = this.activeProblemState.asReadonly();
  /** `traceId` W3C de la sesión de navegación actual. */
  readonly traceId = this.traceIdState.asReadonly();

  /** El Workbench está en modo `MOCK` (fixtures en memoria). */
  readonly isMock = computed(() => this.modeState() === 'MOCK');
  /** El Workbench está en modo `LIVE` (backend real). */
  readonly isLive = computed(() => this.modeState() === 'LIVE');
  /** Hay un problema activo para el banner. */
  readonly hasProblem = computed(() => this.activeProblemState() !== null);

  /** Cambia el modo de datos en caliente y lo recuerda en la sesión. */
  setMode(mode: WorkbenchMode): void {
    this.modeState.set(mode);
    this.activeProblemState.set(null);
    writeStored(WORKBENCH_CONTEXT_STORAGE_KEYS.mode, mode);
  }

  /** Alterna entre `LIVE` y `MOCK`. */
  toggleMode(): void {
    this.setMode(this.modeState() === 'MOCK' ? 'LIVE' : 'MOCK');
  }

  /** Cambia el curso activo (ignora valores vacíos). */
  setCourseId(courseId: string): void {
    const normalized = courseId.trim();
    if (normalized.length === 0) {
      return;
    }
    this.courseIdState.set(normalized);
    writeStored(WORKBENCH_CONTEXT_STORAGE_KEYS.courseId, normalized);
  }

  /** Cambia el actor delegado (ignora valores vacíos). */
  setActorId(actorId: string): void {
    const normalized = actorId.trim();
    if (normalized.length === 0) {
      return;
    }
    this.actorIdState.set(normalized);
    writeStored(WORKBENCH_CONTEXT_STORAGE_KEYS.actorId, normalized);
  }

  /** Registra el `traceId` de la sesión de tracing vigente. */
  setTraceId(traceId: string | null): void {
    this.traceIdState.set(traceId);
  }

  /** Publica un problema RFC 7807 para que lo muestre el banner. */
  setActiveProblem(problem: ProblemDetail | null): void {
    this.activeProblemState.set(problem);
  }

  /** Limpia la alerta activa. */
  clearActiveProblem(): void {
    this.activeProblemState.set(null);
  }

  /** Restaura el contexto a la semilla oficial y olvida lo persistido. */
  reset(): void {
    this.modeState.set(this.injectedMode ?? 'LIVE');
    this.courseIdState.set(DEFAULT_COURSE_COHORTE_ID);
    this.actorIdState.set(DEFAULT_TEACHER_ACTOR_ID);
    this.activeProblemState.set(null);
    this.traceIdState.set(null);
    removeStored(WORKBENCH_CONTEXT_STORAGE_KEYS.mode);
    removeStored(WORKBENCH_CONTEXT_STORAGE_KEYS.courseId);
    removeStored(WORKBENCH_CONTEXT_STORAGE_KEYS.actorId);
  }
}
