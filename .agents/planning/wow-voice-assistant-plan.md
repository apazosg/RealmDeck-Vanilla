# Plan del asistente de voz para WoW Forever

Fecha: 13 de noviembre de 2026.

**Plan histórico:** actualizado tras integrar el asistente inicial en `main` (`48d1d2e`), desplegar aquel backend y formalizar la documentación SDD. La referencia mantenible es [008 — Asistente IA](../../specs/008-ai-assistant/spec.md), con diseño, tareas y evidencias, incluida la evolución posterior al chat de voz con contexto social. Las afirmaciones de despliegue y ausencia de contexto de partida que siguen pertenecen a la etapa aquí registrada, no verifican el despliegue ni el funcionamiento en juego del cambio actual.

Estado: implementación Android local y backend desplegado en producción; la validación integral dentro del juego está pendiente. Las pruebas locales anteriores incluyeron OpenAI y Supabase reales. El usuario ha decidido usar OpenAI, poder elegir entre TTS y burbuja de texto, recibir respuestas en el idioma de cada pregunta y reunir la configuración, el inicio de sesión y la activación del asistente en un apartado específico del launcher, separado de los ajustes normales. Supabase está configurado en el proyecto global `pelele`, con los datos de esta aplicación en `wowforeverassistant`. La primera etapa usa autorización mediante crédito asignado manualmente en BBDD, con medición del consumo de la cuenta del usuario; Stripe queda aplazado. La regla elegida es que 5 € de recarga permitan hasta 3 € de coste de OpenAI. TomTom dispone de la integración local de la fase 2, pendiente de ensayo dentro de Forever. Los apartados 4 y 5 distinguen la evidencia local, el despliegue comprobado y la validación dentro del juego todavía pendiente.

La base actual es **OpenAI + Supabase**, con crédito manual y **Stripe Checkout aplazado**, con **TomTom como integración local de la fase 2**. El asistente responde preguntas mediante fuentes externas y permite dictar mensajes al chat, sin leer el contexto de la partida. Desde la fase 1, el usuario elige si recibe las respuestas mediante **voz TTS o burbuja de texto**, siempre en el idioma en el que pregunta.

## 1. Tecnología y pagos

| Componente | Propuesta |
|---|---|
| Voz a texto | OpenAI **`gpt-transcribe`** |
| Interpretación y respuestas | **`gpt-6-luna`** mediante Responses API, como modelo inicial económico |
| Búsqueda de información | Herramienta **`web_search`** de OpenAI |
| Voz de respuesta (TTS) | OpenAI **`gpt-realtime-2.1-mini`**, mediante Realtime API. Solo se utiliza al elegir el modo de voz |
| Cuenta del asistente | **Supabase Auth**, con código enviado por correo |
| Saldos y consumo | PostgreSQL de Supabase |
| Recargas | **Asignación manual en BBDD** inicialmente; Stripe Checkout aplazado |

Los modelos propuestos están documentados a la fecha de consulta; su calidad con nombres de personajes y términos de WoW se comprobaría durante la implementación.

La documentación consultada el 14 de noviembre de 2026 anuncia la retirada de `tts-1`, `tts-1-hd` y `gpt-4o-mini-tts` el 6 de enero de 2027 y recomienda migrar a Realtime API con `gpt-realtime-2.1-mini`, no al endpoint `/v1/audio/speech`. La integración Realtime ya está implementada y se comprobó mediante transcripción automática de una respuesta breve en inglés; quedan pendientes la escucha perceptiva y su reproducción en Android.

### Por qué Stripe en lugar de Ko-fi

| Alternativa | Encaje |
|---|---|
| **Stripe Checkout — recomendación técnica** | Permite asociar cada pago directamente con nuestra cuenta de usuario, acreditar créditos mediante webhooks y gestionar devoluciones. No dependemos de que coincidan dos correos. |
| **Lemon Squeezy** | Alternativa interesante si queremos que actúe como vendedor legal —*Merchant of Record*— y gestione IVA/impuestos sobre ventas. Requiere comprobar aceptación del producto, disponibilidad y comisiones. |
| **Ko-fi** | Encaja mejor para aportaciones de apoyo. Puede alimentar créditos, pero su integración es menos completa para convertirlo en la facturación principal del servicio. |

La propuesta es usar **recargas de créditos**, sin suscripción ni renovación automática en la primera versión. Si simplificar la gestión fiscal internacional pesa más que controlar directamente los pagos, la alternativa recomendada es Lemon Squeezy.

## 2. Fase 1: voz, chat y consultas

### Paso 1 — Comprobar la entrada al juego y el micrófono

Resolver primero las incertidumbres localizadas:

- Introducir texto con tildes, ñ y nombres de personajes.
- Abrir y enviar mensajes con el chat inicialmente abierto o cerrado.
- Comprobar el puente de portapapeles existente antes de modificar la inyección de teclado.
- Coordinar la grabación con el micrófono que ya utiliza el contenedor.
- Evitar que pulsar el asistente también pulse dentro de WoW.

**Resultado esperado:** envío correcto al canal solicitado, sin leer el estado del juego ni exigir que el usuario abra previamente el chat. Esto todavía necesita pruebas reales.

### Paso 2 — Cuenta y créditos

Implementar una cuenta independiente de Battle.net y Classic Forever, gestionada desde el apartado **Asistente IA** del launcher:

- Inicio de sesión por correo y cierre de sesión.
- Saldo visible.
- Botón de recarga.
- Registro de pagos y consumos.

El backend será la autoridad sobre el saldo. PostgreSQL mantendrá los pagos, movimientos y solicitudes del asistente, con operaciones transaccionales para que dos peticiones simultáneas no gasten el mismo crédito.

### Paso 3 — Backend con OpenAI

Flujo propuesto:

```text
Audio + sesión + identificador de solicitud + modo de respuesta elegido
    → comprobar cuenta y reservar créditos
    → transcribir con OpenAI conservando el idioma original
    → identificar intención
        ├─ enviar mensaje → acción estructurada
        ├─ ejecutar comando del catálogo → acción estructurada o aviso de objetivo/susurro
        └─ pregunta → buscar información → respuesta con fuentes en el idioma de la pregunta
            ├─ modo texto → burbuja
            └─ modo voz → sintetizar y reproducir progresivamente esa respuesta mediante TTS
    → liquidar consumo y liberar la reserva sobrante
```

Separar la identificación de intención de la búsqueda: **dictar un mensaje, ejecutar un comando o indicar que debe marcarse un jugador no necesita consultar internet**.

El contrato hacia Android incluye estos resultados:

