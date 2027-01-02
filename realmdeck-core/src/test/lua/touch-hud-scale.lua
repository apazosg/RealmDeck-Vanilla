local harness = dofile('realmdeck-core/src/test/lua/auxbar-harness.lua')
RealmDeckTouchHeight = 966
RealmDeckTouchLayout = {}
RealmDeckMobile = { Panel = function() return false, false, 0 end }
RealmDeckJump = {1209, 594, 88}
RealmDeckStick = {152, 526, 178}
RealmDeckSettings = {1406, 180, 62}
local function resize(scale)
  UIParent.w, UIParent.h = 2146 / scale, 966 / scale
end
resize(0.64)
dofile('realmdeck-core/src/main/assets/touch/TouchHUD.lua')
local hud = harness.frames[1]
function hud:SetScale(scale) self.scale = scale end
event = 'PLAYER_ENTERING_WORLD'
hud.scripts.OnEvent()
assert(hud.shown)
for _, scale in ipairs({0.64, 1, 0.64}) do
  resize(scale)
  hud.scripts.OnUpdate()
  local effective = scale * (hud.scale or 1)
  local pitch = harness.textures[2].w * effective
  print('UI scale', scale, 'guest pitch', pitch, 'right inset', -hud.x * effective)
  assert(math.abs(pitch - 4) < 0.001)
  assert(math.abs(hud.x * effective + 16) < 0.001 and math.abs(hud.y * effective + 1) < 0.001)
end
