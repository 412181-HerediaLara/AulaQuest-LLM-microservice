import { test, expect, type Page, type Request } from '@playwright/test';

const COHORTS_PATH = '**/api/course/course-cohorts/me';
const LOGIN_PATH = '**/lab/login';
const LOGOUT_PATH = '**/lab/logout';

/** Cuerpo real de `GET /api/course/course-cohorts/me` para el gestor académico (platform-fixtures V2). */
const COHORTS_BODY = [
  {
    id: '00000000-0000-4000-8000-000000000203',
    course_code: 'BDD',
    course_name: 'Bases de datos',
    cohort_name: '2025-2',
    cohort_status: 'CLOSED',
    role: 'GESTOR'
  },
  {
    id: '00000000-0000-4000-8000-000000000201',
    course_code: 'PRG1',
    course_name: 'Programación I',
    cohort_name: '2026-1',
    cohort_status: 'ACTIVE',
    role: 'GESTOR'
  },
  {
    id: '00000000-0000-4000-8000-000000000202',
    course_code: 'PRG1',
    course_name: 'Programación I',
    cohort_name: '2026-2',
    cohort_status: 'ACTIVE',
    role: 'GESTOR'
  }
];

/** Respuesta real de `POST /lab/login` (fake-gateway `LabAuthController.LoginResponse`). */
const LOGIN_BODY = {
  sub: '00000000-0000-4000-8000-000000000002',
  roles: ['PROFESSOR'],
  sid: 'd8e42093-a504-4e1f-9314-6145c518542a'
};

const COHORT_LABELS = ['Bases de datos · 2025-2', 'Programación I · 2026-1', 'Programación I · 2026-2'];

async function forceLiveMode(page: Page): Promise<void> {
  await page.addInitScript(() => {
    window.sessionStorage.setItem('wb.context.mode', 'LIVE');
  });
}

function assertNoIdentityHeaders(request: Request): void {
  const names = Object.keys(request.headers());
  expect(names.filter((name) => name.startsWith('x-') && name !== 'x-request-id')).toEqual([]);
  expect(names).not.toContain('authorization');
}

test.describe('Sesión de laboratorio y carga de cohortes (LIVE, Gateway stubbed)', () => {
  test.beforeEach(async ({ page }) => {
    await forceLiveMode(page);
  });

  test('cambia de persona con POST /lab/login {personaId} sin cabeceras de identidad', async ({ page }) => {
    const loginRequests: Request[] = [];
    await page.route(LOGIN_PATH, async (route) => {
      loginRequests.push(route.request());
      await route.fulfill({ json: LOGIN_BODY });
    });
    await page.route(COHORTS_PATH, (route) => route.fulfill({ json: COHORTS_BODY }));

    await page.goto('/');
    const session = page.getByLabel('Sesión de laboratorio');
    await expect(session).toBeVisible();

    await session.selectOption('profesor');
    await expect(page.getByRole('status')).toHaveCount(0);
    await expect.poll(() => loginRequests.length).toBe(1);

    const request = loginRequests[0]!;
    expect(request.method()).toBe('POST');
    expect(request.postDataJSON()).toEqual({ personaId: 'profesor' });
    assertNoIdentityHeaders(request);

    await session.selectOption('gestor-academico');
    await expect.poll(() => loginRequests.length).toBe(2);
    expect(loginRequests[1]!.postDataJSON()).toEqual({ personaId: 'gestor-academico' });
  });

  test('ofrece las cuatro personas de laboratorio y cierra sesión con POST /lab/logout', async ({ page }) => {
    let logoutCount = 0;
    await page.route(LOGIN_PATH, (route) => route.fulfill({ json: LOGIN_BODY }));
    await page.route(LOGOUT_PATH, async (route) => {
      logoutCount += 1;
      await route.fulfill({ status: 204 });
    });
    await page.route(COHORTS_PATH, (route) => route.fulfill({ json: COHORTS_BODY }));

    await page.goto('/');
    const session = page.getByLabel('Sesión de laboratorio');
    await expect(session.locator('option')).toHaveText([
      'Sin sesión',
      'Admin de plataforma',
      'Profesor',
      'Gestor académico',
      'Profesor (solo lectura)'
    ]);

    await session.selectOption('admin-plataforma');
    await session.selectOption('');
    await expect.poll(() => logoutCount).toBe(1);
  });

  test('carga los cursos desde course-cohorts/me y no muestra la lista constante', async ({ page }) => {
    let cohortRequests = 0;
    await page.route(COHORTS_PATH, async (route) => {
      cohortRequests += 1;
      await route.fulfill({ json: COHORTS_BODY });
    });

    await page.goto('/');
    const course = page.getByLabel('Curso');
    await expect(course.locator('option')).toHaveText(COHORT_LABELS);
    expect(cohortRequests).toBe(1);
  });

  test('503 al cargar cohortes muestra error controlado, la UI responde y reintentar no duplica requests en paralelo', async ({
    page
  }) => {
    let cohortRequests = 0;
    let failNext = true;
    await page.route(COHORTS_PATH, async (route) => {
      cohortRequests += 1;
      if (failNext) {
        failNext = false;
        await route.fulfill({
          status: 503,
          contentType: 'application/problem+json',
          body: JSON.stringify({ type: 'about:blank', title: 'Service Unavailable', status: 503 })
        });
        return;
      }
      await route.fulfill({ json: COHORTS_BODY });
    });
    await page.route(LOGIN_PATH, (route) => route.fulfill({ json: LOGIN_BODY }));

    await page.goto('/');
    await expect(page.getByRole('alert').filter({ hasText: 'No se pudieron cargar los cursos' })).toBeVisible();
    await expect(page.getByLabel('Curso')).toBeDisabled();

    // El selector de sesión sigue usable mientras los cursos están caídos.
    await expect(page.getByLabel('Sesión de laboratorio')).toBeEnabled();

    await page.getByRole('button', { name: 'Reintentar' }).click();
    await expect(page.getByLabel('Curso').locator('option')).toHaveCount(COHORT_LABELS.length);
    expect(cohortRequests).toBe(2);
  });

  test('401 al iniciar sesión muestra mensaje y deja la sesión anónima', async ({ page }) => {
    await page.route(LOGIN_PATH, (route) =>
      route.fulfill({
        status: 401,
        contentType: 'application/problem+json',
        body: JSON.stringify({ type: 'about:blank', title: 'Unauthorized', status: 401 })
      })
    );
    await page.route(COHORTS_PATH, (route) => route.fulfill({ json: COHORTS_BODY }));

    await page.goto('/');
    const session = page.getByLabel('Sesión de laboratorio');
    await session.selectOption('profesor');

    await expect(page.getByRole('alert').filter({ hasText: 'no es válida o expiró' })).toBeVisible();
    await expect(session).toHaveValue('');
    await expect(session).toBeEnabled();
  });

  test('403 al iniciar sesión muestra mensaje de permisos sin congelar el selector', async ({ page }) => {
    await page.route(LOGIN_PATH, (route) => route.fulfill({ status: 403 }));
    await page.route(COHORTS_PATH, (route) => route.fulfill({ json: COHORTS_BODY }));

    await page.goto('/');
    const session = page.getByLabel('Sesión de laboratorio');
    await session.selectOption('profesor-solo-lectura');

    await expect(page.getByRole('alert').filter({ hasText: 'no tiene permiso' })).toBeVisible();
    await expect(session).toBeEnabled();
  });
});