- `send_chat`: canal y texto; los susurros se limitan a responder con `/r`, sin destinatario resuelto por el asistente.
- `game_command`: `command` como identificador canónico del catálogo, sin barra, y `argument` opcional. Android construye el comando. `duel` e `invite` solo se ejecutan sin argumento; las peticiones con nombre producen `answer` indicando que debe marcarse al jugador. No se resuelve ni se selecciona automáticamente ese nombre.
- `answer`: respuesta, idioma y fuentes citadas; audio progresivo cuando se haya elegido TTS, o WAV completo en la respuesta JSON compatible y en la caché idempotente.

Android construirá los comandos del juego; el modelo no devolverá secuencias de teclas ni comandos arbitrarios.

#### Idioma de las respuestas

- Detectar el idioma de cada pregunta, no fijarlo por el idioma del dispositivo, la cuenta o la primera consulta de la sesión.
- Transcribir sin traducir automáticamente a español o inglés.
- Generar la respuesta en el idioma de la pregunta, aunque las fuentes consultadas estén en otro idioma.
- Aplicar la misma regla a la burbuja y al TTS. La voz debe verbalizar la respuesta generada en ese idioma, no generar una respuesta distinta.
- Permitir cambiar de idioma entre preguntas de la misma sesión. Los nombres propios de WoW en otro idioma no deben cambiar por sí solos el idioma de la respuesta.

#### Comportamiento del chat

- Grupo: grupo actual.
- General: fijo en `/1`, por decisión del usuario. Android construye `/1 <mensaje>` sin pedir ni guardar un número de canal en la configuración.
- Nuevos susurros: no se inician. Ante una petición de susurrar a alguien, responder en el idioma de la petición que el asistente solo puede responder a susurros, no iniciar otros nuevos; no ejecutar `/w` ni sustituirlo automáticamente por `/r`.
- Respuesta a susurro: `/r`, que responde al último remitente **en el momento del envío**.
- Si una petición de respuesta nombra un destinatario, no se descarta ese nombre para enviarla por `/r` a otra persona: se explica que solo puede responder al último susurro, sin elegir destinatario por nombre ni iniciar uno nuevo.
- Banda y hermandad: siguiendo el mismo mecanismo.

Los mensajes se enviarán directamente, sin confirmación adicional.

#### Catálogo inicial de comandos por voz

**Implementado en local:** clasificación de peticiones de comandos del juego, además del dictado de mensajes y las preguntas, mediante el nuevo resultado `game_command`. Se conserva este catálogo inicial de 27 comandos; su disponibilidad y comportamiento en el cliente Forever quedan pendientes de comprobación dentro del juego.

`<argumento>` indica un argumento necesario y `[argumento]` uno opcional.

| Grupo | Comando | Ejemplo de petición por voz |
|---|---|---|
| Postura | `/sit` | «Siéntate». |
| Postura | `/kneel` | «Arrodíllate». |
| Postura | `/sleep` | «Túmbate a dormir». |
| Gesto | `/dance` | «Baila». |
| Gesto | `/wave` | «Saluda». |
| Gesto | `/salute` | «Haz un saludo militar». |
| Gesto | `/bow` | «Haz una reverencia». |
| Gesto | `/cheer` | «Anima». |
| Gesto | `/laugh` | «Ríete». |
| Gesto | `/thank` | «Da las gracias». |
| JcJ | `/pvp` | «Alterna el modo JcJ». |
| JcJ | `/duel` | «Lanza un duelo» o «reta a duelo», sobre el objetivo marcado. |
| JcJ | `/yield` | «Ríndete en el duelo». |
| Objetivo | `/target <nombre>` | «Selecciona a Dani». |
| Objetivo | `/follow [personaje]` | «Sigue a Dani» o «Sigue al objetivo». |
| Objetivo | `/assist [personaje]` | «Asiste a Dani» o «Asiste al objetivo». |
| Grupo | `/invite` | «Invita al grupo» o «invita al objetivo», sobre el jugador marcado. |
| Grupo | `/uninvite <personaje>` | «Expulsa a Dani del grupo». |
| Grupo | `/readycheck` | «Comprueba si el grupo está listo». |
| Dados | `/roll [mínimo-máximo]` | «Tira dados de uno a cien». |
| Montura | `/dismount` | «Desmonta». |
| Montura | `/mountspecial` | «Haz la animación especial de la montura». |
| Estado | `/afk [mensaje]` | «Pon ausente: vuelvo en cinco minutos». |
| Estado | `/dnd [mensaje]` | «Pon no molestar: estoy en mazmorra». |
| Interfaz | `/reload` | «Recarga la interfaz». |
| Información | `/played` | «Muestra mi tiempo jugado». |
| Información | `/who [filtro]` | «Busca al jugador Dani». |

La detección reconocerá la intención expresada en lenguaje natural y sus variantes, sin exigir pronunciar la barra, el comando inglés ni una frase literal del catálogo. Por ejemplo, «lanza un duelo» y «reta a duelo» producirán `/duel`, usando el objetivo actual del juego. Por decisión del usuario, «reta a Dani a un duelo» no producirá `/duel Dani`: responderá que debe marcar primero al jugador al que quiere retar. Igual con «invita a Dani»: debe marcar primero al jugador que quiere invitar; «invita al grupo» enviará `/invite` al objetivo actual. No se lee el estado del juego ni se busca o selecciona automáticamente a Dani. Si no se dicta un nombre, no se exigirá proporcionarlo para enviar `/duel` o `/invite`.

