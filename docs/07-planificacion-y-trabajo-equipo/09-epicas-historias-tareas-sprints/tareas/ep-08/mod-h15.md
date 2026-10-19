# Tareas — MOD-H15 · Avisar una posible autolesión aunque no haya IA que modere

> **Historia:** [`../../historias/ep-08/mod-h15.md`](../../historias/ep-08/mod-h15.md) · Disca 6 h.
> Fuente: plan [`20-moderacion-respaldo-sin-ia-plan.md`](../../../../02-arquitectura-y-plataforma/20-moderacion-respaldo-sin-ia-plan.md), tarea 5.
> **Bloqueada** hasta el OK del equipo al cambio de contrato y la firma de chat.

| ✔ | ID | Tarea | h | Responsable | Depende de | Terminada cuando |
|:-:|---|---|--:|---|---|---|
| ⬜ | `H15-01` | `ModerationApiMapper` informa `SELF_HARM` en un `PENDING`; OpenAPI `4.1.0` con ejemplo `pendingSelfHarm` y hash nuevo | 3 | Disca | H14-04 | `ModerationApiMapperTest` y `ModerationContractHashTest` en verde (CA1–CA4, CA6) |
| ⬜ | `H15-02` | Contrato md: fila nueva en §3.3, reglas de `category` y `classifier_used`, nota en §10, decisión D-10 y Anexo F | 2 | Disca | H15-01 | El contrato describe la combinación nueva y el hash coincide con el YAML |
| ⬜ | `H15-03` | Un solo md para chat (G02) con el cambio y lo que tiene que hacer su lado | 1 | Disca | H15-02 | Entregado a G02 (CA5). El interruptor se enciende recién cuando chat despliegue |
