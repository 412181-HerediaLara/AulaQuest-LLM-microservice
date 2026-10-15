import { HttpClient, HttpContext } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';

import { SUPPRESS_PROBLEM_BANNER } from '../http/problem-detail.interceptor';

/** Curso/cohorte al que la sesión de laboratorio tiene acceso. */
export interface CourseCohortOption {
  readonly courseCohorteId: string;
  readonly label: string;
}

/**
 * Forma de cada elemento de `GET /api/course/course-cohorts/me` ya en camelCase
 * (el `wireCaseInterceptor` convierte el snake_case del backend). Ver
 * `CohortResponse` en platform-fixtures: `course_code`, `course_name`,
 * `cohort_name`, `cohort_status`, `role`.
 */
interface CourseCohortWire {
  readonly id: string;
  readonly courseCode: string;
  readonly courseName: string;
  readonly cohortName: string;
  readonly cohortStatus: string;
  readonly role: string;
}

export const COURSE_COHORTS_ME_PATH = '/api/course/course-cohorts/me';

export type CourseCohortsStatus = 'idle' | 'loading' | 'ready' | 'error';

/**
 * Carga los cursos/cohortes de la sesión activa desde el Gateway. Una sola
 * petición en vuelo a la vez: `load` se ignora mientras hay una pendiente; `reload` la reemplaza.
 */
@Injectable({ providedIn: 'root' })
export class CourseCohortsService {
  private readonly http = inject(HttpClient);

  private readonly cohortsState = signal<readonly CourseCohortOption[]>([]);
  private readonly statusState = signal<CourseCohortsStatus>('idle');
  private readonly errorStatusState = signal<number | null>(null);

  readonly cohorts = this.cohortsState.asReadonly();
  readonly status = this.statusState.asReadonly();
  /** Código HTTP del último fallo (401, 403, 503…), o `null`. */
  readonly errorStatus = this.errorStatusState.asReadonly();

  private subscription?: { unsubscribe(): void };

  load(): void {
    if (this.statusState() === 'loading') {
      return;
    }
    this.fetch();
  }

  /**
   * Descarta la carga en vuelo y vuelve a pedir las cohortes: lo usa el cambio de sesión,
   * para que una respuesta de la sesión anterior no pise la de la nueva.
   */
  reload(): void {
    this.subscription?.unsubscribe();
    this.fetch();
  }

  private fetch(): void {
    this.statusState.set('loading');
    this.errorStatusState.set(null);
    this.subscription = this.http
      .get<readonly CourseCohortWire[]>(COURSE_COHORTS_ME_PATH, {
        withCredentials: true,
        context: new HttpContext().set(SUPPRESS_PROBLEM_BANNER, true)
      })
      .subscribe({
        next: (items) => {
          this.cohortsState.set(items.map(toOption));
          this.statusState.set('ready');
        },
        error: (error: { status?: number }) => {
          this.cohortsState.set([]);
          this.errorStatusState.set(typeof error.status === 'number' ? error.status : null);
          this.statusState.set('error');
        }
      });
  }
}

function toOption(item: CourseCohortWire): CourseCohortOption {
  const parts = [item.courseName, item.cohortName].map((part) => part?.trim() ?? '').filter((part) => part.length > 0);
  return {
    courseCohorteId: item.id,
    label: parts.length > 0 ? parts.join(' · ') : item.id
  };
}
