/**
 * Proxy del dev server para el E2E LIVE (playwright.live.config.ts). NO se usa en producción.
 *
 * Por qué reescribe `Origin`:
 *   El E2E corre en http://localhost:4300 (el :4200 es del usuario). El perfil `workbench` del
 *   backend (WorkbenchCorsConfiguration) sólo acepta CORS desde http://localhost:4200, así que
 *   cada POST del navegador desde :4300 recibe `403 {"detail":"Invalid CORS request"}` antes de
 *   llegar a la autorización de dominio.
 *
 * Qué hace:
 *   Para las peticiones proxeadas a /api y /lab, reemplaza el header `Origin` por el origen
 *   permitido (http://localhost:4200). Es un artificio del entorno de prueba: el origen real del
 *   navegador es :4300, pero el backend lo ve como si viniera del origen permitido.
 *
 * Qué NO hace:
 *   No toca el backend ni su allowlist de CORS, y no existe en producción: en la plataforma real
 *   el front y la API son mismo origen detrás del API Gateway, sin CORS.
 */
const BACKEND_TARGET = 'http://127.0.0.1:18080';
const ORIGEN_PERMITIDO_BACKEND = 'http://localhost:4200';

const reescribirOrigin = (proxy) => {
  proxy.on('proxyReq', (proxyReq) => {
    proxyReq.setHeader('Origin', ORIGEN_PERMITIDO_BACKEND);
  });
};

const opciones = {
  target: BACKEND_TARGET,
  secure: false,
  changeOrigin: true,
  logLevel: 'debug',
  configure: reescribirOrigin
};

export default {
  '/api': opciones,
  '/lab': opciones
};
