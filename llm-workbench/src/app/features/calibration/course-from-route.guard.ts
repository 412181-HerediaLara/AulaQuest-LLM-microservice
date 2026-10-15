import { inject } from '@angular/core';
import type { CanActivateChildFn } from '@angular/router';

import { WorkbenchContextStore } from '../../core/context/workbench-context.store';

/**
 * Copia el `:courseId` de la URL (`/calibration/courses/:courseId/...`) al contexto del Workbench
 * antes de que la página cargue sus datos. Sin esto, un deep link usa el curso del contexto (por
 * defecto o el último de la sesión) y las primeras peticiones van a una cohorte distinta de la
 * que indica la URL.
 */
export const courseFromRouteGuard: CanActivateChildFn = (childRoute) => {
  const courseId = childRoute.paramMap.get('courseId');
  if (courseId) {
    inject(WorkbenchContextStore).setCourseId(courseId);
  }
  return true;
};
