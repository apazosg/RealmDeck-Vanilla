-- MobileContext: signature D3, enabled, interact, touch layout profile 4, even parity.
local hud = CreateFrame("Frame", nil, UIParent)
hud:SetFrameStrata("TOOLTIP")
hud:Hide()
if RealmDeckForeverTouch then RealmDeckMobile.touchHUD = hud end
local height = RealmDeckTouchHeight
if RealmDeckForeverTouch then height = select(2, GetPhysicalScreenSize()) end
local initialHeight = UIParent:GetHeight()
local layoutHeight = initialHeight
local px = initialHeight / height
local floor = math.floor
local mod = math.mod or math.fmod
local function color(texture, value)
  if texture.SetColorTexture then texture:SetColorTexture(value, value, value, 1)
  else texture:SetTexture(value, value, value) end
end
hud:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -16 * px, -px)
hud:SetWidth(52 * px)
hud:SetHeight(356 * px)
local bg = hud:CreateTexture(nil, "BACKGROUND")
bg:SetPoint("TOPLEFT", hud, "TOPLEFT")
bg:SetWidth(52 * px)
bg:SetHeight(44 * px)
color(bg, 0)
local function setCell(cell, on)
  color(cell, on and 1 or 0)
  cell:Show()
end
for _, i in ipairs({0, 1, 4, 6, 7, 8, 12, 58}) do
  local cell = hud:CreateTexture(nil, "OVERLAY")
  color(cell, 1)
  cell:SetWidth(4 * px)
  cell:SetHeight(4 * px)
  cell:SetPoint("TOPLEFT", hud, "TOPLEFT", mod(i, 13) * 4 * px, -floor(i / 13) * 4 * px)
end
-- Touch uses the spare stick bytes for the wheel centre and percentage.
local cells = {}
local function makeCell(i)
  local cell = hud:CreateTexture(nil, "OVERLAY")
  cells[i] = cell
  color(cell, 1)
  cell:SetWidth(4 * px)
  cell:SetHeight(4 * px)
  cell:SetPoint("TOPLEFT", hud, "TOPLEFT", mod(i, 13) * 4 * px, -floor(i / 13) * 4 * px)
  setCell(cell, false)
end
makeCell(9)
makeCell(10)
makeCell(11)
makeCell(14)
makeCell(13)
makeCell(62)
makeCell(64)
for i = 16, 55 do makeCell(i) end
-- Each pair of rows carries x, y, diameter, presence and even parity.
for i = 65, 142 do makeCell(i) end
for i = 143, 168 do makeCell(i) end
-- A world-only marker below the 13 data rows, readable without D3 calibration.
if not RealmDeckForeverTouch then
  for i, rgb in ipairs({{1,0,1}, {0,1,1}, {1,1,0}, {1,0,1}}) do
    local block = hud:CreateTexture(nil, "OVERLAY")
    block:SetWidth(6 * px)
    block:SetHeight(6 * px)
    block:SetPoint("TOPLEFT", hud, "TOPLEFT", (i - 1) * 6 * px, -54 * px)
    block:SetTexture(rgb[1], rgb[2], rgb[3], 1)
  end
end
local function writeControl(first, control)
  local value = floor(control[1] * 255 / 1440 + 0.5) + 256 * floor(control[2] * 255 / 664 + 0.5) + 65536 * floor(control[3] * 255 / 664 + 0.5)
  local parity = 1
  for i = first, first + 23 do
    if mod(value, 2) == 1 then setCell(cells[i], true); parity = 1 - parity else setCell(cells[i], false) end
    value = floor(value / 2)
  end
  setCell(cells[first + 24], true)
  setCell(cells[first + 25], parity == 1)
  return control
end
local lastTyping, lastDragging
local lastStick, lastJump, lastSettings
local lastX, lastY, lastSize, lastEdit, lastAutoLoot, lastBagLeft, lastPanelRight
local sampleSequence = 0
local function writePointerSample()
  local x, y = GetCursorPosition()
  local scale = UIParent:GetEffectiveScale()
  local width, height = UIParent:GetWidth(), UIParent:GetHeight()
  local world = GetMouseFocus and GetMouseFocus() == WorldFrame
  local nx = width > 0 and math.max(0, math.min(255, floor(x / scale * 255 / width + 0.5))) or 0
  local ny = height > 0 and math.max(0, math.min(255, floor((height - y / scale) * 255 / height + 0.5))) or 0
  sampleSequence = mod(sampleSequence + 1, 64)
  local value = (world and 1 or 0) + nx * 2 + ny * 512 + sampleSequence * 131072 + 8388608
  local parity = 0
  for i = 0, 23 do
    if mod(value, 2) == 1 then setCell(cells[143 + i], true); parity = 1 - parity else setCell(cells[143 + i], false) end
    value = floor(value / 2)
  end
  setCell(cells[167], parity == 1)
  setCell(cells[168], true)
