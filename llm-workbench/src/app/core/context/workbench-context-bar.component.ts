import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  untracked
} from '@angular/core';
import { Router } from '@angular/router';

import { GenericBadge, GenericButton, GenericCallout, GenericSelect } from '@2026-p4-fe/ui';

import { DEFAULT_COURSE_COHORTE_ID } from '../config/workbench-config';
import { CourseCohortsService } from '../courses/course-cohorts.service';
import { LabSessionPickerComponent } from '../lab-session/lab-session-picker.component';
import { LabSessionService } from '../lab-session/lab-session.service';
import { WorkbenchContextStore } from './workbench-context.store';

/**
 * Barra de contexto global: conmutador LIVE/MOCK con badge dinámico, selector de
 * sesión de laboratorio y selector de curso/cohorte cargado desde el Gateway.
 * Al cambiar el curso, el `WorkbenchContextStore` lo propaga sin recargar la app.
 */
@Component({
  selector: 'wb-workbench-context-bar',
  imports: [LabSessionPickerComponent, GenericBadge, GenericButton, GenericCallout, GenericSelect],
  templateUrl: './workbench-context-bar.component.html',
  styleUrl: './workbench-context-bar.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class WorkbenchContextBarComponent {
  readonly store = inject(WorkbenchContextStore);
  readonly cohorts = inject(CourseCohortsService);
  readonly session = inject(LabSessionService);
  private readonly router = inject(Router);

  readonly courseOptions = computed(() =>
    this.cohorts.cohorts().map((option) => ({ value: option.courseCohorteId, label: option.label }))
  );

  constructor() {
    if (this.store.isLive()) {
      this.cohorts.load();
    }

    // Al cambiar la persona de la sesión en LIVE, recarga las cohortes del usuario autenticado.
    let lastPersonaId = this.session.personaId();
    effect(() => {
      const status = this.session.status();
      const personaId = this.session.personaId();
      if (personaId === lastPersonaId) {
        return;
      }
      lastPersonaId = personaId;
      if (this.store.isLive() && (status === 'active' || status === 'anonymous')) {
        untracked(() => this.cohorts.reload());
      }
    });

    // Sincroniza la cohorte activa con las disponibles para la sesión
    effect(
      () => {
        const list = this.cohorts.cohorts();
        const current = untracked(() => this.store.courseId());
        if (list.length > 0 && !list.some((c) => c.courseCohorteId === current)) {
          // Prefiere el curso sembrado del Workbench; si el usuario no está en él, el primero.
          const preferred = list.find((c) => c.courseCohorteId === DEFAULT_COURSE_COHORTE_ID) ?? list[0]!;
          this.selectCourse(preferred.courseCohorteId);
        }
      }
    );
  }

  /**
   * Fija el curso en el contexto y, si la pantalla actual lo lleva en la URL
   * (`/calibration/courses/:courseId/...`), reemplaza ese segmento. Sin esto la
   * pantalla seguía operando sobre la cohorte de la URL (la semilla por defecto)
   * y el backend respondía 403 "El actor no pertenece a la cohorte".
   */
  private selectCourse(courseId: string): void {
    if (courseId.trim().length === 0) {
      return;
    }
    this.store.setCourseId(courseId);
    const url = this.router.url;
    const match = /^(\/calibration\/courses\/)([^/?#]+)(.*)$/.exec(url);
    if (match && match[2] !== courseId) {
      void this.router.navigateByUrl(`${match[1]}${courseId}${match[3]}`);
    }
  }

  onToggleMode(): void {
    this.store.toggleMode();
    if (this.store.isLive()) {
      this.cohorts.load();
    }
  }

  onCourseChange(courseId: string): void {
    this.selectCourse(courseId);
  }

  onRetryCohorts(): void {
    this.cohorts.load();
  }
}
