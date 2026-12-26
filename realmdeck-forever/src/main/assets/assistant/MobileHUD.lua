RealmDeckMobile = RealmDeckMobile or {}

local inWorld, leavingWorld, interacting = false, false, false
local elapsed = 0
local go = ForeverGoUI

local function worldAvailable()
  return not not (UnitExists and UnitExists("player")
    and UnitIsConnected and UnitIsConnected("player"))
end

local function gamepad()
  if go then return go.SessionKind() == "pad" end
  if type(IsUsingGamepad) == "function" then
    local ok, value = pcall(IsUsingGamepad)
    if ok then return value == true end
  end
  return false
end

local function touchActive()
  return inWorld and not gamepad() and (not go or go.Session())
end

local function modalOpen()
  if ForeverywhereTouchMenuRail and ForeverywhereTouchMenuRail:IsVisible() then return true end
  return RealmdeckVoiceChatPicker and RealmdeckVoiceChatPicker.IsShown
    and RealmdeckVoiceChatPicker:IsShown() or false
end

local relay = CreateFrame("Frame", nil, UIParent)
relay:SetFrameStrata("TOOLTIP")
relay:SetSize(52, 28)
relay:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -16, -1)
local pixels = {}
for i = 1, 91 do
  local pixel = relay:CreateTexture(nil, "OVERLAY")
  pixel:SetSize(4, 4)
  pixel:SetPoint("TOPLEFT", relay, "TOPLEFT", ((i - 1) % 13) * 4, -math.floor((i - 1) / 13) * 4)
  pixels[i] = pixel
end
relay:Hide()

local interactBindingActive = false
local function updateInteractBinding()
  local combat = InCombatLockdown and InCombatLockdown()
  local shouldBind = touchActive() and not combat
  if shouldBind then
    if not interactBindingActive and SetOverrideBinding then
      local ok = pcall(SetOverrideBinding, relay, true, "F", "INTERACTTARGET")
      interactBindingActive = ok
    end
  elseif interactBindingActive and ClearOverrideBindings then
    local ok = pcall(ClearOverrideBindings, relay)
    if ok then interactBindingActive = false end
  end
end

local function byte(value)
  return math.max(0, math.min(255, math.floor((value or 0) * 255 + 0.5)))
end

local function frameBits()
  local panelOpen, bagsOpen, panelRight = false, false, 0
  if type(RealmDeckMobile.Panel) == "function" then
    panelOpen, bagsOpen, panelRight = RealmDeckMobile.Panel()
  end
  local editing = go and go.EditMode and go.EditMode.IsOpen()
  local x, y, size = 0, 0, 0
  local stick = ForeverywhereTouchKeySTICK
  if stick and stick:IsVisible() then
    local l, t, r, b = go.Rect("key:STICK")
    if l then
      local w, h = go.Screen()
      x, y, size = (l + r) / (2 * w), (t + b) / (2 * h), (r - l) / h
    end
  end
  local isModal = modalOpen()
  local bits = {}
  local function putByte(index, value)
    for offset = 0, 7 do bits[index + offset] = math.floor(value / 2 ^ offset) % 2 end
  end
  putByte(0, 0xD3)
  bits[8] = touchActive() and 1 or 0
  bits[9] = (panelOpen or isModal) and 1 or 0
  bits[10] = bagsOpen and 1 or 0
  bits[11] = (GetCurrentKeyBoardFocus and GetCurrentKeyBoardFocus() ~= nil) and 1 or 0
  bits[12] = interacting and 1 or 0
  bits[13] = editing and 1 or 0
  bits[14] = GetCursorInfo and GetCursorInfo() ~= nil and 1 or 0
  bits[15] = gamepad() and 1 or 0
  putByte(16, byte(isModal and 1 or panelRight))
  putByte(24, byte(x))
  putByte(32, byte(y))
  putByte(40, byte(size))
  putByte(48, byte(0.75))
  putByte(56, 1)
  -- The original addon switches protected UI trees on reload, never mid-combat.
  if go and go.reloadWanted and not InCombatLockdown() and bits[11] == 0 then bits[63] = 1 end
  local ones = 0
  for i = 0, 63 do ones = ones + bits[i] end
  bits[64] = ones % 2
  local jump = ForeverywhereTouchKeyJUMP
  local jx, jy, diameter = 0, 0, 0
  if jump and jump:IsVisible() then
    local l, t, r, b = go.Rect("key:JUMP")
    if l then
      local w, h = go.Screen()
      jx, jy, diameter = (l + r) / (2 * w), (t + b) / (2 * h), (r - l) / h
    end
  end
  putByte(65, byte(jx))
  putByte(73, byte(jy))
  putByte(81, byte(diameter))
  bits[89] = 1
  local jumpOnes = 0
  for i = 65, 89 do jumpOnes = jumpOnes + bits[i] end
  bits[90] = jumpOnes % 2
  return bits
