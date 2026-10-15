import type { DataSourceMode } from '../app/core/config/data-source.token';

export interface WorkbenchEnvironment {
  readonly production: boolean;
  readonly baseUrl: string;
  readonly defaultDataSource: DataSourceMode;
}

export const environment: WorkbenchEnvironment = {
  production: false,
  baseUrl: '/api/llm',
  defaultDataSource: 'LIVE'
};
