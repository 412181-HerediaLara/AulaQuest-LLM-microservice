import { defineConfig, devices } from '@playwright/test';

/**
 * Configuración de Playwright E2E para llm-workbench.
 *
 * Corre contra el servidor Angular local sirviendo la app en modo MOCK (fixtures en memoria)
 * o LIVE según configuración, sin requerir servicios externos para smoke tests.
 */
/**
 * Puerto del dev server del E2E. Por defecto 4200; con WB_E2E_PORT=4300 no reutiliza el
 * `ng serve` del puerto 4200 (que puede ser de otra persona/sesión).
 */
const port = process.env['WB_E2E_PORT'] ?? '4200';

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  forbidOnly: !!process.env['CI'],
  retries: process.env['CI'] ? 2 : 0,
  workers: 1,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: `http://localhost:${port}`,
    trace: 'on-first-retry'
  },
  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'] }
    }
  ],
  webServer: {
    command: `npx ng serve --port ${port}`,
    url: `http://localhost:${port}`,
    reuseExistingServer: false,
    timeout: 120_000
  }
});