end
hud:SetScript("OnUpdate", function()
  -- Keep the frame, its offsets and all child textures in guest pixels after UI scaling.
  local currentHeight = UIParent:GetHeight()
  if not RealmDeckForeverTouch and currentHeight > 0 and currentHeight ~= layoutHeight then
    hud:SetScale(currentHeight / initialHeight)
    layoutHeight = currentHeight
  end
  if not RealmDeckTouchLayout then return end
  local _, _, right = RealmDeckMobile.Panel(true)
  local parentWidth = UIParent:GetWidth()
  local panelRight = math.max(0, math.min(255, math.ceil(right * 255)))
  -- Touch uses the spare opacity byte for the left edge of the right-hand bags.
  local bagLeft = 255
  for i = 1, NUM_CONTAINER_FRAMES or 13 do
    local name = "ContainerFrame" .. i
    local frame = _G and _G[name] or (getglobal and getglobal(name))
    if frame and frame:IsVisible() and frame:GetLeft() then
      bagLeft = math.min(bagLeft, math.max(0, math.min(255, floor(255 * frame:GetLeft() * frame:GetEffectiveScale() / (parentWidth * UIParent:GetEffectiveScale())))))
    end
  end
  if RealmDeckJump ~= lastJump then lastJump = writeControl(65, RealmDeckJump) end
  if RealmDeckStick ~= lastStick then lastStick = writeControl(91, RealmDeckStick) end
  if RealmDeckSettings ~= lastSettings then lastSettings = writeControl(117, RealmDeckSettings) end
  local typing = RealmDeckForeverTouch and GetCurrentKeyBoardFocus and GetCurrentKeyBoardFocus() ~= nil
  local dragging = RealmDeckForeverTouch and GetCursorInfo and GetCursorInfo() ~= nil
  writePointerSample()
  if lastTyping ~= typing or lastDragging ~= dragging or lastPanelRight ~= panelRight or lastBagLeft ~= bagLeft or lastEdit ~= RealmDeckTouchEditing or lastX ~= RealmDeckWheelX or lastY ~= RealmDeckWheelY or lastSize ~= RealmDeckWheelPercent or lastAutoLoot ~= RealmDeckTouchLayout.autoLoot then
    lastTyping, lastDragging = typing, dragging
    lastPanelRight = panelRight
    lastBagLeft = bagLeft
    lastX, lastY, lastSize, lastEdit, lastAutoLoot = RealmDeckWheelX, RealmDeckWheelY, RealmDeckWheelPercent, RealmDeckTouchEditing, RealmDeckTouchLayout.autoLoot
    setCell(cells[62], lastAutoLoot)
    local parity = (lastEdit and 1 or 0) + (lastAutoLoot and 1 or 0)
    setCell(cells[11], typing); if typing then parity = parity + 1 end
    setCell(cells[14], dragging); if dragging then parity = parity + 1 end
    setCell(cells[9], panelRight > 0); if panelRight > 0 then parity = parity + 1 end
    setCell(cells[10], bagLeft < 255); if bagLeft < 255 then parity = parity + 1 end
    setCell(cells[13], lastEdit)
    local value = floor((lastX or 1320) * 255 / 1440 + 0.5) + 256 * floor((lastY or 414) * 255 / 664 + 0.5) + 65536 * (lastSize or 100)
    value = value + 16777216 * math.max(0, bagLeft)
    value = panelRight + 256 * value
    for i = 16, 55 do
      if mod(value, 2) == 1 then setCell(cells[i], true); parity = parity + 1 else setCell(cells[i], false) end
      value = floor(value / 2)
    end
    setCell(cells[64], mod(parity, 2) == 1)
  end
end)
hud:RegisterEvent("PLAYER_ENTERING_WORLD")
hud:RegisterEvent("PLAYER_LEAVING_WORLD")
hud:SetScript("OnEvent", function(self, name)
  if (name or event) == "PLAYER_ENTERING_WORLD" then hud:Show() else hud:Hide() end
end)
