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

local function schedule(delay, callback)
  timerSequence = timerSequence + 1
  timers[#timers + 1] = { at = now + math.max(0, delay or 0), sequence = timerSequence, callback = callback }
end

C_Timer = { After = schedule }
function GetTime() return now end

local function newFrame()
  local frame = { scripts = {}, attributes = {}, text = "" }
  function frame:SetSize() end
  function frame:SetPoint() end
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
  if name then _G[name] = frame end
  if name == "WoWForeverAssistantBridgeEditBox" then editBox = frame end
  if name == "WoWForeverAssistantBridgeFocusButton" then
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
function UnitLevel() return 60 end
function GetRealmName() return "Testrealm" end
function GetZoneText() return "Elwynn Forest" end
function GetSubZoneText() return "Goldshire" end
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
SLASH_EMOTE1 = "/wave"
hash_EmoteTokenList = { ["/WAVE"] = true }
hash_SlashCmdList = {
  ["/PVP"] = function(text) lastEffect = "DESPACHO " .. text end,
  ["/ROLL"] = function(text) lastEffect = "ROLL " .. text end,
}
function ChatFrame_ImportAllListsToHash() end
function ChatFrame_ImportEmoteTokensToHash() end
function ChatEdit_ParseText(edit)
  local text = edit:GetText()
  lastInterpreted = text
  local command = text:match("^/(%S+)")
  if command == "wave" then lastEffect = "WAVE" end
  if command == "pvp" then hash_SlashCmdList["/PVP"](edit:GetText()) end
  if command == "roll" then hash_SlashCmdList["/ROLL"](edit:GetText()) end
end

function SendChatMessage(message, channel)
  lastEffect = tostring(channel) .. " " .. tostring(message)
  local event = ({ PARTY = "CHAT_MSG_PARTY", RAID = "CHAT_MSG_RAID", GUILD = "CHAT_MSG_GUILD", CHANNEL = "CHAT_MSG_CHANNEL", WHISPER = "CHAT_MSG_WHISPER_INFORM" })[channel]
  if event then
    schedule(0.1, function()
      if registeredEvents[event] then
        if eventHandler then eventHandler(nil, event, message, "Testhero", nil, nil, nil, nil, nil, 1, nil, nil, nil, UnitGUID("player")) end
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
end

for line in io.lines() do
  local command, value = line:match("^(%S+)%s?(.*)$")
  local response = ""
  if command == "focus" then
    local binding = overrideBindings["CTRL-F12"]
    local button = binding and _G[binding.button]
    if button and button.Click then button:Click() end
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
  else
    io.stderr:write("unknown command: " .. tostring(command) .. "\n")
  end
  io.stdout:write(response, "\n")
  io.stdout:flush()
end
