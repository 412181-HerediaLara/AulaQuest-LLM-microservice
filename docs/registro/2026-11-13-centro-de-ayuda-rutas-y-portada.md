# Centro de ayuda: rutas de pantalla, portada del manual y paginado

Fecha: 2026-11-13. Aditivo en los endpoints nuevos; una precondición nueva en la carga del manual. Migración V245.

## Qué cambia
- `GET /help/features` y `/help/features/{n}`: índice y detalle del manual activo, sin modelo. El detalle suma `route`.
- Ruta de pantalla por guía en `llm.help_feature_routes` (V245), con clave `(audience, title_key)`: sobrevive a las
  recargas del manual y a que se renumeren las guías. La clave conserva `+` y `#` (no mezcla «C++» con «C#»).
- Gestión: `GET /help/routes`, `PUT /help/routes/{audience}`, `DELETE /help/routes/{audience}/{n}` y
  `DELETE /help/routes/{audience}?title=` (huérfanas). PUT y DELETE por número piden `manual_version`; si cambió, 409.
- `GET /help/routes` pagina cada tabla en el servidor: `page`/`size` (guías) y `orphans_page`/`orphans_size`.
  Sin parámetros devuelve todo y no trae `items_page` ni `orphans_page`. `size` va de 1 a 200.
- `POST /help/manuals` exige la portada con «MANUAL DE AYUDA PARA ESTUDIANTES / DOCENTES / GESTORES /
  ADMINISTRADORES», de una sola audiencia y la elegida. Un PDF ilegible, sin título o ambiguo responde 400.

## Decisiones
- Las rutas que trae el PDF (`Ruta:`) solo se cargan en manuales de plataforma y no pisan una ruta guardada por API.
- Borrar por título sin ruta guardada responde 404, para que un título mal escrito no pase como borrado.
- La ruta admite solo `[A-Za-z0-9._~/-]`: sin consulta (`?`) ni fragmento (`#`). Aceptarlos exige tocar el CHECK de V245.
- Queda abierto: `save` verifica la versión sin bloquear el manual; si se reemplaza justo después, la ruta queda huérfana.

## Si otra rama toma V245
Renumerar la migración y actualizar los ITs de inventario (`GatewayEconomicUpgradeIT`, `CreditMarketChannelIT`).
