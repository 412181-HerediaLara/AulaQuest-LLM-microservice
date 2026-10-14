import { InjectionToken } from '@angular/core';

/**
 * Modo de fuente de datos del Workbench.
 *
 * - `LIVE`: la aplicación habla con `llm-service` real a través del proxy `/api/llm`.
 * - `MOCK`: la aplicación responde con los fixtures de semilla, sin salir a la red.
 */
export type DataSourceMode = 'LIVE' | 'MOCK';

export const DATA_SOURCE_MODES: readonly DataSourceMode[] = ['LIVE', 'MOCK'];

export function isDataSourceMode(value: unknown): value is DataSourceMode {
  return value === 'LIVE' || value === 'MOCK';
}

export const DATA_SOURCE_MODE = new InjectionToken<DataSourceMode>('DATA_SOURCE_MODE');
