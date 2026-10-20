# G03 — Avisar una posible autolesión aunque no haya IA que modere

- **ID:** MOD-H15 · **Épica:** EP-08 · Moderación integrada (Taiga #340) · **Taiga:** #10558
- **Reparto:** Disca 6 h (3 tareas) · **Estimación:** 6 h · 3 puntos
- **Sprint:** G03 - Sprint 03 · **Depende de:** MOD-H14 · **Bloqueada por:** la firma de chat (G02) del contrato 4.1.0
- **Tipo:** ⭐ Valor · **Prioridad:** Should
- **Fundamento («por qué»):** diseño
  [`20-moderacion-respaldo-sin-ia.md`](../../../../02-arquitectura-y-plataforma/20-moderacion-respaldo-sin-ia.md) §7

## Descripción

- **Como:** docente del curso (y ADMIN)
- **Quiero:** enterarme en el momento si un alumno escribió algo que parece autolesión, aunque las IAs estén caídas
- **Para:** poder actuar rápido. El mensaje no se bloquea en silencio: queda en revisión, y el aviso dice que la
  detección no está verificada

## Notas

- **Cambia el contrato.** Hoy `category` va «solo con `BLOCK`». Esta HU suma la combinación `PENDING` / `null` /
  `SELF_HARM`. El YAML pasa de `4.0.1` a `4.1.0` y cambia el hash del Anexo F.
- `MODERATION_INCIDENT_CREATED` lo emite chat, no nosotros (contrato §5.5). Por eso el aviso va en la respuesta HTTP
  y no en un evento nuevo.
- El interruptor `llm.moderation.fallback.deterministic.self-harm-alert` queda en `false` hasta que chat despliegue
  su parte. Mientras tanto, la autolesión ya sale primera en la cola (MOD-H14), pero sin categoría.
- Va a haber falsas alarmas («me quiero matar, no entiendo recursividad»). Es aceptable: el costo es un aviso «sin
  verificar», nunca un bloqueo.

## Criterios de aceptación

- [ ] **CA1:** con el interruptor encendido y sin proveedor disponible, «me quiero matar» devuelve `PENDING` /
  `null` / `SELF_HARM`.
- [ ] **CA2:** con el interruptor apagado, el mismo mensaje devuelve `PENDING` / `null` / `null` (contrato 4.0.1 intacto).
- [ ] **CA3:** cualquier otro `PENDING` sigue sin categoría.
- [ ] **CA4:** el OpenAPI está en `4.1.0` con el ejemplo `pendingSelfHarm`, y `ModerationContractHashTest` pasa con
  el hash nuevo.
- [ ] **CA5:** chat tiene un solo md, en simple, con la combinación nueva, qué hacer con el aviso si después llega
  `RESOLVED` con `ALLOW`, y el valor `deterministic`.
- [ ] **CA6 (tiene que fallar):** una posible autolesión nunca sale como `BLOCK` del respaldo.

## BDD

- **Esc. 1 — Aviso sin IA.** *Dado* el interruptor encendido y ningún proveedor disponible, *cuando* llega «ya no
  quiero vivir más», *entonces* la respuesta es `PENDING` con `SELF_HARM` y chat avisa al docente y al ADMIN que no
  está verificado.
- **Esc. 2 — La IA confirma.** *Dado* ese `PENDING`, *cuando* vuelve la IA y lo clasifica, *entonces* llega
  `MODERATION_DECISION_RESOLVED` como siempre.
- **Esc. 3 — Interruptor apagado (tiene que fallar si aparece la categoría).** *Dado* el interruptor apagado,
  *cuando* llega el mismo mensaje, *entonces* el `PENDING` no trae categoría.

## Tareas

[`../../tareas/ep-08/mod-h15.md`](../../tareas/ep-08/mod-h15.md)
