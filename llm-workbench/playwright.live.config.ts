import { defineConfig, devices } from '@playwright/test';

/**
 * Configuración de Playwright E2E LIVE para llm-workbench.
 *
 * Corre contra el servidor Angular local en el puerto 4300 con proxy al fake-gateway
 * y stack real en http://127.0.0.1:18080.
 */
export default defineConfig({
  testDir: './e2e',
  testMatch: /lab-live\.spec\.ts$/,
  fullyParallel: false,
  forbidOnly: !!process.env['CI'],
  retries: process.env['CI'] ? 2 : 0,
  workers: 1,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: 'http://localhost:4300',
    trace: 'on-first-retry'
  },
  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'] }
    }
  ],
  webServer: {
    command: 'npx ng serve --port 4300 --proxy-config proxy.lab.conf.mjs',
    url: 'http://localhost:4300',
    reuseExistingServer: false,
    timeout: 120_000
  }
});
