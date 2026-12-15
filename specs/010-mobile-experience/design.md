# Diseño de 010 — Qué aprovechar de ForeverGo

**Propuesta para [fase 1](spec.md).** Inspección estática de [ForeverGo `3ad04b0`](https://github.com/racha/ForeverGo/tree/3ad04b03787899a3464ef3707c228a45cf889e39). No se ha ejecutado ese cliente. Las referencias siguientes son rutas relativas a `app/src/main/` en cada proyecto.

## Comparación y decisiones

| Evidencia en ForeverGo | Aplicación a Realmdeck |
|---|---|
| [VoiceTalkButton.kt](https://github.com/racha/ForeverGo/blob/3ad04b0/app/src/main/java/app/gamenative/wow/touch/VoiceTalkButton.kt) usa `createSpeechRecognizer`, parciales y `typeText`. No garantiza procesamiento local. | Aprovechar la interacción, no el motor por defecto. Mantener el reconocimiento exclusivamente en dispositivo del prototipo y decidir el destino en Lua. |
| [BeaconState.kt y BeaconReader.kt](https://github.com/racha/ForeverGo/tree/3ad04b0/app/src/main/java/app/gamenative/wow/touch) combinan una trama de 31 celdas (sincronía, 25 bits de datos, paridad y fin) con otra lectura `BeaconV2`. Filtran cambios y caducan muestras. | Adoptar validación y caducidad, no copiar todo el protocolo. El marcador de mundo de Realmdeck participa también en login y reconexión. Conservar su formato y ampliar el contexto por separado. |
| [VulkanRenderer.java](https://github.com/racha/ForeverGo/blob/3ad04b0/app/src/main/java/com/winlator/renderer/VulkanRenderer.java) llama a `BeaconReader.onFrame` con datos de `GPUImage`, paso de fila y dimensiones. | Comprobar primero qué superficies llegan realmente a esa ruta. Que funcione en Adreno no demuestra acceso CPU en Mali, ni cobertura del scanout directo. No cambiar de driver para leer el estado. |
| `WowTouchLayer`, `GestureReducer`, `MoveStickView`, `XServerTouchSink`, `KeyboardFollower` y `TouchHaptics` separan reconocimiento del gesto y emisión. `TouchSession` estabiliza cambios de mando. | Reutilizar las reglas de decisión donde encajen, no instalar otro emisor encima de `TouchpadView`, `InputControlsView` y `PhysicalControllerHandler`. |
| [ForeverGo_Touch.toc y módulos Lua](https://github.com/racha/ForeverGo/tree/3ad04b0/app/src/main/assets/wow/addons/ForeverGo_Touch) dependen de `ForeverGo`, `ForeverGoUI`, `ns.app` y eventos `FWT_*`. | No instalar el paquete aislado. Adaptar los comportamientos al addon propio, declarar módulos en `RealmDeckBridge.toc` y distribuirlos desde `WowLaunchPreparation.kt`. Conservar cámara y chat. |
| `TouchLayoutStore` organiza controles Android por cuenta; `TouchCore.lua` y `EditMode.lua` registran y editan elementos del juego. | No confundir una cuenta de juego con el perfil de entrada del contenedor. Propuesta: asociar la distribución al perfil de WoW existente y compartir un identificador de distribución con Lua. |

## Contratos de integración propuestos

### Dictado y entrega (FR-01/02)

1. `WoWForeverScreen` mantiene **Dictado local** en Ajustes. Dentro del mundo, `AssistantChatOverlay` usa `createOnDeviceSpeechRecognizer` desde API 31 con permiso, servicio e idioma disponibles. Prepara el reconocedor sin activar el micrófono. `onReadyForSpeech` indica disponibilidad y `onPartialResults` reemplaza el borrador. Enviar conserva el texto visible o solicita el resultado final si aún no hay texto.
2. **Enviar** abre el selector Compose con `WowForeverDialogStyle` y canales traducidos. El ancho disponible determina las columnas. Solo Susurro pide un personaje. El addon aporta el marcador de mundo y el identificador de General; esta ruta no invoca el selector Lua de `/rdvoz`.
3. `sendAssistantChat` resuelve General al enviar y pega el comando del canal elegido en WoW. El límite de 255 bytes UTF-8 incluye el prefijo y el destinatario. El éxito del pegado no confirma recepción. Comprobar foco, portapapeles y texto con tildes.

### Estado visual y respuesta (FR-03)

`AssistantChatWorld.lua` dibuja un marcador de 9 × 9 arriba a la derecha y el ID de General a su lado. `AssistantWorldState.sample` calcula el área visible y usa `PixelCopy`; el bucle de detección con espera de 5 s no sirve para decidir un arrastre. No acelerar indiscriminadamente ese bucle.

**Trama implementada (`MobileHUD.lua` → `MobileContext.kt`):** 13 × 5 celdas de 4 píxeles por lado, margen derecho 16 y superior 1. Desde arriba a la izquierda por filas, LSB primero: firma `0xD3`, ocho indicadores (táctil, panel, bolsas, escritura, interacción, edición, arrastre y mando), borde derecho del panel, X, Y, diámetro y opacidad del joystick (bytes normalizados), perfil y un bit de paridad par. No incluye conversaciones ni nombres. El marcador de mundo se conserva.

Se usa `PixelCopy` regional. Se descartó leer directamente `GPUImage`: `gpu_image.c` bloquea el buffer para escritura, sin garantía de lectura coherente. Pendiente medir coste, latencia, escalado y visibilidad en scanout. Si la superficie no expone la trama, Android vuelve al cursor clásico sin inferir que el jugador salió del mundo.

### Entrada y presentación (FR-04/05)

`XServerScreen` decide quién recibe cada puntero al inicio y mantiene ese dueño hasta soltar o cancelar. Prioridad: editor y controles visibles → panel de WoW → mundo. El joystick mantiene sus propias direcciones; un segundo dedo puede girar la cámara. Toque breve en mundo selecciona; arrastre en mundo controla cámara; arrastre iniciado sobre un panel mueve su contenido, aunque salga de él. El botón de interacción usa el binding vigente cuando el addon indica disponibilidad.

Conservar `IMEInputReceiver` como único receptor, reaccionar a cambios de foco y no reabrir el teclado en cada fotograma. Emitir vibración solo en la ruta que consumió la acción. Con mando conectado de forma estable, liberar el estado táctil y pasar al controlador físico; al desconectar, restaurar la distribución táctil. Coordinar el cambio con la visibilidad de la UI Lua mediante el estado de mando del cliente o una orden explícita si ambos difieren. No duplicar eventos en el perfil clásico.

### UI y persistencia (FR-06/07/08)

- **Escala por defecto:** `TouchCore.lua` aplica un factor de 1,7 a `ns.Dp`, de modo que joystick, rueda, botones rápidos, rail, HUD, ajustes, minimapa y libro de hechizos parten al 170 % de su tamaño base. El editor sigue guardando escalas relativas a ese valor.
- **Rueda y libro:** `Wheel.lua` usa botones de acción seguros y `Spellbook.lua` depende de `Slotless`. Resolver primero una asignación real libro → sector → acción. Crear y configurar fuera de combate; durante el combate usar la acción ya preparada mediante la pulsación del usuario.
- **Bolsas y ventanas:** `Bags.lua` y `Windows.lua` reposicionan contenedores y evitan alterar tablas o funciones internas de Blizzard. Empezar por acoplar los paneles y comunicar su borde; comprobar que no se bloqueen acciones protegidas. `Quests.lua` y `Context.lua` separan seguimiento y acción de misión: adaptar ambos a toque, sin automatizar decisiones.
- **Editor:** `RealmDeckMobileDB` en `SavedVariables` guarda los dos diseños de rueda y joystick. Android refleja el perfil y la geometría emitidos por Lua, sin mantener una segunda copia ni modificar el perfil de entrada del contenedor. Verificar guardado, cancelación y recarga en el cliente.

**Pendiente de evidencia:** cobertura del motor local por idioma, disponibilidad de buffers y señales de mando, APIs protegidas de la interfaz 16001 y persistencia conjunta. Las [tareas](tasks.md) indican dónde resolver cada punto. No se propone migración de cuentas, cambios de backend ni ajustes de FPS.
