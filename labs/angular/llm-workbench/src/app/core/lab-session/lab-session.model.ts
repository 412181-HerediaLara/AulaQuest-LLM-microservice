/**
 * Personas de la sesión de laboratorio.
 *
 * La identidad la resuelve el API Gateway a partir de la cookie `fu_at`
 * (HttpOnly) que emite `POST /lab/login`. El front sólo elige la persona; nunca
 * lee ni escribe la cookie ni envía cabeceras de identidad.
 */
export interface LabPersona {
  readonly id: string;
  readonly label: string;
  readonly roles: readonly string[];
}

export const LAB_PERSONAS: readonly LabPersona[] = Object.freeze([
  { id: 'admin-plataforma', label: 'Admin de plataforma', roles: ['ADMIN'] },
  { id: 'profesor', label: 'Profesor', roles: ['PROFESSOR'] },
  { id: 'gestor-academico', label: 'Gestor académico', roles: ['GESTOR'] },
  { id: 'profesor-solo-lectura', label: 'Profesor (solo lectura)', roles: ['PROFESSOR_READ_ONLY'] }
]);

/** Ruta relativa del fake Gateway de laboratorio (mismo origen que la app). */
export const LAB_SESSION_PATH = '/lab';

export type LabSessionStatus = 'anonymous' | 'loading' | 'active' | 'error';
