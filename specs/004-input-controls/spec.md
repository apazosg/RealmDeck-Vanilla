# 004 — Entrada y controles

**Estado:** baseline descriptivo de implementación observada; no constituye requisito aprobado.

## Objetivo y alcance

Caracterizar canales de teclado/táctil/gamepad conectados al entorno de juego y sus controles superpuestos. No prescribe mapeos nuevos ni garantiza compatibilidad con todos los dispositivos Android.

## Comportamiento implementado (inspección estática)

`XServerScreen` crea el entorno X y conecta teclado, mouse táctil, vista de controles táctiles y un receptor IME invisible. `IMEInputReceiver` crea `InputConnection`; texto y borrado se traducen a eventos de teclado dirigidos al X server, y gestiona foco/activación y mostrar/ocultar teclado. Los controles táctiles se presentan como perfiles editables, con visibilidad/opacidad y acciones; las preferencias/configs también cubren gestos y gyro. `PhysicalControllerHandler` procesa eventos de tecla/movimiento del gamepad, asignaciones y secuencias de bindings, ejes/trigger, radial menu, scroll y movimiento de mouse; limpia estados activos al desconectar/cambiar perfil.

## Entradas, salidas, límites

Entradas son eventos Android `KeyEvent`, `MotionEvent`, IME y config/perfil; salidas son eventos de teclado/mouse/gamepad y cambios de estado visual. La traducción IME depende del mapeo de caracteres y puede registrar caracteres no mapeables; la desconexión/foco/pérdida de secuencia tiene rutas de liberación/cancelación. No se especifica latencia ni fidelidad universal.

## Criterios de caracterización (no requisitos aprobados)

