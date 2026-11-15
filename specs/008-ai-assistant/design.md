# Diseño de 008 — Asistente IA

## Enfoque y componentes

La capacidad está repartida entre UI Android, entrega de acciones al XServer y API/backend; las fuentes reales están en [spec](spec.md). Los requisitos FR-01–FR-03 viven en `AssistantScreen.kt`, `AssistantModels.kt`, `AssistantClient.kt` y los handlers de cuenta/auth/créditos. FR-04–FR-05 y FR-10/FR-12 residen en `services/backend/src/assistant.ts`. `AssistantOverlay.kt` captura/coordina presentación y reproducción; `AssistantStreamingAudio.kt` es el sink PCM; `AssistantGameInput.kt` entrega únicamente acciones estructuradas y controla el CLIPBOARD X11 privado (FR-06–FR-11). Se conserva la separación entre credenciales del juego y cuenta Supabase.

La propiedad Gradle `assistantEnabled` genera `BuildConfig.ASSISTANT_ENABLED` (por defecto `true`). En `false`, el launcher no compone los botones de acceso y el overlay retorna sin UI; en `true`, el acceso launcher sigue disponible para cambiar la preferencia, y el overlay solo se compone cuando `AssistantSettings.enabled` está activo. No se modifica ni elimina la preferencia persistida al cambiar de APK.

El flujo de request existente es: autenticación → reservar estimación por `requestId`/huella → transcribir → clasificar → investigar si pregunta/navegación → (TTS solo si VOICE y respuesta) → liquidar coste real y guardar respuesta. La estimación no es un tope de liquidación: la RPC serializa por usuario y exige saldo suficiente una vez descontadas otras reservas activas. Si falla la validación, la transacción no deja débito/estado parcial; error libera reserva y resultado ya completado se sirve desde caché. No se introduce API o bandera de streaming: `Accept` selecciona NDJSON únicamente para VOICE. El stream puede emitir PCM mientras sigue la síntesis; resultado terminal espera liquidación.

## Modelos, contratos e integraciones

- HTTP: `/api/assistant/auth`, `/account`, `/requests`; cliente Bearer de Supabase. `/requests` acepta `requestId`, `responseMode`, audio y duración; respuesta JSON habitual para rutas no progresivas y NDJSON para voz progresiva. Error posterior a PCM es `{type:"error",error:<código>}`. En stream, el terminal envuelve el sobre habitual y retira `result.audio`; persistencia/cache conserva respuesta completa WAV.
- Proveedores: `gpt-transcribe`; `gpt-6-luna` Responses API para clasificar y responder con `web_search`, ambas con `reasoning.effort: none`; `gpt-realtime-2.1-mini` Realtime solo para síntesis en VOICE. No TTS ni coste de síntesis en TEXT. Instrucciones compactas conservan reglas de idioma, argumentos, fuentes, intención y navegación.
- Persistencia: esquema Supabase `wowforeverassistant`; ledger de créditos, requests idempotentes y RPC transaccionales de inicio/completar/fallar. Asignación manual por CLI registra importe, tipo de cambio, fecha y referencia; Stripe sigue aplazado. Regla decidida: 60 % de importe EUR como presupuesto de coste OpenAI; no es precio/coste medido.
- Juego: resultados `send_chat`, `game_command`, `add_waypoint` o `answer`; Android valida catálogo y arma el comando. Chat utiliza selección X11 privada UTF8, no WinHandler UDP ARM64. TomTom recibe `/tomtomway #UiMapID x y name`; éxito local acredita entrega al puente, no el efecto del addon/juego.
- Audio: `AssistantClient` parsea ambos formatos y cancela el `Call`; `AssistantStreamingAudio` recibe PCM16LE mono 24 kHz en callback de IO y encola thread-safe. Los eventos UI se publican en Main. Guardas de generación/sesión impiden audio/acciones tardías; cancelación/cierre detiene el sink. Fallback JSON/WAV permanece para respuestas no streaming.
- Métricas de backend registran fases realmente ejecutadas, total, resultado y uso disponible. Tiempo al primer PCM del proveedor se diferencia de la primera escritura HTTP. No miden grabación Android ni audio oído.

## Seguridad, rendimiento y compatibilidad

El token de sesión autoriza acciones de cuenta/solicitud; las RPC de saldo/request se reservan a `service_role`. La base impone serialización transaccional/idempotencia del saldo y caché. No se cambian credenciales de juego ni se añaden permisos/confirmaciones de acción. La mejora de rendimiento es emisión PCM progresiva y medición, no un objetivo de latencia garantizado. El cliente continúa admitiendo JSON y WAV y los consumidores no VOICE no necesitan NDJSON. No se verificó reproducción en hardware.

## Verificación y límites

| Aceptación | Comprobación registrada | Límite |
|---|---|---|
| AC-01 | Inspección de cliente/RPC y prueba focalizada PostgreSQL de liquidación, insuficiencia, rollback, idempotencia y attempt obsoleto; producción confirmó `reservation-exceeded` en el incidente y readback confirmó definición/ACL de la RPC corregida | Falta una solicitud autenticada exitosa posterior a la corrección y el recorrido integral |
| AC-02 | Typecheck/build backend y sonda temporal de proveedores simulados | No calidad/latencia real de Luna con instrucciones compactas |
| AC-03 | Pruebas existentes temporales/revisión estática de estado y callbacks | Sin verificación en dispositivo de la revisión del APK ni entrega real dentro del juego |
| AC-04 | Sondas de contrato/clasificación y revisión de catálogo/validación | Sin ejecución de comandos o navegación en Forever |
| AC-05 | Sonda backend simulada, cinco pruebas Android focalizadas y `assembleModernDebug` | Sin reproducción perceptiva ni medición de extremo a extremo |
| AC-06 | Builds default y `-PassistantEnabled=false`; lectura de `BuildConfig.ASSISTANT_ENABLED` y revisión estática de condiciones launcher/overlay | Sin validación visual en dispositivo |

La evidencia exacta y las revisiones correspondientes se registran en [tasks](tasks.md) y en la sección de evidencias de [spec](spec.md). Las pruebas temporales citadas no añaden dependencias ni archivos al repositorio.
