-- Minimal WoW API simulator for the production assistant bridge addon.
local addonPath = arg and arg[1]
if not addonPath then
  io.stderr:write("usage: texlua tools/assistant-lab/client.lua <addon.lua>\n")
  os.exit(2)
end

local now, timers, timerSequence = 0, {}, 0
local lastEffect, lastInterpreted, focused, selected = nil, nil, false, nil
local registeredEvents = {}
local overrideBindings = {}
local eventHandler
local traceLines = {}
local lastTellTarget
local playerLevel, playerZone, playerSubzone = 60, "Elwynn Forest", "Goldshire"

C_Log = { LogMessage = function(message) traceLines[#traceLines + 1] = message end }

local function schedule(delay, callback)
  timerSequence = timerSequence + 1
  timers[#timers + 1] = { at = now + math.max(0, delay or 0), sequence = timerSequence, callback = callback }
end

C_Timer = { After = schedule }
function GetTime() return now end

local frames = {}
local function newFrame()
  local frame = { scripts = {}, attributes = {}, text = "", cells = {} }
  function frame:SetSize(w, h) self.w, self.h = w, h end
  function frame:GetWidth() return self.w or 1280 end
  function frame:GetHeight() return self.h or 720 end
  function frame:CreateTexture()
    local cell = newFrame()
    local index = #self.cells + 1
    self.cells[index] = '0'
    function cell:SetColorTexture(r, g, b) frame.cells[index] = tostring(4 * r + 2 * g + b) end
    return cell
  end
  function frame:SetPoint() end
  function frame:ClearAllPoints() end
  function frame:SetFrameStrata() end
  function frame:SetAutoFocus() end
  function frame:SetMultiLine() end
  function frame:SetMaxLetters() end
  function frame:SetMaxBytes() end
  function frame:SetAlpha() end
  function frame:EnableKeyboard() end
  function frame:SetAttribute(key, value) self.attributes[key] = value end
  function frame:Hide() self.hidden = true end
  function frame:Show() self.hidden = false end
  function frame:SetScript(name, callback) self.scripts[name] = callback end
  function frame:RegisterForClicks() end
  function frame:RegisterEvent(event) registeredEvents[event] = true end
  function frame:UnregisterEvent(event) registeredEvents[event] = nil end
  function frame:SetFocus() focused = true end
  function frame:ClearFocus() focused = false end
  function frame:HasFocus() return focused end
  function frame:SetText(text)
    self.text = text or ""
    selected = nil
  end
  function frame:GetText() return self.text end
  function frame:HighlightText(first, last)
    selected = self.text:sub((first or 0) + 1, last or #self.text)
  end
  return frame
end

local editBox
function CreateFrame(kind, name)
  local frame = newFrame()
  frames[#frames + 1] = frame
  if name then _G[name] = frame end
  if name == "WoWForeverAssistantBridgeEditBox" then editBox = frame end
if name == "WoWForeverAssistantBridgeFocusButton" then
    function frame:Click() if self.scripts.OnClick then self.scripts.OnClick(self) end end
  end
  if name == "WoWForeverAssistantBridgeHexFocusButton" then
    function frame:Click() if self.scripts.OnClick then self.scripts.OnClick(self) end end
  end
  return frame
end
UIParent = newFrame()
function SetOverrideBindingClick(owner, _, key, buttonName)
  overrideBindings[key] = { owner = owner, button = buttonName }
end

function UnitFullName(unit) if unit == "player" then return "Testhero", "Testrealm" end end
function UnitName(unit) if unit == "player" then return "Testhero", "Testrealm" end end
function UnitGUID(unit) if unit == "player" then return "Player-1-00000001" end end
function UnitClass(unit) if unit == "player" then return "Warrior", "WARRIOR", 1 end end
function UnitRace(unit) if unit == "player" then return "Human", "Human", 1 end end
function UnitLevel() return playerLevel end
function GetSpecialization() return 1 end
function GetSpecializationInfo() return 71, "Arms" end
function GetRealmName() return "Testrealm" end
function GetZoneText() return playerZone end
function GetSubZoneText() return playerSubzone end
function UnitHealth() return 100 end
function UnitHealthMax() return 100 end
function UnitPower() return 100 end
function UnitPowerMax() return 100 end
function UnitPowerType() return 1 end
function UnitAffectingCombat() return false end
function IsInRaid() return false end
function IsInGroup() return false end
function GetNumGroupMembers() return 0 end
function GetInventoryItemID() return nil end
NUM_BAG_SLOTS = 0
function GetContainerNumSlots() return 0 end
C_Map = {
  GetBestMapForUnit = function() return 1429 end,
  GetPlayerMapPosition = function() return { GetXY = function() return 0.42, 0.61 end } end,
  GetMapInfo = function(mapId) if mapId == 1429 then return { mapID = mapId } end end,
}
TomTom = {
  AddWaypoint = function(_, mapId, x, y, options)
    lastEffect = "WAYPOINT " .. tostring(mapId) .. " " .. tostring(x * 100) .. " " .. tostring(y * 100) .. " " .. tostring(options.title)
    return "lab-waypoint"
  end,
  IsValidWaypoint = function(_, uid) return uid == "lab-waypoint" end,
}

SecureCmdList = { EMOTE = true }
C_ChatInfo = { PerformEmote = function(token)
  if token ~= "SIT" then return false end
  lastEffect = "EMOTE SIT"
  return true
end }
SLASH_EMOTE1 = "/wave"
hash_EmoteTokenList = { ["/WAVE"] = true }
hash_SlashCmdList = {
  ["/PVP"] = function(text) lastEffect = "DESPACHO " .. text end,
  ["/ROLL"] = function(text) lastEffect = "ROLL " .. text end,
}
function ChatFrame_ImportAllListsToHash() end
function ChatFrame_ImportEmoteTokensToHash() end
function ChatEdit_GetLastTellTarget() return lastTellTarget end
function ChatEdit_ParseText(edit)
  local text = edit:GetText()
  lastInterpreted = text
  local command = text:match("^/(%S+)")
  if command == "wave" then lastEffect = "WAVE" end
  if command == "pvp" then hash_SlashCmdList["/PVP"](edit:GetText()) end
  if command == "roll" then hash_SlashCmdList["/ROLL"](edit:GetText()) end
end

function SendChatMessage(message, channel, _, target)
  lastEffect = tostring(channel) .. (target and (" " .. target) or "") .. " " .. tostring(message)
  local event = ({ PARTY = "CHAT_MSG_PARTY", RAID = "CHAT_MSG_RAID", GUILD = "CHAT_MSG_GUILD", CHANNEL = "CHAT_MSG_CHANNEL", WHISPER = "CHAT_MSG_WHISPER_INFORM" })[channel]
  if event then
    schedule(0.1, function()
      if registeredEvents[event] then
        if eventHandler then eventHandler(nil, event, message, channel == "WHISPER" and target or "Testhero", nil, nil, nil, nil, nil, 1, nil, nil, nil, UnitGUID("player")) end
      end
    end)
  end
end

local originalCreateFrame = CreateFrame
CreateFrame = function(kind, name, ...)
  local frame = originalCreateFrame(kind, name, ...)
  if kind == "Frame" then
    local setScript = frame.SetScript
    function frame:SetScript(scriptName, callback)
      setScript(self, scriptName, callback)
      if scriptName == "OnEvent" then eventHandler = callback end
    end
  end
  return frame
end

local ok, err = pcall(dofile, addonPath)
if not ok then
  io.stderr:write("addon load failed: " .. tostring(err) .. "\n")
  os.exit(1)
end

local function advance(seconds)
  local target = now + math.max(0, seconds)
  while true do
    local nextIndex
    for index, timer in ipairs(timers) do
      if timer.at <= target and (not nextIndex or timer.at < timers[nextIndex].at or timer.at == timers[nextIndex].at and timer.sequence < timers[nextIndex].sequence) then
        nextIndex = index
      end
    end
    if not nextIndex then break end
    local timer = table.remove(timers, nextIndex)
    now = timer.at
    timer.callback()
  end
  now = target
  for _, frame in ipairs(frames) do
    if not frame.hidden and frame.scripts.OnUpdate then frame.scripts.OnUpdate(frame, seconds) end
  end
end

for line in io.lines() do
  local command, value = line:match("^(%S+)%s?(.*)$")
  local response = ""
  if command == "focus" then
    local binding = overrideBindings["CTRL-F12"]
    local button = binding and _G[binding.button]
    if button and button.Click then button:Click() end
  elseif command == "focushex" then
    local binding = overrideBindings["CTRL-F11"]
    local button = binding and _G[binding.button]
    if button and button.Click then button:Click() end
  elseif command == "type" then
    local hexBox = _G.WoWForeverAssistantBridgeHexEditBox
    if hexBox and hexBox:HasFocus() and hexBox.scripts.OnChar then
      for index = 1, #value do hexBox.scripts.OnChar(hexBox, value:sub(index, index)) end
    else
      io.stderr:write("type ignored: hex editbox is not focused\n")
    end
  elseif command == "target" then
    lastTellTarget = value ~= "none" and value or nil
  elseif command == "paste" then
    if editBox and focused then
      editBox:SetText(value)
      if editBox.scripts.OnTextChanged then editBox.scripts.OnTextChanged(editBox, true) end
    else
      io.stderr:write("paste ignored: editbox is not focused\n")
    end
  elseif command == "copy" then
    if editBox and focused then
      response = selected or ""
      if editBox.scripts.OnKeyUp then editBox.scripts.OnKeyUp(editBox, "C") end
      advance(0)
    end
  elseif command == "tick" then
    advance(tonumber(value) or 0)
  elseif command == "effect" then
    response, lastEffect = lastEffect or "", nil
  elseif command == "interpreted" then
    response, lastInterpreted = lastInterpreted or "", nil
  elseif command == "traces" then
    response = table.concat(traceLines, "\t")
  elseif command == "contexts" then
    local contexts = {}
    for _, line in ipairs(traceLines) do
      if line:sub(1, #"REALMDECK_CONTEXT_V1 ") == "REALMDECK_CONTEXT_V1 " then contexts[#contexts + 1] = line end
    end
    response = table.concat(contexts, "\t")
  elseif command == "event" then
    local event, argument = value:match("^(%S+)%s?(.*)$")
    if eventHandler and registeredEvents[event] then
      if event == "PLAYER_LEVEL_UP" then playerLevel = tonumber(argument) or playerLevel end
      eventHandler(nil, event, tonumber(argument))
    end
  elseif command == "zone" then
    playerZone, playerSubzone = value:match("^([^|]*)|?(.*)$")
    if playerSubzone == "" then playerSubzone = playerZone end
  elseif command == "pixels" then
    for _, frame in ipairs(frames) do
      if #frame.cells == 56 then response = table.concat(frame.cells):gsub("7", "1"); break end
    end
  else
    io.stderr:write("unknown command: " .. tostring(command) .. "\n")
  end
  io.stdout:write(response, "\n")
  io.stdout:flush()
end
