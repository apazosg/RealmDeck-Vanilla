# 010 — Experiencia móvil nativa

**12-12-2026 · Fase 1 cerrada funcionalmente por acuerdo con el usuario.** Las comprobaciones de integración y compatibilidad pendientes pasan a mantenimiento. El [análisis y diseño](design.md) y el [orden de ejecución](tasks.md) corresponden a la primera fase.

| Fase | Resultado |
|---|---|
| 1. Experiencia móvil nativa | Jugar y comunicarse desde la pantalla táctil, sin periféricos ni servicios de IA. |
| 2. Rendimiento y autonomía | En observación: TFG ×2, refresco de pantalla y trazas energéticas. Los ajustes por actividad, carga, login y segundo plano eran una propuesta, no un comportamiento verificado. |
| 3. Asistente IA especializado | Consultar por voz sobre objetos, misiones, NPC y mazmorras usando contexto de juego. No interviene en el envío de chat. |

## Fase 2 — Rendimiento y autonomía

**Implementado:** el menú lateral de Realmdeck reúne en Rendimiento el interruptor de TFG, los objetivos de 30, 45 y 60 FPS visuales y los contadores de originales y visuales. Los ajustes se conservan y se aplican sin reiniciar. El HUD evita consultar métricas ocultas salvo las necesarias para gráficos activos. Véanse [presentación y cadencia](../002-runtime-launch-graphics/spec.md) y [trazas](../006-diagnostics-performance/spec.md).

**Verificado en banco Vulkan sin pantalla:** en dos Mali (MT6895 y MT6991) se probaron cambios en caliente y 240 originales con 239 generados a objetivo 45. **Reportado por el usuario:** fluidez sin artefactos en WoW. Estas observaciones no acreditan ahorro energético, autonomía ni compatibilidad en Adreno.

**Pendiente:** [seguimiento de fase 2](../../TODO.md). Se mantiene TFG ×2 a 45 FPS por defecto. La fase 3 figura como propuesta, no iniciada.

## Punto de partida de la fase 1

**Inspección estática:** Realmdeck `8076cc5` más cambios locales preexistentes. [004](../004-input-controls/spec.md) describe controles genéricos, no una interfaz WoW contextual. [005](../005-addons/spec.md) describe gestión de addons; RealmDeckBridge se instala durante la preparación del juego. [008](../008-ai-assistant/spec.md) documenta el chat con agente; sus requisitos de cuenta, saldo y procesamiento remoto no se trasladan al dictado.

**Evolución local:** el prototipo `/rdvoz` con selector Lua ya no es la ruta del micrófono. El panel Android permite revisar la transcripción y elegir el destino. Quedan pendientes el reconocimiento sin red y la recepción en partida.

## Requisitos y aceptación

| ID | Resultado solicitado | Escenario observable de aceptación |
|---|---|---|
| FR-01 · Dictado | Sustituir el chat IA por voz a texto local, sin cuenta del asistente, créditos ni backend de transcripción. | AC-01: distinguir preparación y escucha real, mostrar resultados parciales si el motor los proporciona y mantener Enviar visible desde el inicio. Con idioma instalado, dictar sin red en el dispositivo y comprobar la transcripción; en partida conectada, sin sesión IA, repetir sin peticiones al asistente. Si faltan permiso, motor o idioma, explicar la causa sin recurrir a la nube. |
| FR-02 · Destino | **Enviar** abre una rejilla adaptable y localizada en Android: Decir, General, Gritar, Hermandad, Grupo, Banda y Susurro. Solo Susurro muestra el campo de personaje. | AC-02: revisar el texto antes de elegir. En horizontal, acceder a todos los canales y volver del campo de susurro sin perder el mensaje. Tocar un canal público o enviar al personaje elegido publica una sola vez; cancelar no envía. Comprobar General al cambiar de zona. Nunca sustituir un destino no disponible por Decir. |
| FR-03 · Contexto | Comunicar mundo activo, ventanas, bolsas, foco de escritura, interacción y edición desde RealmDeckBridge a Android. | AC-03: abrir y cerrar bolsas, chat y editor; observar que los controles se apartan y regresan. En carga, pérdida de señal o recarga de interfaz no se mantiene una acción contextual obsoleta. |
| FR-04 · Multitáctil | Combinar joystick, cámara, toque, arrastre de interfaz y botón contextual. | AC-04: caminar y girar a la vez; soltar un dedo mantiene el otro gesto. Arrastrar un objeto no gira la cámara. Interactuar actúa una vez. Cancelar o perder foco no deja movimiento activo. |
| FR-05 · Entrada | Teclado automático, respuesta háptica y transición automática entre táctil y mando. | AC-05: enfocar y cerrar un campo abre y retira el IME; una pulsación produce una sola respuesta háptica si hay soporte. Conectar y retirar mando durante el movimiento cambia controles sin entradas duplicadas ni retenidas. |
| FR-06 · Habilidades | Consultar el libro, asignar habilidades a la rueda radial y utilizarlas mediante toque. | AC-06: asignar fuera de combate, activar la habilidad elegida en combate cuando sea utilizable y cancelar sin lanzar. La edición no altera acciones protegidas en combate. |
| FR-07 · Interfaz | Adaptar inventario, seguimiento de misiones, ventanas y menús. | AC-07: abrir bolsas, mover un objeto, consultar y seguir una misión y cerrar los paneles sin ratón. Comprobar que no se tapan con el joystick ni bloquean la vuelta al juego. |
| FR-08 · HUD | Editor visual de posición, tamaño y opacidad con perfiles de distribución. | AC-08: ajustar joystick y rueda, guardar dos perfiles, alternarlos y reiniciar. Cada distribución recupera sus valores en Android y WoW; cancelar una edición conserva la anterior. |

**Compatibilidad a comprobar:** mantener entrada clásica y mando existentes. Registrar resultados por cliente, versión Android, GPU/driver y ruta de presentación. El juego sigue necesitando conexión a su servidor. «Local» se refiere al dictado y la selección, no a jugar sin red ni a transmitir audio entre personas.

**RealmDeck Vanilla (012).** The separate `app.realmdeck.vanilla` build extends the mobile experience with the Vanilla touch addon (`Touch.lua`/`Round.lua`), OctoWoW add-on catalog, live-channel/nearby-whisper touch chat, floating strafe joystick with camera sensitivity, bag/long-press/AutoLoot routing, editable HUD components and the D3 profile-4 HUD frame. See [012](../012-realmdeck-vanilla/spec.md) for the implementation baseline and pending device validation.
