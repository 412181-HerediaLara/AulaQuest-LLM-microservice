import {
  ApplicationConfig,
  inject,
  provideAppInitializer,
  provideZonelessChangeDetection
} from '@angular/core';
import { provideHttpClient, withFetch, withInterceptors } from '@angular/common/http';
import { provideRouter, withComponentInputBinding } from '@angular/router';

import { AppearanceService, ThemeService } from '@2026-p4-fe/ui';

import { environment } from '../environments/environment';
import { DATA_SOURCE_MODE } from './core/config/data-source.token';
import { WORKBENCH_HTTP_INTERCEPTORS } from './core/http/problem-detail.interceptor';
import { routes } from './app.routes';

export const appConfig: ApplicationConfig = {
  providers: [
    provideZonelessChangeDetection(),
    provideRouter(routes, withComponentInputBinding()),
    provideHttpClient(withFetch(), withInterceptors([...WORKBENCH_HTTP_INTERCEPTORS])),
    { provide: DATA_SOURCE_MODE, useValue: environment.defaultDataSource },
    // Instantiates the kit's theme/appearance services so `data-theme` and
    // `data-appearance` are applied to <html> on every route.
    provideAppInitializer(() => {
      inject(ThemeService);
      inject(AppearanceService);
    })
  ]
};
