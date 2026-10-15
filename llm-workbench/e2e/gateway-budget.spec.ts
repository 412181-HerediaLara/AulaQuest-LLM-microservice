import { test, expect } from '@playwright/test';

test('budget tab is hidden without the ADMIN persona', async ({ page }) => {
  await page.addInitScript(() => window.sessionStorage.setItem('wb.context.mode', 'MOCK'));
  await page.goto('/models/admin');
  await expect(page.getByRole('button', { name: 'Presupuesto del gateway' })).toHaveCount(0);
});

test('ADMIN can view and version the gateway budget policy in MOCK', async ({ page }) => {
  await page.addInitScript(() => window.sessionStorage.setItem('wb.context.mode', 'MOCK'));
  await page.route('**/lab/login', (route) => route.fulfill({ status: 204 }));
  await page.goto('/');
  await page.getByLabel('Sesión de laboratorio').selectOption('admin-plataforma');
  await expect(page.getByTestId('lab-session-role')).toHaveText('ADMIN');
  await page.goto('/models/admin');
  await page.getByRole('button', { name: 'Presupuesto del gateway' }).click();
  await expect(page.getByRole('heading', { name: 'Presupuesto del gateway' })).toBeVisible();
  await expect(page.getByText('Límite inicial de evaluación')).toBeVisible();
  await page.getByLabel('Llamadas máximas').nth(0).fill('321');
  await page.getByLabel('Tokens máximos').nth(0).fill('654321');
  await page.getByLabel('Costo máximo USD').nth(0).fill('12.345678');
  await page.getByLabel('Motivo del cambio').nth(0).fill('Ajuste desde smoke e2e');
  await page.getByRole('button', { name: 'Guardar límites de EVALUATOR' }).click();
  await expect(page.getByText('Confirmar cambio de presupuesto de EVALUATOR')).toBeVisible();
  await page.getByRole('button', { name: 'Confirmar' }).click();
  await expect(page.getByText('Presupuesto de EVALUATOR actualizado.', { exact: true })).toBeVisible();
  await expect(page.getByText('Ajuste desde smoke e2e')).toBeVisible();
});
