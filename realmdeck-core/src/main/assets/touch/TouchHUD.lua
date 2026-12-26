-- MobileContext: signature D3, enabled, interact, touch layout profile 4, even parity.
local hud = CreateFrame("Frame", nil, UIParent)
hud:SetFrameStrata("TOOLTIP")
hud:Hide()
if RealmDeckForeverTouch then RealmDeckMobile.touchHUD = hud end
local height = RealmDeckTouchHeight
if RealmDeckForeverTouch then height = select(2, GetPhysicalScreenSize()) end
local px = UIParent:GetHeight() / height
local floor = math.floor
local mod = math.mod or math.fmod
local function color(texture, value)
  if texture.SetColorTexture then texture:SetColorTexture(value, value, value, 1)
  else texture:SetTexture(value, value, value) end
end
hud:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -16 * px, -px)
hud:SetWidth(52 * px)
hud:SetHeight(44 * px)
local bg = hud:CreateTexture(nil, "BACKGROUND")
bg:SetAllPoints(hud)
color(bg, 0)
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
  cell:Hide()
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
local function writeControl(first, control)
  local value = floor(control[1] * 255 / 1440 + 0.5) + 256 * floor(control[2] * 255 / 664 + 0.5) + 65536 * floor(control[3] * 255 / 664 + 0.5)
  local parity = 1
  for i = first, first + 23 do
    if mod(value, 2) == 1 then cells[i]:Show(); parity = 1 - parity else cells[i]:Hide() end
    value = floor(value / 2)
  end
  cells[first + 24]:Show()
  if parity == 1 then cells[first + 25]:Show() else cells[first + 25]:Hide() end
  return control
end
local lastTyping, lastDragging
local lastStick, lastJump, lastSettings
local lastX, lastY, lastSize, lastEdit, lastAutoLoot, lastBagLeft, lastPanelRight
hud:SetScript("OnUpdate", function()
  if not RealmDeckTouchLayout then return end
  local _, _, right = RealmDeckMobile.Panel(true)
  local panelRight = math.min(255, math.ceil(right * 255))
  -- Touch uses the spare opacity byte for the left edge of the right-hand bags.
  local bagLeft = 255
  for i = 1, NUM_CONTAINER_FRAMES or 13 do
    local name = "ContainerFrame" .. i
    local frame = _G and _G[name] or (getglobal and getglobal(name))
    if frame and frame:IsVisible() and frame:GetLeft() then
      bagLeft = math.min(bagLeft, floor(255 * frame:GetLeft() * frame:GetEffectiveScale() / (UIParent:GetWidth() * UIParent:GetEffectiveScale())))
    end
  end
  if RealmDeckJump ~= lastJump then lastJump = writeControl(65, RealmDeckJump) end
  if RealmDeckStick ~= lastStick then lastStick = writeControl(91, RealmDeckStick) end
  if RealmDeckSettings ~= lastSettings then lastSettings = writeControl(117, RealmDeckSettings) end
  local typing = RealmDeckForeverTouch and GetCurrentKeyBoardFocus and GetCurrentKeyBoardFocus() ~= nil
  local dragging = RealmDeckForeverTouch and GetCursorInfo and GetCursorInfo() ~= nil
  if lastTyping ~= typing or lastDragging ~= dragging or lastPanelRight ~= panelRight or lastBagLeft ~= bagLeft or lastEdit ~= RealmDeckTouchEditing or lastX ~= RealmDeckWheelX or lastY ~= RealmDeckWheelY or lastSize ~= RealmDeckWheelPercent or lastAutoLoot ~= RealmDeckTouchLayout.autoLoot then
    lastTyping, lastDragging = typing, dragging
    lastPanelRight = panelRight
    lastBagLeft = bagLeft
    lastX, lastY, lastSize, lastEdit, lastAutoLoot = RealmDeckWheelX, RealmDeckWheelY, RealmDeckWheelPercent, RealmDeckTouchEditing, RealmDeckTouchLayout.autoLoot
    if lastAutoLoot then cells[62]:Show() else cells[62]:Hide() end
    local parity = (lastEdit and 1 or 0) + (lastAutoLoot and 1 or 0)
    if typing then cells[11]:Show(); parity = parity + 1 else cells[11]:Hide() end
    if dragging then cells[14]:Show(); parity = parity + 1 else cells[14]:Hide() end
    if panelRight > 0 then cells[9]:Show(); parity = parity + 1 else cells[9]:Hide() end
    if bagLeft < 255 then cells[10]:Show(); parity = parity + 1 else cells[10]:Hide() end
    if lastEdit then cells[13]:Show() else cells[13]:Hide() end
    local value = floor((lastX or 1320) * 255 / 1440 + 0.5) + 256 * floor((lastY or 414) * 255 / 664 + 0.5) + 65536 * (lastSize or 100)
    value = value + 16777216 * math.max(0, bagLeft)
    value = panelRight + 256 * value
    for i = 16, 55 do
      if mod(value, 2) == 1 then cells[i]:Show(); parity = 1 - parity else cells[i]:Hide() end
      value = floor(value / 2)
    end
    if mod(parity, 2) == 1 then cells[64]:Show() else cells[64]:Hide() end
  end
end)
hud:RegisterEvent("PLAYER_ENTERING_WORLD")
hud:RegisterEvent("PLAYER_LEAVING_WORLD")
hud:SetScript("OnEvent", function(self, name)
  if (name or event) == "PLAYER_ENTERING_WORLD" then hud:Show() else hud:Hide() end
end)