| Dado / Cuando | Entonces observado en código | Referencia |
|---|---|---|
| IME envía texto/borrado / `IMEInputReceiver` posee foco y sesión activa | convierte caracteres mapeables a tecla down/up y delete a backspace; back de sistema oculta IME antes de abrir menú. | **Implementado (inspección estática):** [`IMEInputReceiver`](../../app/src/main/java/app/gamenative/externaldisplay/IMEInputReceiver.kt#L57-L156), [`gameBack`](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L1342-L1380); no hay test dedicado IME/back encontrado. |
| Android moderno envía gesto Back vs build legacy recibe KEYCODE_BACK / handler instalado | moderno usa Compose `BackHandler`; legacy registra `gameBack`; con quick menu abierto Back lo cierra, sin menú abre quick menu y libera pointer capture con retardo 100 ms. | **Implementado (inspección estática):** [`BackHandler`/`gameBack`](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L1342-L1424). |
| Teclado físico pulsa Shift+Esc, Esc breve o mantiene Esc ≥2 s / juego activo | Shift+Esc abre menú; Esc breve se envía al juego; mantener inicia menú después de 2 s si aún es posible. En manual-resume mode el overlay solo reanuda por botón táctil o Enter/A/Start al bajar tecla. | [`KeyboardEscMenuHandler`](../../app/src/main/java/app/gamenative/ui/screen/xserver/KeyboardEscMenuHandler.kt#L11-L106), [ruteo de teclado](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L1449-L1534), [manual resume](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L899-L905), sin tests dedicados encontrados. |
| Splash de arranque visible con `onAbort` / Start + Select + L2 + R2 o botón de cancelar | `BootingSplash` invoca `onAbort`; `PluviaMain` cancela `preLaunchJob`, limpia login temporal, desactiva autolaunch y llama `abortBoot`. Los triggers por eje se consideran pulsados desde 0,3. No equivale a garantizar cancelación de toda operación asíncrona ya iniciada. | [BootingSplash](../../app/src/main/java/app/gamenative/ui/components/BootingSplash.kt#L62-L110), botón al final del mismo componente; [callback del launcher](../../app/src/main/java/app/gamenative/ui/PluviaMain.kt#L299-L311). |
| Se inicializa contenedor / primer arranque o salida de sesión | `firstTimeBoot` depende de appVersion ausente o cambios de variante/Wine/imageFS; activa preparación de componentes. Back ejecuta `gameBack` y abre menú; elegir salida invoca `exit`, que detiene WinHandler/environment y procesos Wine. Si app pasa a background durante setup, environment pausa; modo manual presenta botón Resume. | **Implementado (inspección estática):** [boot/setup](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L2113-L2122), [pausa](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L2210-L2220), [UI Resume](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L2715-L2717), [`exit`](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L3845-L3894). |

**Implementado (inspección estática):** pruebas existentes cubren liberación al cambiar perfil, estado de stick y otras interacciones de control; no fueron ejecutadas aquí ni prueban IME, gesto Back o hardware físico.

## Evidencias y pendientes

- **Implementado (inspección estática):** integración IME [`XServerScreen`](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L1922-L1941); [`IMEInputReceiver`](../../app/src/main/java/app/gamenative/externaldisplay/IMEInputReceiver.kt#L21-L156); funciones públicas de control y perfiles en [XServerScreen](../../app/src/main/java/app/gamenative/ui/screen/xserver/XServerScreen.kt#L3401-L3466); [`PhysicalControllerHandler`](../../app/src/main/java/app/gamenative/ui/screen/xserver/PhysicalControllerHandler.kt#L27-L177) y motion processing, líneas 269–408, binding/radial, 415–745.
- **Pendiente:** diferencias entre IME/layouts y gamepads reales; los casos descritos son flujos de código y no resultados de dispositivo. No se localizó prueba dedicada a Back, IME o boot/cancelación.
- Referencias de tests: [PhysicalControllerHandlerTest](../../app/src/test/java/app/gamenative/ui/screen/xserver/PhysicalControllerHandlerTest.kt), [InputControlsProfileCopyTest](../../app/src/test/java/app/gamenative/ui/screen/xserver/InputControlsProfileCopyTest.kt), [InputControlsViewRelativeMouseTest](../../app/src/test/java/com/winlator/widget/InputControlsViewRelativeMouseTest.kt), [InputControlsViewStickMixingTest](../../app/src/test/java/com/winlator/widget/InputControlsViewStickMixingTest.kt), [GamepadStateTest](../../app/src/test/java/com/winlator/inputcontrols/GamepadStateTest.kt), [ControlElementCancellationTest](../../app/src/test/java/com/winlator/inputcontrols/ControlElementCancellationTest.kt), [TouchGestureConfigTest](../../app/src/test/java/app/gamenative/data/TouchGestureConfigTest.kt), [GyroControllerTest](../../app/src/test/java/com/winlator/widget/GyroControllerTest.kt).

## RealmDeck Vanilla touch extensions (012)

**Implemented (static inspection); device validation pending.** The Vanilla container (`realmdeck_vanilla_112`) enables additional touch routing:

- The joystick can start in a lower-left area outside the wheel; pressing relocates its visual origin under the finger and release animates it back. [`WowTouchRouter`](../../app/src/main/java/app/gamenative/ui/screen/xserver/WowTouchRouter.kt), [`WowTouchControls`](../../app/src/main/java/app/gamenative/ui/screen/xserver/WowTouchControls.kt).
- A single world finger owns camera drag; another finger can keep moving the joystick, and camera ownership transfers to another dragged world finger when the camera finger lifts. Movement accumulates subpixel residuals and scales by the configured camera sensitivity (25–200 %, default 100 %). [`WowTouchRouter`](../../app/src/main/java/app/gamenative/ui/screen/xserver/WowTouchRouter.kt), [`WowGraphicsControls`](../../app/src/main/java/app/gamenative/ui/screen/wow/WowGraphicsControls.kt).
- Bags reported through the Vanilla HUD use a left boundary and slop so bag gestures route to the panel, long-press item use works, and camera drags are suppressed over the bag area. When AutoLoot is enabled, the world double-tap interaction keeps Shift held while sending the right click. [`Touch.lua`](../../realmdeck-core/src/main/assets/touch/Touch.lua), [`WowTouchRouter`](../../app/src/main/java/app/gamenative/ui/screen/xserver/WowTouchRouter.kt).
- The Vanilla HUD (`MobileContext` profile 4) adds wheel/settings bounds and bag/AutoLoot state used by this routing. [`MobileContext`](../../app/src/main/java/app/gamenative/ui/screen/xserver/MobileContext.kt).
- Vanilla searches the whole surface for the 16×7 RGB relay, validates both marker rows and the RDT v2 packet (sequence, length, 22 bytes of padded legacy bits, Fletcher-16), then reads only that rectangle until two misses or a surface/viewport change. Older addons retain projected and wide-band corner decoding. PixelCopy source-no-data gets one retry. Diagnostics include search timing, rectangle and failure; neither a marker nor elapsed time enables controls. As a last resort Quick Menu → Controller → Basic touch controls manually enables movement and jump until switched off, HUD recovery, or session end.

Full launcher and add-on details: [012](../012-realmdeck-vanilla/spec.md).