end

local lastBits
local lastScale
local previousTouch
local function emit()
  if RealmDeckMobile.touchHUD then
    local active = touchActive() and not (go and go.reloadWanted)
    RealmDeckMobile.touchHUD:SetShown(active)
    if active then relay:Hide(); lastBits = nil; return end
  end
  if not inWorld then relay:Hide(); lastBits = nil; lastScale = nil; return end
  local bits = frameBits()
  local encoded = {}
  for i = 0, 90 do encoded[i + 1] = bits[i] end
  -- Match ForeverGo's beacon: UIParent uses a 768-unit reference height.
  local _, height = GetPhysicalScreenSize()
  local scale = UIParent:GetEffectiveScale() * (height > 0 and height or 768) / 768
  if not scale or scale <= 0 then scale = 1 end
  local changed = not lastBits or scale ~= lastScale
  if not changed then
    for i = 1, 91 do if encoded[i] ~= lastBits[i] then changed = true; break end end
  end
  if changed then
    relay:ClearAllPoints()
    relay:SetSize(52 / scale, 28 / scale)
    relay:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -16 / scale, -1 / scale)
    for row = 0, 6 do
      for col = 0, 12 do
        local index = row * 13 + col + 1
        local px = 4 / scale
        pixels[index]:ClearAllPoints()
        pixels[index]:SetPoint("TOPLEFT", relay, "TOPLEFT", col * px, -row * px)
        pixels[index]:SetSize(px, px)
        pixels[index]:SetColorTexture(encoded[index] == 1 and 1 or 0, encoded[index] == 1 and 1 or 0, encoded[index] == 1 and 1 or 0, 1)
      end
    end
    relay:Show()
    lastBits = encoded
    lastScale = scale
  end
end

local function interactionAvailable()
  if not (UnitExists and UnitIsInteractable and UnitIsInInteractRange) then return false end
  for _, unit in ipairs({ "softinteract", "target" }) do
    local ok, available = pcall(function()
      return UnitExists(unit) and UnitIsInteractable(unit) and UnitIsInInteractRange(unit) and true or false
    end)
    if ok and available then return true end
  end
  return false
end

local events = CreateFrame("Frame")
events:RegisterEvent("PLAYER_ENTERING_WORLD")
events:RegisterEvent("PLAYER_LEAVING_WORLD")
events:RegisterEvent("PLAYER_REGEN_ENABLED")
events:SetScript("OnEvent", function(_, event)
  if event == "PLAYER_LEAVING_WORLD" then
    leavingWorld, inWorld = true, false
    relay:Hide()
    lastBits = nil
  elseif event == "PLAYER_ENTERING_WORLD" then
    leavingWorld = false
    inWorld = worldAvailable()
  end
  updateInteractBinding()
end)

events:SetScript("OnUpdate", function(_, delta)
  elapsed = elapsed + delta
  if elapsed < 0.1 then return end
  elapsed = 0
  inWorld = not leavingWorld and worldAvailable()
  local currentTouch = touchActive()
  if currentTouch ~= previousTouch then
    previousTouch = currentTouch
    updateInteractBinding()
  end
  interacting = inWorld and interactionAvailable()
  emit()
end)
