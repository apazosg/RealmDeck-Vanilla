/*
 * From RealmDeck (GPL-3.0). Intentionally exports no OpenGL/GLX entry points:
 * Wine's optional OpenGL lookup fails while DXVK uses the Vulkan wrapper.
 */
#if defined(__GNUC__)
__attribute__((visibility("default")))
#endif
const char wow_diagnostic_no_opengl[] = "Scoped diagnostic: OpenGL unavailable";