El uso de `/invite` sin nombre sobre el objetivo seleccionado está contrastado en el [código de la interfaz de WoW](https://github.com/Gethe/wow-ui-source/blob/live/Interface/AddOns/Blizzard_ChatFrameBase/Mainline/SlashCommandsOverrides.lua): `SLASH_COMMAND.INVITE` obtiene `GetUnitName("target", true)` cuando no recibe argumento. Es evidencia estática del comportamiento de WoW, no una prueba ejecutada en Forever.

Los avisos de duelo, invitación y nuevos susurros son respuestas privadas normales: texto o TTS según la configuración, en el idioma de la petición y sin búsqueda web. No añaden un diálogo de confirmación ni bloquean los comandos sin nombre. El backend conserva el nombre dictado al clasificar para poder aplicar estas decisiones; no lo descarta convirtiendo silenciosamente una orden por nombre en una acción sobre el objetivo actual. Android tampoco ejecutará una respuesta de API que intente `/duel <nombre>`, `/invite <nombre>` o iniciar un susurro.

La detección distinguirá una orden de una pregunta: «Ejecuta /sit» solicita la acción; «¿Qué hace /sit?» solicita información. Los nombres, mensajes y rangos dictados son argumentos del comando, no texto para enviar a un canal. `/pvp` se describe como alternancia: sin leer el estado del juego no se presupone que el personaje tenga JcJ activado o desactivado. El envío de una orden no añadirá confirmaciones.

**Evidencia local de esta ampliación:**

- Backend: `npm run typecheck` y `npm run build` correctos. La sonda temporal con respuestas simuladas del proveedor comprobó los 27 tokens, preservación del rango de `/roll`, rechazo de argumentos de tipo inválido, guías para duelo/invitación con nombre y susurros, conservación del reply sin destinatario, comandos sin búsqueda y preguntas con investigación. Un reply con nombre tampoco se convierte silenciosamente en `/r`. Sonda y logs: `/tmp/opencode/wow-assistant-commands-backend/`.
- Android: dos pruebas JVM con transporte simulado, sin fallos, para catálogo, argumentos Unicode, formas que no deben ejecutarse y entrega de `game_command` con un solo Enter tras la lectura UTF-8 simulada. Comando: `JAVA_TOOL_OPTIONS=-XX:-TieredCompilation ./gradlew -I /tmp/opencode/wow-assistant-chat-repair-probe/init.gradle :app:testModernDebugUnitTest --tests 'app.gamenative.ui.screen.wow.assistant.ProbeTest.gameCommand*'`. El init temporal solo añade fuentes a `test`, no al APK.
- `JAVA_TOOL_OPTIONS=-XX:-TieredCompilation ./gradlew assembleModernDebug`: **BUILD SUCCESSFUL**. APK: `app/build/outputs/apk/modern/debug/app-modern-debug.apk`. Logs de compilación y pruebas: `/tmp/opencode/wow-assistant-game-command-probe/`.
- Límites: no se comprobó esta clasificación con el proveedor real ni se ejecutaron comandos dentro de Forever. En esta ampliación no se instaló el APK ni se desplegó el backend.

### Paso 4 — Búsqueda de conocimiento

Usar `web_search` de OpenAI, priorizando:

1. Blizzard para anuncios, cambios y sistemas oficiales.
2. Wowhead Forever y Method para guías y ubicaciones.
3. Otras fuentes específicas de Forever cuando aporten información contrastable.

La respuesta es privada y se entrega en el modo elegido por el usuario. En modo texto aparece en una burbuja sobre la partida **con citas pulsables**, como requiere la integración de búsqueda de OpenAI. En modo TTS se reproduce por voz y las fuentes siguen accesibles en el panel del asistente, sin mostrar automáticamente una burbuja con la respuesta.

Conservar la distinción entre información de lanzamiento, beta y datos heredados de Classic. Si una ubicación no está confirmada, la respuesta lo indicará en vez de inventarla.

No hace falta comenzar con entrenamiento propio, una base vectorial ni una copia de las webs.

#### Brevedad y tiempo de espera

- Responder directamente, por defecto en 1–3 frases cortas, normalmente menos de 60 palabras, sin introducciones ni información no solicitada. Ampliar solo si la petición pide expresamente detalle. La misma respuesta breve se usa en texto y TTS, sin recortarla después.
- El clasificador solo devuelve la intención de las preguntas, no una primera respuesta que luego se vuelve a generar tras buscar. Los mensajes dictados conservan su texto completo.
- Conservar los modelos elegidos y la búsqueda con fuentes. Por petición posterior del usuario, usar `reasoning.effort: none` tanto al clasificar como al investigar; sustituye el ajuste anterior `none`/`low`. Compactar las instrucciones sin eliminar reglas de intención, idioma, nombres, fuentes o comprobaciones de TomTom. No cambiar el cobro.

#### Voz progresiva y medición de peticiones

Cambio solicitado: optimizar el flujo **voz → texto → Luna → texto a voz**, omitiendo el último paso en modo texto, y medir las peticiones desde el backend.

| Criterio | Resultado requerido |
|---|---|
| VOZ-01 | Conservar `gpt-transcribe`, `gpt-6-luna` y `gpt-realtime-2.1-mini`. Texto no genera ni cobra síntesis; chat, comandos y navegación mantienen su entrega existente. |
| VOZ-02 | Empezar a reproducir PCM conforme llega, sin esperar a que termine la síntesis. No duplicar audio ni reproducir respuestas de una petición invalidada. Conservar reintentos e idempotencia. |
| VOZ-03 | Reducir instrucciones y usar esfuerzo `none` en ambas llamadas de Luna sin perder fuentes, argumentos dictados ni las reglas de acciones y navegación. |
| VOZ-04 | Registrar duración total, etapas y tiempo hasta el primer audio emitido por el servidor; distinguir peticiones completadas, caché y fallos, sin llamadas adicionales al proveedor. |

Diseño mínimo del transporte:

- Mismo `POST /api/assistant/requests`, cuerpo y autorización. Voz solicita `Accept: application/x-ndjson`; texto conserva JSON. No hay un ajuste de streaming adicional.
- La respuesta progresiva comienza al llegar el primer fragmento TTS: líneas `{"type":"audio","data":"<base64>"}` con PCM16LE mono a 24 kHz. Android lo reproduce fuera del hilo de UI.
- Tras liquidar la petición llega `{"type":"result","response":<sobre habitual>}`, sin repetir `result.audio`. La caché conserva el WAV completo. Acciones, caché y respuestas anteriores al primer audio conservan JSON; el cliente admite ambos formatos.
- Un fallo posterior al primer fragmento termina con `{"type":"error","error":"<código>"}`. Interrumpir o invalidar una petición detiene su reproducción; los fragmentos nunca ejecutan acciones del juego.
- Los logs estructurados del backend permiten correlacionar por `requestId` los tiempos de autorización, reserva, transcripción, clasificación, investigación, síntesis y liquidación. En los logs de Vercel se pueden localizar por `assistant_request_metrics`; incluyen `mode`, `result` (`completed`, `cached` o `failed`), `totalMs` y las duraciones de las etapas ejecutadas.
- `firstPcmFromRequestMs` / `firstPcmSinceSpeechMs` miden el primer PCM recibido de Realtime; `firstEmissionFromRequestMs` / `firstEmissionSinceSpeechMs`, el primer fragmento escrito al stream HTTP. Se distinguen recepción y emisión, desde la petición y desde la síntesis. Los campos de emisión no aparecen en JSON o caché. También se registra el uso de tokens, búsquedas y segundos de entrada ya disponible, sin llamadas adicionales. Ninguno equivale a medir cuándo el usuario oye el audio.

Tareas de este cambio:

| Tarea | Archivos / responsabilidad | Criterios | Estado |
|---|---|---|---|
| Backend: streaming, instrucciones y medición | `services/backend/src/assistant.ts` | VOZ-01 a VOZ-04 | Verificado localmente y desplegado en producción; smoke HTTP y métricas comprobados. |
| Android: lectura y reproducción progresivas | `AssistantClient.kt`, `AssistantModels.kt`, `AssistantOverlay.kt` y helper de audio | VOZ-01, VOZ-02 | Verificado localmente: cinco pruebas focalizadas y APK; pendiente audio en dispositivo. |
| Integración y revisión | Contrato de ambos extremos y este plan | VOZ-01 a VOZ-04 | Contrato y revisiones independientes verificados localmente, backend publicado; consulta real completa y latencia extremo a extremo pendientes. |

### Paso 5 — Interfaz Android

#### Launcher: apartado propio «Asistente IA»

Crear una entrada propia **Asistente IA** en el launcher, separada de los ajustes normales. El apartado estará visible y accesible desde el principio, sin necesitar iniciar sesión ni abrir el juego.

Reunir en ese apartado:

- Activar o desactivar el asistente de IA.
- Iniciar o cerrar sesión en la cuenta del asistente y consultar su estado.
- Elegir **Voz IA (TTS) / Burbuja de texto** como modo de respuesta.
- Consultar el saldo de créditos y acceder a las recargas.

Guardar la activación y el modo de respuesta para no tener que configurarlos en cada consulta. El usuario podrá cambiar esas preferencias antes de iniciar sesión o de tener saldo. Desactivar el asistente impedirá que su control de micrófono capture audio o inicie peticiones a OpenAI, sin afectar al micrófono del juego.

La configuración y la gestión de cuenta y créditos no se mezclarán con los ajustes normales ni se duplicarán como formularios dentro de la partida.

El apartado tendrá una presentación compacta y moderna, con ancho y altura contenidos, textos breves y bloques de cuenta, saldo y configuración agrupados. Mantendrá el estilo oscuro y dorado del juego y los controles principales visibles, sin relegarlos detrás de un historial largo.

#### Partida: uso del asistente

En `XServerScreen.kt`, aplicar la configuración elegida en el launcher y mantener únicamente los controles de uso y las respuestas:

- Botón del asistente con el avatar de robot, para usar el micrófono, siempre visible e independiente de mostrar u ocultar controles. Empieza en la esquina inferior derecha y se puede mover arrastrándolo, sin salir del área visible.
- Un toque inicia la escucha, sin mantener pulsado. Al terminar de hablar, el audio se envía automáticamente; no se envía el silencio inicial. Arrastrar solo mueve el botón y el cierre durante la escucha cancela sin enviar.
- Durante la captura real, mostrar una animación inequívoca de escucha con micrófono y «Escuchando…». Después, mostrar un icono de carga mientras se genera la respuesta.
- El cierre funciona también durante el procesamiento y la entrega: cancela la operación local, evita acciones tardías y permite iniciar otra petición. Si la entrega falla, debe terminar la carga y aparecer un error recuperable, sin quedar bloqueado indefinidamente.
- El dictado al chat debe abrir la entrada del juego, introducir el canal solicitado y el texto completo conservando Unicode, y enviarlo; liberar la UI y ofrecer «Reintentar» no resuelve un transporte que no entrega nunca. La corrección no añadirá confirmaciones ni exigirá TomTom para enviar mensajes.
- En modo texto, abrir automáticamente una ventana de chat semitransparente con la respuesta privada sobre la partida, cierre, desplazamiento si hace falta y fuentes pulsables.
- En modo voz, mostrar un icono de voz mientras se reproduce automáticamente el TTS, en el idioma de la pregunta y sin exigir abrir una burbuja ni confirmar la reproducción. El icono refleja la reproducción real, no la mera recepción del audio.
- Mantener las fuentes consultables desde el panel del asistente en ambos modos.
- El panel se abre junto al asistente y sigue su posición, ajustándose al espacio disponible. En modo voz es mucho más pequeño, solo con el estado y los controles necesarios; no ocupa casi toda la pantalla. Usa el marco dorado y los colores oscuros del juego.

El botón seguirá visible si el asistente está desactivado o no hay sesión o saldo, indicando ese estado y remitiendo al apartado **Asistente IA** del launcher para la acción correspondiente. Las respuestas tardías no actuarán sobre una partida que ya se haya cerrado, incluida la reproducción TTS. La elección de voz o texto afecta a las respuestas del asistente, no al envío directo de mensajes al chat.

**Transporte del dictado en ARM64:** el helper guest `winhandler.exe` no se arranca para el ejecutable ARM64, por lo que el asistente no debe esperar su `INIT` ni enviar el texto por su UDP. El texto se publica como `CLIPBOARD` privada del XServer, sin compartir el portapapeles Android ni instalar otro helper. Se implementa la conversión X11 de `TARGETS` y `UTF8_STRING`, con propiedad y `SelectionNotify` estándar, conservando el contenido Unicode.

La secuencia abre el chat y pega el comando del canal. Como Wine puede conservar texto anterior y actualizar la selección mediante sondeo, cada lectura de `TARGETS` permite repetir el pegado mientras la entrega siga activa; Enter se envía solo después de servir la lectura completa de la propiedad UTF-8 actual. Las lecturas se vinculan a esa entrega y los callbacks comprueban que la petición y la sesión siguen vigentes, evitando Enter tras cancelar o recibir una lectura obsoleta. La finalización debe ser única, también ante errores de teclado en callbacks asíncronos, y retirar los callbacks de esa generación sin afectar a otra entrega. La verificación local debe distinguir compilación, pruebas con lecturas simuladas y envío efectivo dentro de WoW.

#### Avatar compartido

Usar una única imagen de un robot alineado con el estilo de WoW Forever tanto en el botón del asistente como en la burbuja de texto del overlay. El recurso `wow_ai_assistant_robot`, en `app/src/main/res/drawable-nodpi/`, representa un compañero mecánico de ingeniería gnómica, con metales cálidos y detalles arcanos. Debe tener fondo transparente y una silueta legible a tamaño de botón. Reutilizar el mismo recurso en ambos lugares, sin generar variantes independientes.

La lógica nueva quedaría en un módulo de asistente; no se mezclaría con el login del juego.

### Paso 6 — Recargas y contabilidad

La primera etapa no necesita Stripe: el crédito asignado manualmente en BBDD autoriza el uso de la cuenta y el consumo se descuenta del saldo existente. Se medirá el uso con la cuenta del usuario para ajustar límites útiles, sin registrar las asignaciones de prueba como pagos de Stripe.

La cuenta inicial es `adrianpazosg@gmail.com`. Las recargas se aplican mediante `npm run assistant:credit -- EMAIL EUROS`, desde `services/backend/`, sin exigir un inicio de sesión previo del destinatario. El comando obtiene el cambio EUR/USD del BCE, aplica el 60 % al presupuesto del proveedor y deja el importe nominal, el presupuesto, el cambio y su fecha asociados a la asignación manual. No envía correos ni representa un cobro.

Cada ejecución crea una nueva asignación. Para reintentar la misma, se conserva `--reference REF`: una referencia ya aplicada no vuelve a sumar saldo. Si no está disponible el BCE, `--eur-usd RATE` permite indicar el cambio manualmente y registra la fecha del día. La CLI usa la configuración local ignorada del backend; no imprime las claves.

Junto al saldo de **Asistente IA** se mostrará una barra de uso dorada con los porcentajes consumido y disponible. La base es el crédito neto total asignado a la cuenta; las recargas aumentan esa base, no borran el consumo histórico. Sin crédito asignado, ambos porcentajes son 0 %. Las fechas de pagos y consumos se presentan como `dd/MM/yyyy HH:mm`, en la zona horaria local del dispositivo. No se añaden campos al contrato HTTP: el saldo y todos los movimientos existentes permiten calcularlos.

Cuando se retome Stripe:

1. El usuario elige una recarga desde el apartado **Asistente IA** del launcher.
2. Nuestro backend crea Checkout vinculado a su identidad autenticada.
3. Se abre la página de pago alojada por Stripe.
4. Un webhook con firma verificada confirma el pago.
5. Una transacción acredita el saldo una sola vez.

No se concederán créditos solo por volver a la aplicación: Stripe documenta que el pago puede completarse de forma diferida y que los eventos pueden repetirse.

Las solicitudes del asistente también tendrán identificadores para evitar dobles cargos y la ejecución repetida de un mismo resultado.

## 3. Cómo calcular los créditos

**Regla decidida por el usuario:** una recarga de **5 €** concede créditos para consumir como máximo **3 € de coste de OpenAI** (60 %). Los **2 € restantes** representan un 40 % sobre la venta antes de infraestructura, comisiones, impuestos y otros gastos. No es un margen del 60 % ni una equivalencia de 5 € de venta con 5 € de consumo. Como OpenAI factura en USD, la asignación manual debe dejar identificados el tipo de cambio usado y los créditos equivalentes al presupuesto de coste, sin confundirlo con el precio de venta.

La unidad interna se mantiene en **1 crédito = 0,000001 USD de coste estimado**. La asignación se redondea hacia abajo: `floor(importeEUR × 0,60 × USDporEUR × 1.000.000)`. El [cambio diario del BCE](https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml) consultado el 14 de noviembre de 2026 corresponde al 13 de noviembre: **1 EUR = 1,1052 USD**. Con ese cambio, 5 € nominales equivalen a **3.315.600 créditos**, que cubren 3,3156 USD de coste estimado, no un pago de esa cantidad.

Los costes del proveedor que descuentan créditos son:

- Audio transcrito.
- Tokens de interpretación y respuesta.
- Búsquedas realizadas.
- Síntesis de voz, únicamente cuando el usuario haya elegido TTS. En modo burbuja no se genera ni se cobra audio TTS.

Como referencia, las [tarifas oficiales consultadas](https://developers.openai.com/api/docs/pricing) el 13 de noviembre de 2026 indican:

| Concepto | Precio API |
|---|---:|
| `gpt-transcribe` | 0,0045 USD/minuto |
| `gpt-6-luna` | 0,10 USD/millón de tokens de entrada; 0,50 USD/millón de salida |
| Búsqueda web | 0,01 USD por llamada, más los tokens correspondientes |

**Son costes del proveedor, no precios de venta ni mediciones de nuestra aplicación.** Una consulta puede hacer varias búsquedas.

Para la síntesis elegida, las [tarifas de `gpt-realtime-2.1-mini`](https://developers.openai.com/api/docs/models/gpt-realtime-2.1-mini), consultadas el 14 de noviembre de 2026, son 0,60 USD/millón de tokens de texto de entrada, 2,40 USD/millón de texto de salida y 20 USD/millón de audio de salida. Se contabilizan los tokens de texto de salida además del audio; `ASSISTANT_REALTIME_OUTPUT_TEXT_USD_PER_MILLION_TOKENS` configura esa tarifa. No son precios de venta.

Se medirán mensajes y preguntas representativos en ambos modos de respuesta para conocer cuánto uso permite la regla ya decidida de 5 € nominales y 3 € de coste. Esa medición no condiciona la asignación manual. La reserva de saldo debe corresponder a un presupuesto acotado de tokens, búsquedas y síntesis de voz cuando proceda; después se liquida el consumo real. También quedaría definida la política de fallos y devoluciones.

## 4. Verificación de la fase 1

### Evidencia ejecutada el 14 de noviembre de 2026

- Supabase global `pelele`: esquema `wowforeverassistant` instalado y expuesto, Auth con código comprobado contra el backend local y aislamiento de RPC verificado. `realmdeck.fyi` está verificado en Resend y el SMTP está configurado; no se comprobó la entrega de un correo real.
- OpenAI real a través del backend local: dictado de grupo devuelve `send_chat` sin búsqueda ni TTS; una pregunta en español devuelve respuesta `es` con cita; una pregunta en inglés devuelve respuesta `en`, fuente y WAV. Una repetición con el mismo identificador y audio devuelve la respuesta guardada sin nuevas llamadas OpenAI.
- Se corrigieron el rechazo de JSON mode al usar Web Search, la omisión del coste de texto de salida Realtime y la lectura de referencias en voz. La transcripción del audio confirmó «Paris.» sin la cita; otro caso conservó la URL de Blizzard solicitada expresamente y omitió su referencia adicional. El texto visible y las fuentes se conservan.
- `npm run typecheck` y `npm run build` pasaron con el código actualizado. Los usuarios temporales se eliminaron; las consultas de limpieza confirmaron cero filas de prueba en ledger, requests y payments.
- Coste estimado acumulado de estas pruebas: **0,0946611 USD**, incluidos fixtures, intentos fallidos y transcripciones de comprobación, frente a **0,50 USD autorizados**. Es una estimación por uso y tarifas, no una factura del proveedor ni una muestra representativa del coste de consultas de WoW.
- En esa tanda, las tarifas y la conversión interna a créditos se cargaron únicamente en los procesos de prueba; todavía no estaba decidida la regla comercial del 60 %. No se configuró Stripe, no se desplegó el backend y no se probó dentro del juego. La transcripción automática no sustituye una escucha perceptiva.

### Crédito manual y porcentajes: evidencia ejecutada el 14 de noviembre de 2026

- La migración `202611140002_manual_credits.sql` está aplicada en `pelele`, exclusivamente al esquema `wowforeverassistant`. Añade movimientos `manual`, sus metadatos y una RPC de asignación con ejecución reservada a `service_role`; se comprobó que `anon` y `authenticated` no pueden ejecutarla. Las pruebas previas de cálculo, duplicado y conflicto se realizaron en una transacción revertida y se eliminó su usuario temporal.
- La CLI se ejecutó realmente para `adrianpazosg@gmail.com`: **5 € nominales → 3 € de presupuesto → 3.315.600 créditos**, con cambio BCE **1,1052** del **13 de noviembre**. Se creó la cuenta Auth sin contraseña ni confirmación automática del email. La referencia inicial es `manual-inicial-20261114-adrian-5eur`.
- La repetición de la CLI con esa referencia devolvió `alreadyApplied: true`. La consulta posterior confirmó **una sola asignación**, todos sus metadatos, saldo **3.315.600**, **0 % consumido y 100 % disponible**, sin pagos Stripe ni solicitudes del asistente para esa cuenta. Se verificó `assistant_account` mediante su RPC con `service_role`; no se ampliaron permisos para consultar funciones privadas con el modo de gestión de solo lectura.
- `node --check scripts/assistant-credit.mjs` y el parseo de `package.json` pasaron. La revisión independiente detectó que el XML BCE usa comillas simples; se corrigió el parser para aceptar ambas comillas y se comprobó el feed real antes de la carga personal.
- Android muestra «Consumido» y «Disponible», con dos decimales, junto al saldo de **Asistente IA**. Los casos sin crédito, 100 asignados/25 consumidos y otra recarga de 100 dieron **0/0**, **25/75** y **12,5/87,5** respectivamente. No cambió el contrato HTTP.
- `assembleModernDebug` sufrió un SIGSEGV del compilador C1 de Java; `JAVA_TOOL_OPTIONS=-XX:-TieredCompilation ./gradlew --no-daemon assembleModernDebug` terminó con **BUILD SUCCESSFUL**. APK: `app/build/outputs/apk/modern/debug/app-modern-debug.apk`. No se instaló ni se comprobó visualmente en el dispositivo.
- El ajuste compacto del launcher y del overlay (robot abajo a la derecha, arrastre, escucha destacada y panel anclado) compiló con `assembleModernDebug` y el mismo workaround temporal de Java. Log: `/tmp/opencode/wow-assistant-compact-ui-build.log`. La geometría del anclaje se comprobó aritméticamente en doce casos; no sustituye a la revisión visual y gestual pendiente en dispositivo.
- El flujo por toque, escucha animada, envío automático tras el habla, carga y respuesta TTS o chat semitransparente compiló con `assembleModernDebug` y el mismo workaround temporal de Java: **BUILD SUCCESSFUL**. Log: `/tmp/opencode/wow-assistant-tap-flow-build.log`. La revisión estática corrigió el arranque tras conceder el permiso y el arrastre durante la escucha. Por decisión del usuario, solo se generó la APK: no se instaló, no hubo consultas reales ni se validaron captura, reproducción o apariencia en dispositivo.
- La recuperación del bloqueo al entregar al juego compiló con `assembleModernDebug`: **BUILD SUCCESSFUL**, log `/tmp/opencode/wow-assistant-chat-recovery-build.log`. La entrega pendiente termina con error recuperable tras 10 segundos sin callback; cerrar invalida la operación local, cancela el procesamiento y permite otra petición. La inspección estática y la revisión independiente comprobaron la invalidación de callbacks tardíos. No se reprodujo el caso en dispositivo ni se confirmó el envío efectivo: el callback del puente acredita envíos UDP locales, no una confirmación del juego.
- **Reportado (15 de noviembre de 2026):** el dictado al chat nunca envía el mensaje y termina con «No se pudo confirmar la entrega al juego» y «Reintentar». La recuperación anterior solo resuelve el bloqueo de UI, no acredita una entrega funcional. **Causa contrastada por inspección estática:** se esperaba el callback de clipboard antes de pulsar cualquier tecla, pero su cola solo se drena tras `INIT` de WinHandler; `XServerScreen` omite precisamente ese helper guest cuando el ejecutable contiene `ARM64`.
- **Corrección verificada localmente:** se sustituyó esa dependencia por la selección X11 privada descrita en el paso 5. Una sonda temporal fuera del repositorio ejecutó **4 pruebas, sin fallos**: refrescos `TARGETS` hasta consumir UTF-8, descarte de callbacks posteriores a Enter, excepción asíncrona y protocolo de `SelectionManager`/`SelectionRequests` reales con servidor y ventanas mockeados. Comprobó tipos, formatos, bytes Unicode, `SelectionNotify`, fallos con propiedad `None` y generaciones. `assembleModernDebug`: **BUILD SUCCESSFUL**; la revisión independiente dio por resueltas las carreras de pegado y finalización. Evidencia en `/tmp/opencode/wow-assistant-chat-repair-probe/`, `/tmp/opencode/wow-assistant-chat-x11-repair-probe.log` y `/tmp/opencode/wow-assistant-chat-repair-build.log`. No se ejecutó un XServer completo por la dependencia JNI ausente ni se comprobó el envío en Wine/WoW sobre dispositivo.
- El ajuste de brevedad y espera pasó `npm run typecheck` y `npm run build` en `services/backend/`. La comprobación temporal `/tmp/opencode/wow-assistant-latency-probe.mjs`, con una copia idéntica del módulo compilado y `fetch` simulado, pasó clasificación de preguntas sin generar una respuesta, parámetros `reasoning.effort` `none`/`low`, instrucciones de 1–3 frases, conservación de fuentes/TomTom y mensajes dictados completos. No se midió latencia real ni se comprobó la longitud generada por OpenAI; no hubo llamadas reales, despliegue o cambios Android.
- Las ocho tarifas/unidades quedaron persistidas solo en `services/backend/.env.local`, ignorado por Git y con permisos `0600`. No se configuraron paquetes Stripe ni se desplegó el backend. Esta fase no realizó llamadas adicionales de pago a OpenAI.

### Streaming y medición: verificación local

- Backend: `npm run typecheck` y `npm run build`, desde `services/backend/`, pasaron. La sonda temporal `/tmp/opencode/wow-assistant-stream-backend/`, con OpenAI, WebSocket y Supabase simulados, comprobó emisión anterior a `response.done`, resultado solo tras liquidación, WAV conservado en caché pero no duplicado en el stream, texto y acciones sin síntesis, reutilización de caché, errores antes y después del primer audio y métricas diferenciadas para éxito, caché y fallo. La revisión independiente no detectó defectos bloqueantes en ese cambio. No acredita latencia real ni precisión de Luna con las instrucciones compactadas.
- Android: `JAVA_TOOL_OPTIONS=-XX:-TieredCompilation ./gradlew -I /tmp/opencode/wow-assistant-stream-android/init.gradle :app:testModernDebugUnitTest --tests 'app.gamenative.ui.screen.wow.assistant.AssistantStreamingProbeTest'` pasó cinco pruebas, sin fallos: lectura antes del terminal, fallback JSON por HTTP, cancelación incluso con fragmentos ya disponibles, sink sin hilo ni pista antes del primer PCM, pausa y vaciado al cerrar con liberación posterior a la escritura, y conservación de PCM parcial con drenaje de fin mediante silencio no contado como contenido. Las pruebas y sus dependencias adicionales son temporales, fuera del repositorio. Log final: `/tmp/opencode/wow-assistant-stream-android/final-repair-test.log`.
- `JAVA_TOOL_OPTIONS=-XX:-TieredCompilation ./gradlew assembleModernDebug`, sin init script, terminó con **BUILD SUCCESSFUL**. APK: `app/build/outputs/apk/modern/debug/app-modern-debug.apk`; log: `/tmp/opencode/wow-assistant-stream-android/final-repair-build.log`. Se comprobó que el APK contiene el reproductor progresivo, el drenaje EOS y la negociación NDJSON. En esa verificación local no se instaló, no se desplegó el backend ni se realizaron llamadas de pago: reproducción y latencia reales siguen sin verificar.

### Backend: despliegue comprobado el 15 de noviembre de 2026

- Tras la autorización expresa del usuario, `npx --yes vercel deploy --prod --yes`, desde `services/backend/`, publicó el código de `48d1d2e` en `pelele/wow-forever-mali-backend`. Vercel devolvió **READY**, destino **production**, deployment `dpl_6GkdFgcM3Vr76UJgxWT2NcJMg56M` y alias público `https://wow-forever-mali-backend.vercel.app`. Log: `/tmp/opencode/wow-assistant-production-deploy.log`.
- El alias respondió con los JSON esperados: `GET /api/assistant/account` sin sesión → **401** `unauthenticated`; `GET /api/assistant/requests` → **405** `method-not-allowed`; `POST /api/assistant/requests` sin sesión → **401** `unauthenticated`. Los logs de ese deployment en producción registraron `assistant_request_metrics` con `result: failed`, `authMs` y `totalMs` para el rechazo de autenticación.
- Estas comprobaciones acreditan publicación, rutas y emisión de métricas, no una consulta autenticada ni la latencia del flujo con OpenAI. No se hicieron llamadas de pago ni se instaló el APK. La reproducción progresiva, el micrófono y las acciones dentro de Forever siguen pendientes de validación en dispositivo.

### Liquidación: incidencia real y corrección del 15 de noviembre de 2026

- El usuario pidió ayuda para llegar al sastre de Ironforge y recibió `service unavailable`. La petición `25f84bb3-427d-407e-8035-462cedc0ddf2`, en modo texto, superó autenticación, reserva, transcripción, clasificación e investigación con OpenAI; falló en `complete`, tras unos 16,7 s en backend. El log de Postgres confirmó `reservation-exceeded` a las **12:42:37.598 UTC**: el coste medido superaba la estimación reservada.
- La consulta del estado real confirmó `failed`, reserva liberada, coste liquidado nulo y **ningún cargo de uso** para esa petición. La cuenta tenía saldo; el rechazo registrado fue `reservation-exceeded`, no `insufficient-credits`. Esto no elimina el consumo del proveedor ya realizado durante la prueba del usuario.
- La [migración de liquidación](../../services/backend/supabase/migrations/202611150001_assistant_actual_settlement.sql) elimina únicamente ese tope artificial. Cobra el coste real solo si el saldo, descontadas las demás reservas activas, lo permite; mantiene bloqueo por usuario, transacción, idempotencia y validación del intento. No cambia precios, modelos ni la reserva inicial.
- Una sonda SQL local en PostgreSQL 16 reprodujo el rechazo anterior y verificó la corrección, insuficiencia de saldo/otras reservas, atomicidad, repetición sin doble cargo e intento obsoleto. Revisión independiente sin hallazgos. La evidencia focalizada se registra en [las tareas de la spec](../../specs/008-ai-assistant/tasks.md).
- Aplicada en el proyecto Supabase `pelele` a las **13:01:13 UTC**. La lectura posterior comprobó que la función coincide con la migración y conserva propietario, ACL, `SECURITY DEFINER` y `search_path`. Evidencia: `/tmp/opencode/wow-assistant-production-settlement-apply.json`. No se modificaron registros de usuarios ni se hicieron llamadas nuevas a OpenAI. No requiere otra APK ni despliegue Vercel: el cambio es la función SQL utilizada por el backend publicado.
- **Pendiente:** repetir una petición real tras la corrección y comprobar la respuesta/acción completa. El incidente acredita conexión autenticada y ejecución de proveedores, no calidad de la ubicación, ejecución TomTom, reproducción progresiva ni latencia de una respuesta exitosa.

### Verificaciones integradas pendientes

- Diferenciar «¿Dónde está el sastre?» de «Pregunta por general dónde está el sastre».
- Envíos a los canales indicados y `/r`; las peticiones de iniciar susurros solo explican que puede responder a los existentes.
- Unicode, foco, micrófono y cierre de sesión.
- Toque y permiso de micrófono: escucha animada, envío automático tras terminar de hablar, carga y salida de voz o chat semitransparente; arrastre sin envío y cancelación al cerrar durante captura, procesamiento y entrega, seguida de una nueva petición.
- Respuestas con fuentes realmente pertinentes para Forever.
- Apartado **Asistente IA** visible en el launcher, separado de los ajustes normales y accesible sin iniciar sesión ni abrir el juego; contiene activación, cuenta, modo de respuesta, saldo y recargas.
- Activación conservada y respetada durante la partida: al desactivar el asistente, su micrófono no captura audio ni inicia peticiones, sin afectar al micrófono del juego.
- Selector de modo visible en ese apartado y preferencia conservada y aplicada durante la partida: burbuja sin TTS, o reproducción TTS sin mostrar automáticamente la burbuja.
- Preguntas en español e inglés y cambio de idioma entre consultas: respuesta escrita y hablada en el idioma de cada pregunta, aunque el dispositivo o las fuentes usen otro.
- Preguntas con nombres propios de WoW en otro idioma, sin alterar por ello el idioma de la respuesta.
- TTS fiel al contenido de la respuesta, fuentes accesibles en ambos modos y coste de síntesis aplicado solo al modo de voz.
- Mismo avatar de robot en el botón y la burbuja, con transparencia y legibilidad comprobadas en sus tamaños reales dentro del overlay.
- Aislamiento entre cuentas.
- Pagos duplicados, pagos diferidos y consumo concurrente.
- Reintentos sin doble cargo ni reenvío del mismo resultado.

Después de implementar, ejecutar desde `services/backend/`:

```bash
npm run typecheck
npm run build
```

Desde la raíz del repositorio:

```bash
./gradlew assembleModernDebug
```

Además, comprobar el funcionamiento dentro del juego. Estos comandos y escenarios son verificaciones futuras, no resultados obtenidos al escribir este plan.

## 5. Fase 2: TomTom

1. Contrastar una versión de TomTom declarada compatible con Forever 1.60.1. El modal «Asistente IA» muestra siempre, antes de los paneles de cuenta y configuración y sin exigir sesión, que TomTom es requerido para la navegación y debe instalarse desde Addons y activarse dentro de WoW. Se reutiliza el gestor de addons existente para instalar el addon externo; no se crea otro addon ni se instala automáticamente como parte de generar la APK.
2. Solo ante una petición explícita de navegación, investigar con `web_search` el nombre, mapa, `UiMapID` y coordenadas de una fuente contrastada para esa versión. `mapId` es el identificador del mapa de UI que usa TomTom, no un `AreaID`, un ID de NPC ni un ID supuesto de otra variante del juego. Si no se confirma la ubicación completa, responder con la incertidumbre y las fuentes en el idioma de la pregunta, sin inventar coordenadas.
3. Conservar el contrato estructurado `add_waypoint`: `name`, `map`, `mapId` entero positivo, `x` e `y` porcentuales de 0 a 100 y `sources`. El clasificador solo detecta la intención; las coordenadas se obtienen después mediante búsqueda. Las preguntas ordinarias siguen siendo respuestas privadas, no acciones de navegación; la investigación no genera mensajes al chat.
4. Android construye `/tomtomway #<UiMapID> <x> <y> <nombre>`, con punto decimal independiente del idioma del dispositivo, y lo entrega por el mismo mecanismo del chat con recuperación de bloqueos, sin confirmación adicional. Las fuentes quedan consultables en el panel. El estado acredita el envío al puente, no que el addon haya creado ya el punto.

**Decisión inicial:** no crear un addon propio si TomTom ya resuelve la necesidad. **Sustituida el 18-11-2026 para el transporte:** el usuario solicita intentar una integración más robusta mediante un puente. Se prepara un addon mínimo que usa la API de TomTom y devuelve un acuse correlacionado, sin sustituir TomTom ni leer contexto de la partida. El diseño y la aceptación del cambio están en [FR-13 / AC-07](../../specs/008-ai-assistant/spec.md) y [el diseño del puente](../../specs/008-ai-assistant/design.md#puente-tomtom-solicitado-el-18-11-2026-fr-13--ac-07). Los pasos 1 y 4 anteriores describen la entrega histórica sin acuse, no la garantía nueva.

### Evidencia local y límites

- **Verificado en ejecución:** el ZIP oficial [TomTom v4.4.1-release, archivo 9493883](https://www.curseforge.com/wow/addons/tomtom/files/9493883), descargado del [CDN de Forge](https://edge.forgecdn.net/files/9493/883/TomTom-v4.4.1-release.zip), declara `Version: v4.4.1-release` e incluye `16001` en `Interface` de `TomTom/TomTom.toc`; CurseForge lo etiqueta Forever 1.60.1. Es compatibilidad declarada, no una prueba en el cliente.
- **Verificado en ejecución:** se ejecutó el parser original `TomTom/modules/slash.lua` de ese ZIP con Lua 5.3 y la API de mapas simulada, sin instalar el addon. Reconoció `/tomtomway` y `#UiMapID`, convirtió porcentajes a 0–1, conservó un nombre Unicode y rechazó un mapa no disponible. El archivo temporal inspeccionado es `/tmp/opencode/TomTom-4.4.1-slash.lua`; no se empaquetó código de TomTom en la APK.
- **Verificado en ejecución:** `npm run typecheck && npm run build` terminó correctamente desde `services/backend/`. La comprobación temporal `/tmp/opencode/wow-assistant-phase2/probe.mjs` ejercitó el handler con `fetch` simulado: waypoint con cita, respuesta de incertidumbre en TEXT sin audio, pregunta ordinaria sin waypoint, General sin búsqueda y rechazo de acciones que no correspondían a la intención original. No hubo llamadas reales a OpenAI, búsqueda ni Supabase, ni contraste de ubicaciones reales. Se conservó el contrato Android existente y no fue necesario recompilar la APK tras este cambio exclusivo de backend.
- **Implementado en local:** el backend conserva por separado la intención inicial y solo permite que la investigación la resuelva como respuesta privada o, ante navegación explícita, waypoint. El backend se modificó y compiló en local, sin desplegarlo.
- **Verificado en ejecución (15 de noviembre de 2026):** el aviso permanente del requisito TomTom compiló con `assembleModernDebug`: **BUILD SUCCESSFUL** en 34 segundos. Log: `/tmp/opencode/wow-assistant-tomtom-requirement-build.log`. La inspección estática confirma que el aviso precede a los paneles de cuenta y configuración y no depende de la sesión ni del estado del addon; no se comprobó visualmente en dispositivo.
- **Pendiente:** confirmar dentro de Forever que TomTom está instalado y habilitado, que las fuentes proporcionan ubicaciones y mapas correctos para esa versión y que el punto se crea tras la entrega. La validación local no consulta la partida ni sustituye ese ensayo. No se autorizan por ello instalación en dispositivo, consultas con coste o despliegue.

ForeverDB sería una candidata para los datos estructurados, pero su uso en nuestro servicio de pago debe aclararse por sus condiciones de reventa.

## Orden recomendado

Entrada y audio → contrato del asistente → backend y Android → recargas y contabilidad → validación integrada → TomTom.

## Fuentes y alcance de la evidencia

Documentación contrastada durante la planificación:

- [Transcripción OpenAI](https://developers.openai.com/api/docs/guides/speech-to-text).
- [Síntesis de voz OpenAI y aviso de migración a Realtime](https://developers.openai.com/api/docs/guides/text-to-speech), consultado el 14 de noviembre de 2026.
- [GPT-6 Luna](https://developers.openai.com/api/docs/models/gpt-6-luna).
- [Búsqueda web de OpenAI](https://developers.openai.com/api/docs/guides/tools-web-search).
- [Optimización de latencia](https://developers.openai.com/api/docs/guides/latency-optimization), contrastada junto a los niveles de razonamiento admitidos por GPT-6 Luna: menor generación y menor esfuerzo, sin cambiar de modelo ni contratar procesamiento acelerado.
- [Tarifas OpenAI](https://developers.openai.com/api/docs/pricing).
- [Stripe: confirmación y cumplimiento de pagos](https://docs.stripe.com/checkout/fulfillment.md?ui=full-page).
- [Lemon Squeezy: Merchant of Record](https://docs.lemonsqueezy.com/help/payments/merchant-of-record).
- [ForeverDB: API y condiciones](https://foreverdb.net/developers).

Las fuentes anteriores respaldan la planificación. La implementación y las pruebas posteriores se distinguen en el apartado 4 de lo que sigue pendiente; no hay evidencia de despliegue ni de funcionamiento dentro del juego.
