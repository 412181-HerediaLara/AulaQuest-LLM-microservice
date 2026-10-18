/**
 * Marcas para deshacer el escenario «Evaluador caído» si la pestaña se cierra a mitad de camino.
 * Guardan solo ids (deployment original, slot, deployment temporal): nunca claves ni prompts.
 * Cualquier fallo del storage se ignora: sin storage, simplemente no hay recuperación.
 */

/** Prefijo de las marcas en localStorage. */
export const RESTORE_PREFIX = 'evaluador-demo-restore:';
/** Versión del formato; una marca de otra versión se descarta. */
export const RESTORE_VERSION = 2;
/** Una marca ajena más vieja que esto quedó huérfana (más de lo que tarda el escenario). */
export const RESTORE_STALE_MS = 120_000;
/** Modelo fake que responde texto que no es JSON. */
export const INVALID_MODEL = 'fake-evaluator-invalid';

/** Qué hay que deshacer. */
export interface RestoreMark {
  v: number;
  runId: string;
  tab: string;
  at: number;
  original: string;
  slot: number;
  depId: string | null;
}

/** Id de esta pestaña, estable mientras viva. */
export function tabId(): string {
  try {
    let id = sessionStorage.getItem('evaluador-demo-tab');
    if (!id) {
      id = crypto.randomUUID();
      sessionStorage.setItem('evaluador-demo-tab', id);
    }
    return id;
  } catch {
    return crypto.randomUUID();
  }
}

/** Marcas válidas; las de otra versión o ilegibles se borran. */
export function allMarks(): RestoreMark[] {
  const marks: RestoreMark[] = [];
  try {
    const keys: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i);
      if (key && key.startsWith(RESTORE_PREFIX)) {
        keys.push(key);
      }
    }
    for (const key of keys) {
      const mark = readMark(localStorage.getItem(key));
      if (mark) {
        marks.push(mark);
      } else {
        localStorage.removeItem(key);
      }
    }
  } catch {
    // sin storage
  }
  return marks;
}

function readMark(raw: string | null): RestoreMark | null {
  try {
    const value = JSON.parse(raw ?? 'null') as RestoreMark | null;
    return value && value.v === RESTORE_VERSION && value.runId && value.original && value.slot ? value : null;
  } catch {
    return null;
  }
}

/** Guarda o actualiza una marca. */
export function saveMark(mark: RestoreMark): void {
  try {
    localStorage.setItem(RESTORE_PREFIX + mark.runId, JSON.stringify(mark));
  } catch {
    // sin storage
  }
}

/** Borra una marca ya resuelta. */
export function clearMark(runId: string): void {
  try {
    localStorage.removeItem(RESTORE_PREFIX + runId);
  } catch {
    // sin storage
  }
}
