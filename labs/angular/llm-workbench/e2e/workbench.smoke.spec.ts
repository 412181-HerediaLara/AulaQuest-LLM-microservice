import { test, expect } from '@playwright/test';

test.describe('Workbench LLM - Smoke Tests', () => {
  test.beforeEach(async ({ page }) => {
    // Configura sessionStorage en MOCK para pruebas deterministas y sin dependencias de backend
    await page.addInitScript(() => {
      window.sessionStorage.setItem('wb.context.mode', 'MOCK');
      window.sessionStorage.setItem('wb.context.courseId', '22222222-2222-2222-2222-222222222222');
      window.sessionStorage.setItem('wb.context.actorId', '11111111-1111-1111-1111-111111111111');
    });
  });

  test('carga el shell principal del workbench con barra de contexto y badge MOCK', async ({ page }) => {
    await page.goto('/');

    // Verifica título o brand del shell
    await expect(page.getByText('Workbench LLM · Calibración y evaluación')).toBeVisible();

    // Verifica que el modo de datos esté activo en MOCK
    const modeBadge = page.locator('wb-workbench-context-bar generic-badge').first();
    await expect(modeBadge).toBeVisible();
    await expect(modeBadge).toHaveText('MOCK');

    // Verifica presencia de navegación principal
    const nav = page.getByRole('navigation', { name: 'Navegación principal del Workbench' }).first();
    await expect(nav).toBeVisible();
  });

  test('navega correctamente por las secciones principales del sidebar (Rúbricas, Skills, Presets, Modelos y Admin)', async ({ page }) => {
    await page.goto('/');

    // 1. Navegación a Rúbricas
    await page.getByRole('link', { name: 'Rúbricas', exact: true }).click();
    await expect(page).toHaveURL(/\/rubrics/);
    await expect(page.getByRole('heading', { level: 2, name: /Rúbricas de Evaluación/i })).toBeVisible();

    // 2. Navegación a Skills
    await page.getByRole('link', { name: 'Skills', exact: true }).click();
    await expect(page).toHaveURL(/\/skills/);
    await expect(page.getByRole('heading', { level: 2, name: /Skills del Evaluador/i })).toBeVisible();

    // 3. Navegación a Presets
    await page.getByRole('link', { name: 'Presets', exact: true }).click();
    await expect(page).toHaveURL(/\/presets/);
    await expect(page.getByRole('heading', { level: 2, name: /Catálogo Comunitario de Presets/i })).toBeVisible();

    // 4. Navegación a Modelos & Shadow
    await page.getByRole('link', { name: 'Modelos y Shadow', exact: true }).click();
    await expect(page).toHaveURL(/\/models/);
    await expect(page.getByRole('heading', { level: 2, name: /Modelos y Modo Shadow/i })).toBeVisible();

    // 5. Navegación a Admin Calibración & Auditoría desde Modelos
    const adminLink = page.getByRole('button', { name: /Admin Calibración & Auditoría/i });
    await expect(adminLink).toBeVisible();
    await adminLink.click();
    await expect(page).toHaveURL(/\/models\/admin/);
    await expect(page.getByRole('heading', { level: 2, name: /Administración de Calibración & Auditoría/i })).toBeVisible();
  });

  test('catálogo de skills lista las capacidades de prueba en modo mock', async ({ page }) => {
    await page.goto('/skills');

    // En modo mock, fixtures.skills.ts define MOCK_EVALUATOR_SKILLS:
    // 'Revisión Pedagógica de Código' y 'Control Estricto de Límites'
    const catalogCards = page.locator('.skill-card');
    await expect(catalogCards.first()).toBeVisible();

    await expect(page.getByText('Revisión Pedagógica de Código')).toBeVisible();
    await expect(page.getByText('Control Estricto de Límites')).toBeVisible();

    // Filtros por tags en el catálogo mock
    await expect(page.getByLabel('Filtrar por etiqueta')).toBeVisible();
  });

  test('catálogo de rúbricas lista los registros de prueba en modo mock', async ({ page }) => {
    await page.goto('/rubrics');

    // En modo mock, fixtures.rubrics.ts define 'Exigente' y 'Normal'
    const rubricCards = page.locator('.rubric-card');
    await expect(rubricCards.first()).toBeVisible();

    await expect(page.getByText('Exigente')).toBeVisible();
    await expect(page.getByText('Normal')).toBeVisible();
  });
});
