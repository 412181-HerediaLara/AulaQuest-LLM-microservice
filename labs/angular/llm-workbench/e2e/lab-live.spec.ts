import { test, expect } from '@playwright/test';

test.describe('Workbench LLM - Live Backend E2E (Stack Real)', () => {
  test.beforeEach(async ({ page }) => {
    // Garantiza que el Workbench arranque en modo LIVE consumiendo los endpoints reales del API Gateway
    // Se ejecuta en cada navegación, pero sólo limpia el contexto la PRIMERA vez de la sesión de
    // prueba. Si limpiara siempre, un deep link (p. ej. /calibration/courses/<id>/history) perdería
    // la cohorte/actor elegidos y la app caería a los valores por defecto (otra cohorte → 403).
    await page.addInitScript(() => {
      try {
        if (window.sessionStorage.getItem('wb.e2e.initialized') === '1') return;
        window.sessionStorage.setItem('wb.context.mode', 'LIVE');
        window.sessionStorage.removeItem('wb.context.courseId');
        window.sessionStorage.removeItem('wb.context.actorId');
        window.sessionStorage.setItem('wb.e2e.initialized', '1');
      } catch {
        // sessionStorage no disponible: el contexto queda en su valor por defecto.
      }
    });
  });

  test('(a) Cambio de sesión por la UI entre las 4 personas y verificación de cohortes reales y rol mostrado', async ({ page }) => {
    await page.goto('/');

    const sessionSelect = page.getByLabel('Sesión de laboratorio');
    await expect(sessionSelect).toBeVisible();

    const roleBadge = page.getByTestId('lab-session-role');
    const courseSelect = page.getByLabel('Curso');

    // 1. Iniciar sesión como 'admin-plataforma'
    await sessionSelect.selectOption('admin-plataforma');
    await expect(roleBadge).toHaveText('ADMIN');
    // Admin no tiene asignación en /api/course/course-cohorts/me -> options vacías
    await expect(courseSelect.locator('option')).toHaveCount(0);

    // 2. Iniciar sesión como 'profesor'
    await sessionSelect.selectOption('profesor');
    await expect(roleBadge).toHaveText('PROFESSOR');
    // Profesor tiene asignada la cohorte PRG1 2026-1
    await expect(courseSelect.locator('option')).toHaveCount(1);
    await expect(courseSelect.locator('option').first()).toContainText('Programación I · 2026-1');

    // 3. Iniciar sesión como 'gestor-academico'
    await sessionSelect.selectOption('gestor-academico');
    await expect(roleBadge).toHaveText('GESTOR');
    // Gestor tiene 3 cohortes: BDD 2025-2, PRG1 2026-1, PRG1 2026-2
    await expect(courseSelect.locator('option')).toHaveCount(3);
    await expect(courseSelect.locator('option').nth(0)).toContainText('Bases de datos · 2025-2');
    await expect(courseSelect.locator('option').nth(1)).toContainText('Programación I · 2026-1');
    await expect(courseSelect.locator('option').nth(2)).toContainText('Programación I · 2026-2');

    // 4. Iniciar sesión como 'profesor-solo-lectura'
    await sessionSelect.selectOption('profesor-solo-lectura');
    await expect(roleBadge).toHaveText('PROFESSOR_READ_ONLY');
    // Profesor solo lectura tiene asignada PRG1 2026-1
    await expect(courseSelect.locator('option')).toHaveCount(1);
    await expect(courseSelect.locator('option').first()).toContainText('Programación I · 2026-1');
  });

  test('(b) Como profesor: listar golden sets y crear un golden set draft con éxito vía UI (con limpieza)', async ({ page }) => {
    await page.goto('/');

    // Iniciar sesión como profesor
    const sessionSelect = page.getByLabel('Sesión de laboratorio');
    await sessionSelect.selectOption('profesor');
    await expect(page.getByTestId('lab-session-role')).toHaveText('PROFESSOR');

    // Navegar a Golden Sets
    await page.getByRole('link', { name: 'Golden Sets', exact: true }).click();
    await expect(page).toHaveURL(/\/golden-sets/);
    await expect(page.getByRole('heading', { level: 2, name: /Golden Sets del Curso/i })).toBeVisible();

    // Comprobar que el listado carga datos reales (smoke-w9 o tarjetas existentes)
    await expect(page.locator('.set-card').first()).toBeVisible();

    // Crear un nuevo borrador mediante el flujo visual de la UI
    const uniqueDraftName = `e2e-live-test-${Date.now()}`;
    await page.getByRole('button', { name: '+ Nuevo Borrador de Golden Set' }).click();

    const input = page.getByPlaceholder(/Nombre del Golden Set/i);
    await expect(input).toBeVisible();
    await input.fill(uniqueDraftName);

    await page.getByRole('button', { name: 'Crear Borrador' }).click();

    // La creación exitosa redirige al editor del golden set: /golden-sets/:id
    await expect(page).toHaveURL(/\/golden-sets\/[0-9a-f-]{36}/);
    await expect(page.getByRole('heading', { level: 2, name: new RegExp(uniqueDraftName, 'i') })).toBeVisible();

    // Extraer el draft ID de la URL para realizar limpieza determinista (borrado)
    const url = page.url();
    const draftIdMatch = url.match(/\/golden-sets\/([0-9a-f-]{36})/);
    expect(draftIdMatch).toBeTruthy();
    const draftId = draftIdMatch![1];
    const cohortId = '00000000-0000-4000-8000-000000000201';

    try {
      // El borrador recién creado aparece en el listado del curso
      await page.getByRole('link', { name: 'Golden Sets', exact: true }).click();
      await expect(page.getByRole('heading', { level: 2, name: /Golden Sets del Curso/i })).toBeVisible();
      await expect(page.locator('.set-card', { hasText: uniqueDraftName })).toBeVisible();
    } finally {
      // Limpieza: DELETE /api/llm/courses/{cohortId}/golden-sets/{draftId}
      const deleteRes = await page.request.delete(`/api/llm/courses/${cohortId}/golden-sets/${draftId}`);
      expect([200, 204]).toContain(deleteRes.status());
    }
  });

  test('(c1) Como profesor-solo-lectura: LISTAR golden sets funciona (200 con cohorte real)', async ({ page }) => {
    await page.goto('/');

    // Iniciar sesión como profesor-solo-lectura
    const sessionSelect = page.getByLabel('Sesión de laboratorio');
    await sessionSelect.selectOption('profesor-solo-lectura');
    await expect(page.getByTestId('lab-session-role')).toHaveText('PROFESSOR_READ_ONLY');

    // Navegar a Golden Sets
    await page.getByRole('link', { name: 'Golden Sets', exact: true }).click();
    await expect(page).toHaveURL(/\/golden-sets/);
    await expect(page.getByRole('heading', { level: 2, name: /Golden Sets del Curso/i })).toBeVisible();

    // Listar funciona (200 OK): las tarjetas de los sets existentes son visibles
    await expect(page.locator('.set-card').first()).toBeVisible();

  });

  // El 403 de dominio llega al navegador porque el proxy de prueba (proxy.lab.conf.mjs) reescribe
  // Origin a http://localhost:4200, el origen que el perfil `workbench` permite. Sin esa
  // reescritura el backend responde `403 "Invalid CORS request"` antes de la autorización.
  test('(c2) Como profesor-solo-lectura: CREAR golden set muestra error 403 controlado sin congelar la UI', async ({ page }) => {
    await page.goto('/');
    await page.getByLabel('Sesión de laboratorio').selectOption('profesor-solo-lectura');
    await expect(page.getByTestId('lab-session-role')).toHaveText('PROFESSOR_READ_ONLY');
    await page.getByRole('link', { name: 'Golden Sets', exact: true }).click();
    await expect(page.getByRole('heading', { level: 2, name: /Golden Sets del Curso/i })).toBeVisible();

    // Contar peticiones POST para verificar que no se duplica la llamada
    let postCallCount = 0;
    page.on('request', (req) => {
      if (req.method() === 'POST' && req.url().includes('/golden-sets')) {
        postCallCount++;
      }
    });

    // Intentar crear un borrador
    const forbiddenName = `e2e-live-forbidden-${Date.now()}`;
    await page.getByRole('button', { name: '+ Nuevo Borrador de Golden Set' }).click();

    const input = page.getByPlaceholder(/Nombre del Golden Set/i);
    await input.fill(forbiddenName);

    const createBtn = page.getByRole('button', { name: 'Crear Borrador' });
    await createBtn.click();

    // Verifica que se muestra el banner de error controlado RFC 7807 (403)
    const problemBanner = page.locator('.wb-problem-banner');
    await expect(problemBanner).toBeVisible();
    await expect(problemBanner).toContainText('403');
    await expect(problemBanner).toContainText('El actor no tiene permisos de escritura en este curso');

    // La UI no se congela: la URL sigue siendo /golden-sets, el botón sigue interactivo y se puede cancelar o reintentar
    await expect(page).toHaveURL(/\/golden-sets$/);
    const cancelBtn = page.getByRole('button', { name: 'Cancelar' });
    await expect(cancelBtn).toBeEnabled();
    await cancelBtn.click();
    await expect(page.getByPlaceholder(/Nombre del Golden Set/i)).toBeHidden();

    // Comprobar que no hubo peticiones duplicadas
    expect(postCallCount).toBe(1);
  });

  test('(d) Como admin: pantalla de uso del gateway responde sin error de autorización; como profesor muestra 403 controlado', async ({ page }) => {
    await page.goto('/');

    // 1. Sesión como admin-plataforma
    const sessionSelect = page.getByLabel('Sesión de laboratorio');
    await sessionSelect.selectOption('admin-plataforma');
    await expect(page.getByTestId('lab-session-role')).toHaveText('ADMIN');

    // Navegar a Modelos -> Admin Calibración & Auditoría
    await page.getByRole('link', { name: 'Modelos y Shadow', exact: true }).click();
    await page.getByRole('button', { name: /Admin Calibración & Auditoría/i }).click();
    await expect(page).toHaveURL(/\/models\/admin/);

    // Abrir la pestaña ⚡ Gateway Usage
    await page.getByRole('button', { name: /Gateway Usage/i }).click();

    // Verifica que la tabla de presupuestos/cuotas cargó exitosamente sin error de autorización
    await expect(page.getByText('Estado de Cuotas Diarias (Budgets)')).toBeVisible();
    await expect(page.getByText('TUTOR')).toBeVisible();
    await expect(page.getByText('EVALUATOR')).toBeVisible();

    // 2. Cambiar de sesión a profesor
    await sessionSelect.selectOption('profesor');
    await expect(page.getByTestId('lab-session-role')).toHaveText('PROFESSOR');

    // Cambiar de pestaña y volver a Gateway Usage para forzar la recarga como profesor
    await page.getByRole('button', { name: /Calibración Institucional/i }).click();
    await page.getByRole('button', { name: /Gateway Usage/i }).click();

    // Como profesor, GET /api/llm/admin/gateway/usage devuelve 403 Forbidden ("Rol requerido ausente")
    // Se muestra el banner controlado RFC 7807 o el mensaje de error de la página
    const errorAlert = page.locator('.wb-problem-banner, .alert-error');
    await expect(errorAlert.first()).toBeVisible();
    await expect(errorAlert.first()).toContainText(/403|Rol requerido ausente/i);
  });

  test('(e) Sin sesión (logout): una petición a endpoint protegido muestra 401 controlado y la UI no queda en blanco', async ({ page }) => {
    await page.goto('/');

    const sessionSelect = page.getByLabel('Sesión de laboratorio');
    // Asegurar logout ("Sin sesión")
    await sessionSelect.selectOption('');

    // Navegar a una pantalla protegida como /golden-sets
    await page.getByRole('link', { name: 'Golden Sets', exact: true }).click();
    await expect(page).toHaveURL(/\/golden-sets/);

    // La UI no queda en blanco: el shell, el encabezado y el sidebar se mantienen renderizados
    await expect(page.getByText('Workbench LLM · Calibración y evaluación')).toBeVisible();
    await expect(page.getByRole('heading', { level: 2, name: /Golden Sets del Curso/i })).toBeVisible();

    // El interceptor captura el 401 ("Falta credencial: fu_at o Bearer M2M") y proyecta el ProblemBanner
    const problemBanner = page.locator('.wb-problem-banner');
    await expect(problemBanner).toBeVisible();
    await expect(problemBanner).toContainText('401');
    await expect(problemBanner).toContainText(/Falta credencial/i);

    // El banner se puede cerrar sin romper la aplicación
    await page.getByRole('button', { name: 'Cerrar' }).click();
    await expect(problemBanner).toBeHidden();
  });

  test('(f) Resiliencia 503: simula 503 SOLO en este caso sobre una llamada a /api/llm/... y verifica mensaje controlado y reintento', async ({ page }) => {
    // Iniciar como profesor
    await page.goto('/');
    const sessionSelect = page.getByLabel('Sesión de laboratorio');
    await sessionSelect.selectOption('profesor');
    await expect(page.getByTestId('lab-session-role')).toHaveText('PROFESSOR');

    let intercept503 = true;
    await page.route('**/api/llm/courses/**/calibration-history*', async (route) => {
      if (intercept503) {
        await route.fulfill({
          status: 503,
          contentType: 'application/problem+json',
          body: JSON.stringify({
            status: 503,
            title: 'Service Unavailable',
            detail: 'El servicio de calibración está temporalmente inaccesible por sobrecarga.',
            code: 'GENERIC_ERROR'
          })
        });
      } else {
        await route.continue();
      }
    });

    // Historial de corridas del curso real (GET /calibration-history). `/calibration` a secas
    // redirige al wizard, que no consulta el historial; por eso se navega directo a /history.
    await page.goto('/calibration/courses/00000000-0000-4000-8000-000000000201/history');
    await expect(page).toHaveURL(/\/calibration\/courses\/[0-9a-f-]{36}\/history/);

    // Verifica que se muestra el ProblemBanner con el error 503 y el mensaje de sobrecarga
    const problemBanner = page.locator('.wb-problem-banner');
    await expect(problemBanner.first()).toBeVisible();
    await expect(problemBanner.first()).toContainText('503');
    await expect(problemBanner.first()).toContainText('El servicio de calibración está temporalmente inaccesible por sobrecarga');

    // Desactivar el 503 simulado para probar el reintento exitoso
    intercept503 = false;

    // Presionar el botón "Refrescar" para reintentar la operación
    const refreshBtn = page.getByRole('button', { name: 'Refrescar' });
    await expect(refreshBtn).toBeVisible();
    await refreshBtn.click();

    // Al reintentar con éxito, el historial responde 200 OK y la vista muestra el contenido normal
    await expect(page.locator('.wb-runs-list__title')).toBeVisible();
    // Hay dos empty-states en la página (corridas y grupos de estabilidad): se acota por texto.
    await expect(page.locator('generic-empty-state', { hasText: 'Sin corridas' })).toBeVisible();
  });

  test('(g) Como profesor: la pantalla jerárquica lista TODOS los desafíos que LLM pide a Desafíos y permite elegir uno', async ({ page }) => {
    const cohortId = '00000000-0000-4000-8000-000000000201';
    // El stack del laboratorio no trae una calibración global activa (precondición D-07 de la pantalla):
    // se simula solo ese dato. La lista de desafíos NO se intercepta: viaja por el fake-gateway real.
    await page.route('**/active-calibration', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          courseId: cohortId,
          calibrationRunId: '00000000-0000-4000-8000-0000000000c1',
          runId: '00000000-0000-4000-8000-0000000000c1',
          activatedAt: '2026-10-10T12:00:00Z'
        })
      })
    );

    await page.goto('/');
    await page.getByLabel('Sesión de laboratorio').selectOption('profesor');
    await expect(page.getByTestId('lab-session-role')).toHaveText('PROFESSOR');

    // Navegación dentro de la app (no deep link): conserva la sesión y la cohorte elegidas.
    await page.getByRole('link', { name: /Calibración$/ }).first().click();
    await page.getByRole('link', { name: /Subcalibración Jerárquica/ }).click();

    const items = page.locator('.wb-hierarchical__challenge');
    await expect(items).toHaveCount(5);
    await expect(items.nth(0)).toContainText('Calculadora de promedios');
    await expect(items.nth(0)).toContainText('PUBLISHED');
    await expect(items.nth(3)).toContainText('DRAFT');
    await expect(items.nth(4)).toContainText('ARCHIVED');

    // Elegir un desafío (aunque no esté calibrado ni publicado) abre su panel de overlay.
    await items.nth(3).locator('button').click();
    await expect(page.locator('.wb-hierarchical__detail-header h2')).toHaveText('Juego de adivinanza');
  });

  test('(h) Si Desafíos no está disponible, la pantalla jerárquica muestra el error 503 y no se congela', async ({ page }) => {
    const cohortId = '00000000-0000-4000-8000-000000000201';
    await page.route('**/active-calibration', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          courseId: cohortId,
          calibrationRunId: '00000000-0000-4000-8000-0000000000c1',
          runId: '00000000-0000-4000-8000-0000000000c1',
          activatedAt: '2026-10-10T12:00:00Z'
        })
      })
    );
    await page.route('**/challenges', (route) =>
      route.fulfill({
        status: 503,
        contentType: 'application/problem+json',
        body: JSON.stringify({
          type: 'about:blank',
          title: 'Service Unavailable',
          status: 503,
          detail: 'Desafíos no está disponible'
        })
      })
    );

    await page.goto('/');
    await page.getByLabel('Sesión de laboratorio').selectOption('profesor');
    // Navegación dentro de la app (no deep link): conserva la sesión y la cohorte elegidas.
    await page.getByRole('link', { name: /Calibración$/ }).first().click();
    await page.getByRole('link', { name: /Subcalibración Jerárquica/ }).click();

    await expect(page.locator('.wb-hierarchical__error')).toContainText('Desafíos no está disponible');
    await expect(page.locator('.wb-hierarchical__challenge')).toHaveCount(0);
  });
});
