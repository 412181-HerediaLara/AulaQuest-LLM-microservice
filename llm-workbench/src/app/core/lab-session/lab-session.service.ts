import { HttpClient, HttpContext, HttpErrorResponse } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';

import { WorkbenchContextStore } from '../context/workbench-context.store';
import { WIRE_CASE_PASSTHROUGH } from '../http/wire-case.interceptor';
import { LAB_PERSONAS, LAB_SESSION_PATH, type LabPersona, type LabSessionStatus } from './lab-session.model';

/** Contrato fijo `{ personaId }`: no se convierte a snake_case. */
const LAB_REQUEST_OPTIONS = {
  withCredentials: true,
  context: new HttpContext().set(WIRE_CASE_PASSTHROUGH, true)
} as const;

/** Clave donde se recuerda la persona elegida para restaurar la sesión al recargar. */
const PERSONA_STORAGE_KEY = 'wb.lab-session.persona';

function readStoredPersonaId(): string | null {
  try {
    return localStorage.getItem(PERSONA_STORAGE_KEY);
  } catch {
    return null;
  }
}

function writeStoredPersonaId(personaId: string | null): void {
  try {
    if (personaId === null) {
      localStorage.removeItem(PERSONA_STORAGE_KEY);
    } else {
      localStorage.setItem(PERSONA_STORAGE_KEY, personaId);
    }
  } catch {
    // Sin almacenamiento disponible: la sesión sigue funcionando, solo no se recuerda.
  }
}

/**
 * Sesión de laboratorio del Workbench.
 *
 * `login` y `logout` llaman al fake Gateway con `withCredentials`: el navegador
 * guarda y reenvía la cookie `fu_at` (HttpOnly). Este servicio no la toca. Las
 * llamadas duplicadas mientras hay una operación en curso se descartan para no
 * disparar requests repetidas.
 */
@Injectable({ providedIn: 'root' })
export class LabSessionService {
  private readonly http = inject(HttpClient);
  private readonly workbenchContext = inject(WorkbenchContextStore);

  private readonly personaState = signal<LabPersona | null>(null);
  private readonly statusState = signal<LabSessionStatus>('anonymous');
  private readonly errorMessageState = signal<string | null>(null);
  private readonly epochState = signal(0);

  /** Persona con la sesión activa, o `null` si no hay sesión de laboratorio. */
  readonly persona = this.personaState.asReadonly();
  readonly status = this.statusState.asReadonly();
  /** Mensaje de error legible para el selector; `null` si no hay error. */
  readonly errorMessage = this.errorMessageState.asReadonly();
  readonly personaId = computed(() => this.personaState()?.id ?? null);
  readonly isLoading = computed(() => this.statusState() === 'loading');
  /**
   * Sube cada vez que la identidad efectiva cambia (login o logout exitosos). El shell lo usa
   * para volver a crear la pantalla activa y que recargue sus datos con el rol nuevo.
   */
  readonly epoch = this.epochState.asReadonly();

  constructor() {
    // La cookie `fu_at` es HttpOnly: la UI no puede saber quién era. Se restaura la persona
    // recordada volviendo a iniciar sesión, lo que además renueva una cookie vencida.
    const stored = readStoredPersonaId();
    if (stored !== null) {
      this.login(stored);
    }
  }

  /** Inicia sesión como la persona indicada. Ignora llamadas mientras hay una en curso. */
  login(personaId: string): void {
    const persona = LAB_PERSONAS.find((candidate) => candidate.id === personaId);
    if (persona === undefined || this.isLoading()) {
      return;
    }
    this.statusState.set('loading');
    this.errorMessageState.set(null);
    this.http
      .post<void>(`${LAB_SESSION_PATH}/login`, { personaId: persona.id }, LAB_REQUEST_OPTIONS)
      .subscribe({
        next: () => {
          this.personaState.set(persona);
          this.statusState.set('active');
          writeStoredPersonaId(persona.id);
          this.identityChanged();
        },
        error: (error: unknown) => this.handleFailure(error, 'No se pudo iniciar la sesión de laboratorio')
      });
  }

  /** Cierra la sesión de laboratorio. Ignora llamadas mientras hay una en curso. */
  logout(): void {
    if (this.isLoading()) {
      return;
    }
    this.statusState.set('loading');
    this.errorMessageState.set(null);
    this.http.post<void>(`${LAB_SESSION_PATH}/logout`, {}, LAB_REQUEST_OPTIONS).subscribe({
      next: () => {
        this.personaState.set(null);
        this.statusState.set('anonymous');
        writeStoredPersonaId(null);
        this.identityChanged();
      },
      error: (error: unknown) => this.handleFailure(error, 'No se pudo cerrar la sesión de laboratorio')
    });
  }

  /** Los errores previos (403/401) eran del actor anterior: se descartan y se pide recargar. */
  private identityChanged(): void {
    this.workbenchContext.clearActiveProblem();
    this.epochState.update((value) => value + 1);
  }

  private handleFailure(error: unknown, fallback: string): void {
    if (error instanceof HttpErrorResponse && error.status === 401) {
      this.personaState.set(null);
      this.statusState.set('anonymous');
      writeStoredPersonaId(null);
      this.errorMessageState.set('La sesión de laboratorio no es válida o expiró. Elegí una persona de nuevo.');
      return;
    }
    this.statusState.set('error');
    this.errorMessageState.set(messageFor(error, fallback));
  }
}

function messageFor(error: unknown, fallback: string): string {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 403) {
      return 'La persona elegida no tiene permiso para esta operación.';
    }
    if (error.status === 503) {
      return 'El Gateway de laboratorio no está disponible. Reintentá en unos minutos.';
    }
  }
  return fallback;
}
