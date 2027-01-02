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
local vanilla = not RealmDeckForeverTouch
if vanilla then hud:SetPoint("BOTTOMLEFT", UIParent, "BOTTOMLEFT", 10 * px, 10 * px)
else hud:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -16 * px, -px) end
local cellSize = vanilla and 5 * px or 4 * px
local gridWidth = vanilla and 50 * px or 52 * px
local gridHeight = vanilla and 40 * px or 356 * px
hud:SetWidth(gridWidth)
hud:SetHeight(gridHeight)
local bg = hud:CreateTexture(nil, "BACKGROUND")
bg:SetPoint("TOPLEFT", hud, "TOPLEFT", vanilla and -px or 0, vanilla and px or 0)
bg:SetWidth(gridWidth + (vanilla and 2 * px or 0))
bg:SetHeight(vanilla and gridHeight + 2 * px or 44 * px)
color(bg, 0)
local packetBytes = {}
local function setCell(cell, on)
  color(cell, on and 1 or 0)
  cell:Show()
end
if not vanilla then
  for _, i in ipairs({0, 1, 4, 6, 7, 8, 12, 58}) do
    local cell = hud:CreateTexture(nil, "OVERLAY")
    color(cell, 1)
    cell:SetWidth(4 * px)
    cell:SetHeight(4 * px)
    cell:SetPoint("TOPLEFT", hud, "TOPLEFT", mod(i, 13) * 4 * px, -floor(i / 13) * 4 * px)
  end
end
-- Touch uses the spare stick bytes for the wheel centre and percentage.
local cells = {}
local centralCells = {}
local renderPacket
local sampleSequence = 0
local function makeCell(i)
  if vanilla then return end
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
-- Marker rows bracket 80 RGB symbols. Bytes and symbols are both LSB first.
if vanilla then
  local top = {5,6,3,1,4,2,7,5,6,3}
  local bottom = {3,1,4,2,7,0,5,6,3,1}
  local palette = {{0,0,0}, {1,0,0}, {0,1,0}, {1,1,0}, {0,0,1}, {1,0,1}, {0,1,1}, {1,1,1}}
  local rendered = {}
  for row = 0, 7 do
    for column = 0, 9 do
      local index = row * 10 + column
      local value = row == 0 and top[column + 1] or (row == 7 and bottom[column + 1] or (row == 6 and column >= 6 and (column == 6 and 5 or (column == 7 and 1 or (column == 8 and 6 or 4))) or 0))
      local cell = hud:CreateTexture(nil, "OVERLAY")
      cell:SetWidth(cellSize)
      cell:SetHeight(cellSize)
      cell:SetPoint("TOPLEFT", hud, "TOPLEFT", column * cellSize, -row * cellSize)
      local rgb = palette[value + 1]
      if cell.SetColorTexture then cell:SetColorTexture(rgb[1], rgb[2], rgb[3], 1)
      else cell:SetTexture(rgb[1], rgb[2], rgb[3], 1) end
      rendered[index] = value
      if row > 0 and row < 7 then centralCells[(row - 1) * 10 + column + 1] = cell end
    end
  end
  packetBytes[1] = 210 -- D2: touch profile 4, enabled and interact.
  renderPacket = function()
    local a, b = 0, 0
    for i = 1, 19 do
      a = mod(a + packetBytes[i], 255)
      b = mod(b + a, 255)
    end
    packetBytes[20], packetBytes[21] = a, b
    local bits, count, nextByte = 0, 0, 1
    for symbol = 0, 55 do
      if count < 3 then
        bits = bits + packetBytes[nextByte] * (2 ^ count)
        nextByte, count = nextByte + 1, count + 8
      end
      local value = mod(bits, 8)
      bits, count = floor(bits / 8), count - 3
      if rendered[symbol + 10] ~= value then
        local cell = centralCells[symbol + 1]
        local rgb = palette[value + 1]
        if cell.SetColorTexture then cell:SetColorTexture(rgb[1], rgb[2], rgb[3], 1)
        else cell:SetTexture(rgb[1], rgb[2], rgb[3], 1) end
        rendered[symbol + 10] = value
      end
    end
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
local function controlValue(control, axis)
  return math.max(0, math.min(255, floor(control[axis] * 255 / (axis == 1 and 1440 or 664) + 0.5)))
end
local bagNames = {}
for i = 1, NUM_CONTAINER_FRAMES or 13 do bagNames[i] = "ContainerFrame" .. i end
hud:SetScript("OnUpdate", function(self, elapsed)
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
  for i = 1, table.getn(bagNames) do
    local name = bagNames[i]
    local frame = _G and _G[name] or (getglobal and getglobal(name))
    if frame and frame:IsVisible() and frame:GetLeft() then
      bagLeft = math.min(bagLeft, math.max(0, math.min(255, floor(255 * frame:GetLeft() * frame:GetEffectiveScale() / (parentWidth * UIParent:GetEffectiveScale())))))
    end
  end
  if vanilla then
    local x, y = GetCursorPosition()
    local scale = UIParent:GetEffectiveScale()
    local width, screenHeight = UIParent:GetWidth(), UIParent:GetHeight()
    local world = GetMouseFocus and GetMouseFocus() == WorldFrame
    local nx = width > 0 and math.max(0, math.min(255, floor(x / scale * 255 / width + 0.5))) or 0
    local ny = screenHeight > 0 and math.max(0, math.min(255, floor((screenHeight - y / scale) * 255 / screenHeight + 0.5))) or 0
    local typing = GetCurrentKeyBoardFocus and GetCurrentKeyBoardFocus() ~= nil
    local dragging = GetCursorInfo and GetCursorInfo() ~= nil
    sampleSequence = mod(sampleSequence + 1, 64)
    -- 14 geometry bytes before the pointer; bit 7 (reload) stays clear.
    packetBytes[2] = 14 + (RealmDeckTouchEditing and 16 or 0) + (RealmDeckTouchLayout.autoLoot and 32 or 0) + (world and 64 or 0)
    packetBytes[3] = sampleSequence + (typing and 64 or 0) + (dragging and 128 or 0)
    packetBytes[4] = panelRight
    packetBytes[5] = math.max(0, math.min(255, floor((RealmDeckWheelX or 1320) * 255 / 1440 + 0.5)))
    packetBytes[6] = math.max(0, math.min(255, floor((RealmDeckWheelY or 414) * 255 / 664 + 0.5)))
    packetBytes[7] = math.max(0, math.min(255, RealmDeckWheelPercent or 100))
    packetBytes[8] = bagLeft
    packetBytes[9], packetBytes[10], packetBytes[11] = controlValue(RealmDeckJump, 1), controlValue(RealmDeckJump, 2), controlValue(RealmDeckJump, 3)
    packetBytes[12], packetBytes[13], packetBytes[14] = controlValue(RealmDeckStick, 1), controlValue(RealmDeckStick, 2), controlValue(RealmDeckStick, 3)
    packetBytes[15], packetBytes[16], packetBytes[17] = controlValue(RealmDeckSettings, 1), controlValue(RealmDeckSettings, 2), controlValue(RealmDeckSettings, 3)
    packetBytes[18], packetBytes[19] = nx, ny
    renderPacket()
    return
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
