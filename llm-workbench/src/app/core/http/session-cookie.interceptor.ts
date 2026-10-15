import type { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';

import { WorkbenchContextStore } from '../context/workbench-context.store';

/**
 * Habilita el envío de la cookie de sesión de laboratorio (`fu_at`, HttpOnly)
 * en modo `LIVE`. El front nunca lee ni escribe esa cookie y no adjunta
 * cabeceras de identidad: el Gateway la resuelve a partir de la cookie.
 *
 * En `MOCK` no hay Gateway, así que la request no se modifica.
 */
export const sessionCookieInterceptor: HttpInterceptorFn = (req, next) => {
  const store = inject(WorkbenchContextStore);

  if (store.mode() !== 'LIVE') {
    return next(req);
  }

  return next(req.clone({ withCredentials: true }));
};
