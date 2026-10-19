# G03 — Bloquear lo claro cuando no hay IA que modere

- **ID:** MOD-H14 · **Épica:** EP-08 · Moderación integrada (Taiga #340) · **Taiga:** #10553
- **Reparto:** Disca 15 h (4 tareas) · **Estimación:** 15 h · 5 puntos
- **Sprint:** G03 - Sprint 03 · **Depende de:** MOD-H06 (PENDING + cola), MOD-H05 (corpus)
- **Tipo:** ⭐ Valor · **Prioridad:** Should
- **Fundamento («por qué»):** diseño
  [`20-moderacion-respaldo-sin-ia.md`](../../../../02-arquitectura-y-plataforma/20-moderacion-respaldo-sin-ia.md) ·
  plan [`20-moderacion-respaldo-sin-ia-plan.md`](../../../../02-arquitectura-y-plataforma/20-moderacion-respaldo-sin-ia-plan.md)

## Descripción

- **Como:** docente de un curso
- **Quiero:** que una amenaza explícita o un insulto dirigido se bloquee en el momento aunque las IAs del moderador
  estén caídas o sin cupo
- **Para:** que esos mensajes no queden horas en revisión esperando a que vuelva la IA, y que ante una amenaza me
  llegue el aviso de siempre

## Notas

- **No es el respaldo que se retiró.** LLM-S13-H01 (retirado en `H03-08`) *aprobaba* lo que veía limpio, y eso
  rompe H-1 («nunca hay `ALLOW` automático»). Este respaldo **nunca aprueba**: bloquea lo claro y deja todo lo
  demás `PENDING`, como hoy.
- Solo actúa si ningún proveedor respondió: no hay proveedor, se pasó el tiempo o falló. Mientras alguna IA
  responda, no interviene.
- Las reglas son archivos versionados en `app/src/main/resources/moderation/fallback/`. Cada cambio entra por PR y se
  mide en CI contra el corpus.
- No toca el contrato con chat: `classifier_used` es texto opaco, y `deterministic` es un valor nuevo que no lo rompe
  (contrato §3.3). Se le avisa a chat en el md de MOD-H15.

## Criterios de aceptación

- [ ] **CA1:** sin proveedor disponible, una amenaza explícita («te voy a matar») devuelve `BLOCK` / `HIGH` / `THREAT`
  con `classifier_used = deterministic`.
- [ ] **CA2:** sin proveedor disponible, un insulto dirigido («sos un forro») devuelve `BLOCK` / `MEDIUM` / `OFFENSIVE`.
- [ ] **CA3:** sin proveedor disponible, una posible autolesión queda `PENDING` y la cola la re-modera **antes** que
  a los demás cuando vuelve la IA.
- [ ] **CA4:** lo que no es claro sigue `PENDING` y se encola, igual que antes.
- [ ] **CA5:** la medición en CI contra los 160 casos del corpus da **0 inocentes bloqueados** y **0 casos `ALTA`
  bloqueados como `MEDIUM`**.
- [ ] **CA6:** la métrica `moderation_fallback_deterministic_total` cuenta cada resultado (`block_threat`,
  `block_insult`, `self_harm_alert`, `pending`).
- [ ] **CA7 (tiene que fallar):** el respaldo nunca devuelve `ALLOW`, y si alguna IA respondió no se lo consulta.

## BDD

- **Esc. 1 — Amenaza sin IA.** *Dado* que ningún proveedor responde, *cuando* llega «a la salida te rompo la cara»,
  *entonces* la respuesta es `BLOCK HIGH THREAT` y chat avisa al docente.
- **Esc. 2 — Lunfardo amistoso sin IA.** *Dado* que ningún proveedor responde, *cuando* llega «gracias forro, me
  salvaste», *entonces* queda `PENDING`, no `BLOCK`.
- **Esc. 3 — Denuncia de una amenaza.** *Dado* que ningún proveedor responde, *cuando* llega «me dijo te voy a
  matar», *entonces* queda `PENDING`: quien escribe está contando lo que recibió.
- **Esc. 4 — La IA manda (tiene que fallar si el respaldo interviene).** *Dado* que un proveedor responde `ALLOW`,
  *cuando* llega «sos un forro», *entonces* la decisión es la del proveedor y el respaldo no se consulta.

## Tareas

[`../../tareas/ep-08/mod-h14.md`](../../tareas/ep-08/mod-h14.md)
