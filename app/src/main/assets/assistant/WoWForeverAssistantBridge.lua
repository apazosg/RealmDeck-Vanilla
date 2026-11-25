local function split(value)
  local result = {}
  for part in string.gmatch(value .. "|", "(.-)|") do
    table.insert(result, part)
  end
  return result
end

local function decodeHex(value)
  if #value % 2 ~= 0 or value:find("[^0-9a-fA-F]") then return nil end
  local bytes = {}
  for i = 1, #value, 2 do
    bytes[#bytes + 1] = string.char(tonumber(value:sub(i, i + 1), 16))
  end
  return table.concat(bytes)
end

local function json(value)
  local kind = type(value)
  if value == nil then return "null" end
  if kind == "boolean" then return value and "true" or "false" end
  if kind == "number" then
    if value ~= value or value == math.huge or value == -math.huge then return "null" end
    return tostring(value)
  end
  if kind == "string" then
    return '"' .. value:gsub('[%z\1-\31\\"]', function(char)
      local escapes = { ['\\'] = '\\\\', ['"'] = '\\"', ['\b'] = '\\b', ['\f'] = '\\f', ['\n'] = '\\n', ['\r'] = '\\r', ['\t'] = '\\t' }
      return escapes[char] or string.format("\\u%04x", string.byte(char))
    end) .. '"'
  end
  if kind ~= "table" then return "null" end
  local count, max = 0, 0
  local metadata = getmetatable(value)
  local forceObject = metadata and metadata.__jsonObject
  local arrayLength = metadata and metadata.__jsonArrayLength
  for key in pairs(value) do
    count = count + 1
    if type(key) ~= "number" or key < 1 or key % 1 ~= 0 then max = -1 elseif key > max then max = key end
  end
  local parts = {}
  if (arrayLength ~= nil or count == max) and not forceObject then
    for i = 1, arrayLength or max do parts[#parts + 1] = json(value[i]) end
    return "[" .. table.concat(parts, ",") .. "]"
  end
  local keys = {}
  for key in pairs(value) do keys[#keys + 1] = key end
  table.sort(keys)
  for _, key in ipairs(keys) do parts[#parts + 1] = json(tostring(key)) .. ":" .. json(value[key]) end
  return "{" .. table.concat(parts, ",") .. "}"
end

local function array(length)
  return setmetatable({}, { __jsonArrayLength = length })
end

local function append(target, value)
  local metadata = getmetatable(target)
  local index = metadata.__jsonArrayLength + 1
  target[index] = value
  metadata.__jsonArrayLength = index
end

local frame = CreateFrame("Frame")
local edit = CreateFrame("EditBox", "WoWForeverAssistantBridgeEditBox", UIParent, "ChatFrameEditBoxTemplate")
edit:SetSize(1, 1)
edit:SetPoint("CENTER")
edit:SetAutoFocus(false)
edit:SetMultiLine(false)
edit:SetMaxLetters(0)
edit:SetMaxBytes(0)
edit:SetAlpha(0)
edit:EnableKeyboard(true)
edit:SetAttribute("chatType", "SAY")
edit:SetAttribute("stickyType", "SAY")
edit:Hide()
local hexEdit = CreateFrame("EditBox", "WoWForeverAssistantBridgeHexEditBox", UIParent, "ChatFrameEditBoxTemplate")
hexEdit:SetSize(1, 1)
hexEdit:SetPoint("CENTER")
hexEdit:SetAutoFocus(false)
hexEdit:SetMultiLine(false)
hexEdit:SetMaxLetters(0)
hexEdit:SetMaxBytes(0)
hexEdit:SetAlpha(0)
hexEdit:EnableKeyboard(true)
hexEdit:Hide()
local hexInput, hexActive, hexRequest = "", false, false
local focusSerial = 0
local trace
local function safeTrace(stage, status, data)
  if trace then pcall(trace, stage, status, data) end
end
local function releaseFocus()
  focusSerial = focusSerial + 1
  edit:ClearFocus()
  safeTrace("focus", "cleared")
end
local function focusTransport()
  hexActive, hexRequest = false, false
  hexEdit:ClearFocus()
  hexEdit:Hide()
  safeTrace("focus", "binding_activated")
  edit:Show()
  edit:SetFocus()
  focusSerial = focusSerial + 1
  local current = focusSerial
  C_Timer.After(0.5, function()
    if focusSerial == current then
      safeTrace("focus", "watchdog_timeout", { timeoutMs = 500 })
      releaseFocus()
    end
  end)
end
local function focusHexTransport()
  hexInput, hexActive, hexRequest = "", true, false
  edit:ClearFocus()
  edit:Hide()
  hexEdit:SetText("")
  hexEdit:Show()
  hexEdit:SetFocus()
end
local focusButton = CreateFrame("Button", "WoWForeverAssistantBridgeFocusButton", UIParent, "SecureActionButtonTemplate")
focusButton:RegisterForClicks("AnyDown")
focusButton:SetScript("OnClick", focusTransport)
if SetOverrideBindingClick then
  SetOverrideBindingClick(frame, true, "CTRL-F12", "WoWForeverAssistantBridgeFocusButton")
end
local hexFocusButton = CreateFrame("Button", "WoWForeverAssistantBridgeHexFocusButton", UIParent, "SecureActionButtonTemplate")
hexFocusButton:RegisterForClicks("AnyDown")
hexFocusButton:SetScript("OnClick", focusHexTransport)
if SetOverrideBindingClick then
  SetOverrideBindingClick(frame, true, "CTRL-F11", "WoWForeverAssistantBridgeHexFocusButton")
end

local latencySession = string.format("%08x-%08x", math.floor((GetTime and GetTime() or 0) * 1000), math.random(0, 0x7fffffff))
if C_Log and C_Log.LogMessage then
  pcall(C_Log.LogMessage, "REALMDECK_LATENCY_V1 boot|" .. latencySession)
end

WoWForeverAssistantBridgeDB = WoWForeverAssistantBridgeDB or {}

local requestId, nonce, phase, acknowledgedStatus
local generation = 0
local results = {}
local pending
local processingCommand = false
local traceEvents, traceSequence, traceStarted = array(0), 0, 0

-- Transient UI texture marker: nonce prefix plus cumulative protocol-stage bits.
local markerStages, markerNonce, markerCells = 0, nil, {}
local terminalCodes = { ok = 1, tomtom_missing = 2, invalid_waypoint = 3, api_error = 4,
  invalid_chat = 5, chat_error = 6, chat_uncertain = 7, chat_timeout = 8,
  command_error = 9, command_uncertain = 10, duplicate_mismatch = 11,
  dispatch_error = 12, invalid_command = 13 }
local marker = CreateFrame("Frame", nil, UIParent)
marker:SetPoint("TOPLEFT", UIParent, "TOPLEFT", 0, 0)
marker:SetSize(UIParent:GetWidth() * 0.42, UIParent:GetHeight() * 0.025)
for i = 1, 56 do
  local cell = marker:CreateTexture(nil, "OVERLAY")
  cell:SetPoint("LEFT", marker, "LEFT", (i - 1) * marker:GetWidth() / 56, 0)
  cell:SetSize(marker:GetWidth() / 56, marker:GetHeight())
  markerCells[i] = cell
end
marker:Hide()

local function publishMarker(stage)
  if stage then markerStages = markerStages + (markerStages % (stage * 2) < stage and stage or 0) end
  if not markerNonce then return end
  local bytes = { 0xD3 }
  for shift = 3, 0, -1 do bytes[#bytes + 1] = math.floor(markerNonce / (256 ^ shift)) % 256 end
  bytes[#bytes + 1] = markerStages
  local checksum = 0x5A
  for i = 1, #bytes do
    local a, b, xor = checksum, bytes[i], 0
    for j = 0, 7 do
      if a % 2 ~= b % 2 then xor = xor + 2 ^ j end
      a, b = math.floor(a / 2), math.floor(b / 2)
    end
    checksum = xor
  end
  bytes[#bytes + 1] = checksum
  local index = 1
  for i = 1, #bytes do
    for shift = 7, 0, -1 do
      local on = math.floor(bytes[i] / (2 ^ shift)) % 2 == 1
      markerCells[index]:SetColorTexture(on and 1 or 0, on and 1 or 0, on and 1 or 0, 1)
      index = index + 1
    end
  end
  marker:Show()
end

local function publishTerminal(status)
  local code = terminalCodes[status] or terminalCodes.dispatch_error
  markerStages = math.floor(markerStages / 16) * 16 + markerStages % 16
  local bytes = { 0xD3 }
  for shift = 3, 0, -1 do bytes[#bytes + 1] = math.floor(markerNonce / (256 ^ shift)) % 256 end
  bytes[#bytes + 1] = code * 16 + markerStages % 16
  local checksum = 0x5A
  for i = 1, #bytes do
    local a, b, xor = checksum, bytes[i], 0
    for j = 0, 7 do
      if a % 2 ~= b % 2 then xor = xor + 2 ^ j end
      a, b = math.floor(a / 2), math.floor(b / 2)
    end
    checksum = xor
  end
  bytes[#bytes + 1] = checksum
  local index = 1
  for i = 1, #bytes do
    for shift = 7, 0, -1 do
      local on = math.floor(bytes[i] / (2 ^ shift)) % 2 == 1
      markerCells[index]:SetColorTexture(on and 1 or 0, on and 1 or 0, on and 1 or 0, 1)
      index = index + 1
    end
  end
  marker:Show()
end

local function markerForAttempt(value)
  local prefix = value and value:match("^([%x][%x][%x][%x][%x][%x][%x][%x])")
  markerNonce = prefix and tonumber(prefix, 16) or nil
  markerStages = 0
  publishMarker(1)
  local shown = markerNonce
  C_Timer.After(8, function() if markerNonce == shown then marker:Hide() end end)
end

local function emitTrace(targetId, targetNonce, event)
  if not targetId or not targetNonce or not C_Log or not C_Log.LogMessage then return end
  local ok, line = pcall(json, { v = 1, requestId = targetId, nonce = targetNonce, event = event })
  if ok and type(line) == "string" then
    pcall(C_Log.LogMessage, "REALMDECK_TRACE_V1 " .. line)
  end
end

local function uuidTokens(text)
  local tokens = {}
  for value in text:gmatch("[%x][%x][%x][%x][%x][%x][%x][%x]%-[%x][%x][%x][%x]%-[%x][%x][%x][%x]%-[%x][%x][%x][%x]%-[%x][%x][%x][%x][%x][%x][%x][%x][%x][%x][%x][%x]") do
    tokens[#tokens + 1] = value
  end
  return tokens
end

local function traceStartInput(text, status, reason)
  local ids = uuidTokens(text)
  if #ids < 2 then return end
  traceSequence = traceSequence + 1
  emitTrace(ids[1], ids[2], {
    seq = traceSequence, elapsedMs = 0, stage = "transport_parse", status = status,
    data = { phase = "start", reason = reason, byteCount = #text,
      separatorCount = select(2, text:gsub("|", "")), uuidCount = #ids },
  })
end

local function recordReceipt(field)
  if not requestId or not nonce then return end
  local key = requestId .. "|" .. nonce
  local receipt = WoWForeverAssistantBridgeDB[key]
  if type(receipt) ~= "table" then
    receipt = { requestId = requestId, nonce = nonce }
    WoWForeverAssistantBridgeDB[key] = receipt
  end
  receipt[field] = true
end

trace = function(stage, status, data)
  pcall(function()
    traceSequence = traceSequence + 1
    local event = { seq = traceSequence,
      elapsedMs = math.max(0, math.floor(((GetTime and GetTime() or traceStarted) - traceStarted) * 1000)),
      stage = stage, status = status, data = data }
    append(traceEvents, event)
    emitTrace(requestId, nonce, event)
  end)
end

local function traceMetadata()
  local ok, value = pcall(json, { v = 1, events = traceEvents })
  return ok and value or nil
end

local function luaError(err)
  local message = tostring(err)
  return { class = "lua_error", message = message,
    stackTrace = debug and debug.traceback and debug.traceback(message, 2) or message }
end

local allowedCommands = {
  sit = true, kneel = true, sleep = true, dance = true, wave = true, salute = true,
  bow = true, cheer = true, laugh = true, thank = true, pvp = true, duel = true,
  yield = true, target = true, follow = true, assist = true, invite = true,
  uninvite = true, readycheck = true, roll = true, dismount = true,
  mountspecial = true, afk = true, dnd = true, reload = true, played = true, who = true,
}
local secureCommandAliases = {}
if SecureCmdList then
  for key in pairs(SecureCmdList) do
    local index = 1
    local alias = _G["SLASH_" .. key .. index]
    while alias do
      secureCommandAliases[string.upper(alias)] = true
      index = index + 1
      alias = _G["SLASH_" .. key .. index]
    end
  end
end

local function closeTransport()
  generation = generation + 1
  requestId, nonce, phase = nil, nil, nil
  acknowledgedStatus = nil
  hexActive, hexRequest = false, false
  hexEdit:ClearFocus()
  hexEdit:Hide()
  marker:Hide()
  markerNonce = nil
  markerStages = 0
  edit:SetText("")
  releaseFocus()
  edit:Hide()
end

local function acknowledge(status)
  if not requestId or not nonce then return end
  phase = "ack"
  acknowledgedStatus = status
  if status ~= "ready" and status ~= "ok" then publishMarker(2) end
  if status == "ready" then publishMarker(4) end
  safeTrace("acknowledgement", status)
  if hexRequest then
    publishTerminal(status)
    hexRequest = false
    hexEdit:ClearFocus()
    hexEdit:Hide()
    return
  end
  local response = "WFBRIDGE:1:" .. requestId .. ":" .. nonce .. ":" .. status
  if status == "ready" then recordReceipt("readyGenerated") end
  local metadata = traceMetadata()
  if metadata then response = response .. "|trace:" .. metadata end
  edit:SetText(response)
  edit:HighlightText()
  edit:Show()
  releaseFocus()
end

local function acknowledgeCached(entry)
  if phase == "payload" then acknowledge(entry.result) end
end

local function ownNames()
  local name, realm
  if UnitFullName then name, realm = UnitFullName("player") end
  if not name then name, realm = UnitName("player") end
  if realm and realm ~= "" then return name, name .. "-" .. realm end
  local currentRealm = GetRealmName and GetRealmName()
  return name, currentRealm and currentRealm ~= "" and (name .. "-" .. currentRealm) or name
end

local function samePlayer(sender, senderGuid)
  local guid = UnitGUID and UnitGUID("player")
  if guid and senderGuid then return guid == senderGuid end
  local name, fullName = ownNames()
  if sender == fullName then return true end
  return sender == name
end

local function unregisterPendingEvents(entry)
  for event in pairs(entry.events) do
    frame:UnregisterEvent(event)
  end
end

local function chatResult(_, event, message, sender, _, channelName, _, _, _, channelIndex, _, _, _, senderGuid)
  local current = pending
  if not current or not current.events[event] or message ~= current.text then return end
  if current.channel == "reply" then
    if sender ~= current.target then return end
  elseif not samePlayer(sender, senderGuid) then
    return
  end
  if current.channel == "general" and channelIndex ~= 1 then return end

  pending = nil
  unregisterPendingEvents(current)
  current.entry.result = "ok"
  if requestId == current.id and nonce == current.nonce and phase == "payload" then
    safeTrace("chat_echo", "confirmed", { channel = current.channel })
    acknowledgeCached(current.entry)
  end
end

local function dispatchCommand(command, argument)
  trace("command_dispatch", "started", { command = command, argument = argument })
  if not allowedCommands[command] or (command == "duel" or command == "invite") and argument ~= "" then
    return false, "command_error"
  end
  if command == "sit" and argument == "" and C_ChatInfo and C_ChatInfo.PerformEmote then
    local ok, accepted = pcall(C_ChatInfo.PerformEmote, "SIT")
    trace("sit_emote", not ok and "exception" or accepted == true and "accepted" or accepted == false and "rejected" or "unconfirmed")
    if not ok then trace("sit_emote", "error", luaError(accepted)) end
    return true, not ok and "command_uncertain" or accepted == true and "ok" or accepted == false and "command_error" or "command_uncertain"
  end
  if not ChatEdit_ParseText or not ChatFrame_ImportAllListsToHash then return false, "command_error" end
  local slash = "/" .. command
  local slashKey = string.upper(slash)
  ChatFrame_ImportAllListsToHash()
  if ChatFrame_ImportEmoteTokensToHash then ChatFrame_ImportEmoteTokensToHash() end
  local registered = secureCommandAliases[slashKey] or
    hash_SlashCmdList and hash_SlashCmdList[slashKey] or
    hash_EmoteTokenList and hash_EmoteTokenList[slashKey]
  if not registered then return false, "command_error" end
  local slashText = "/" .. command .. (argument ~= "" and (" " .. argument) or "")
  edit:SetText(slashText)
  processingCommand = true
  local ok = pcall(ChatEdit_ParseText, edit, 1)
  processingCommand = false
  return true, ok and "ok" or "command_uncertain"
end

local function dispatch(fields)
  local kind, id, attempt = fields[1], fields[3], fields[4]
  if kind == "payload" then
    local mapId = tonumber(fields[5])
    local x, y = tonumber(fields[6]), tonumber(fields[7])
    local name = decodeHex(fields[8] or "")
    trace("tomtom", "requested", { mapId = mapId, x = x, y = y, name = name })
    if #fields ~= 8 or fields[2] ~= "1" or id ~= requestId or attempt ~= nonce or
        not mapId or mapId <= 0 or mapId % 1 ~= 0 or not x or not y or not name or name == "" or
        x ~= x or y ~= y or x < 0 or x > 100 or y < 0 or y > 100 or
        not C_Map or not C_Map.GetMapInfo or not C_Map.GetMapInfo(mapId) then
      acknowledge("invalid_waypoint")
      return
    end
    if not TomTom or not TomTom.AddWaypoint or not TomTom.IsValidWaypoint then
      trace("tomtom", "api_unavailable", { addWaypoint = TomTom and TomTom.AddWaypoint ~= nil or false, isValidWaypoint = TomTom and TomTom.IsValidWaypoint ~= nil or false })
      acknowledge("tomtom_missing")
      return
    end
    local ok, valid = pcall(function()
      local uid = TomTom:AddWaypoint(mapId, x / 100, y / 100,
        { title = name, from = "WoWForeverAssistantBridge" })
      return uid and TomTom:IsValidWaypoint(uid)
    end)
    if not ok then trace("tomtom", "api_error", luaError(valid)); acknowledge("api_error")
    elseif not valid then trace("tomtom", "validation_failed"); acknowledge("invalid_waypoint")
    else trace("tomtom", "confirmed"); acknowledge("ok") end
    return
  end

  if (kind ~= "chat" and kind ~= "command") or fields[2] ~= "1" or
      id ~= requestId or attempt ~= nonce then
    acknowledge("dispatch_error")
    return
  end

  local content = decodeHex(fields[6] or "")
  if not content then acknowledge("dispatch_error"); return end
  local action = fields[5]
  if kind == "command" and not allowedCommands[action] then
    acknowledge(hexRequest and "invalid_command" or "command_error")
    return
  end
  local fingerprint = kind .. "|" .. action .. "|" .. content
  local previous = results[id]
  if previous then
    if previous.fingerprint ~= fingerprint then acknowledge("duplicate_mismatch")
    elseif previous.result == "pending" and pending and pending.id == id and pending.fingerprint == fingerprint then
      pending.nonce = attempt
      previous.nonce = attempt
    else acknowledgeCached(previous) end
    return
  end
  if pending then acknowledge("dispatch_error"); return end

  if kind == "chat" then
    -- The chat API counts UTF-8 bytes; never let it silently truncate a message.
    if content == "" or #content > 255 or content:find("[\r\n]") then
      acknowledge("invalid_chat")
      return
    end
    local routes = {
      party = { "PARTY", "CHAT_MSG_PARTY", "CHAT_MSG_PARTY_LEADER" },
      raid = { "RAID", "CHAT_MSG_RAID", "CHAT_MSG_RAID_LEADER" },
      guild = { "GUILD", "CHAT_MSG_GUILD" },
      general = { "CHANNEL", "CHAT_MSG_CHANNEL" },
      reply = { "WHISPER", "CHAT_MSG_WHISPER_INFORM" },
    }
    local route = routes[action]
    local target
    if action == "reply" then
      if not ChatEdit_GetLastTellTarget or not SendChatMessage then acknowledge("chat_error"); return end
      target = ChatEdit_GetLastTellTarget()
      if not target or target == "" then acknowledge("chat_error"); return end
    elseif not route or not SendChatMessage then
      acknowledge("chat_error")
      return
    end

    trace("chat_dispatch", "started", { channel = action, text = content })
    local entry = { fingerprint = fingerprint, result = "pending", id = id, nonce = attempt }
    results[id] = entry
    pending = { id = id, nonce = attempt, fingerprint = fingerprint, text = content, entry = entry,
      events = {}, channel = action, target = target }
    if route then
      frame:RegisterEvent(route[2])
      pending.events[route[2]] = true
      if route[3] then
        frame:RegisterEvent(route[3])
        pending.events[route[3]] = true
      end
    else
      frame:RegisterEvent("CHAT_MSG_WHISPER_INFORM")
      pending.events.CHAT_MSG_WHISPER_INFORM = true
    end

    local ok, sendError = pcall(function()
      if action == "general" then SendChatMessage(content, route[1], nil, 1)
      elseif action == "reply" then SendChatMessage(content, route[1], nil, target)
      else SendChatMessage(content, route[1]) end
    end)
    if not ok then
      trace("chat_dispatch", "error", luaError(sendError))
      entry.result = "chat_uncertain"
      local failed = pending
      pending = nil
      if failed then unregisterPendingEvents(failed) end
      acknowledge("chat_uncertain")
      return
    end
    C_Timer.After(5, function()
      if pending and pending.id == id and pending.fingerprint == fingerprint then
        local expired = pending
        pending = nil
        unregisterPendingEvents(expired)
        entry.result = "chat_timeout"
        if requestId == id and nonce == entry.nonce and phase == "payload" then
          safeTrace("chat_echo", "timeout", { timeoutMs = 5000, channel = action })
          acknowledge("chat_timeout")
        end
      end
    end)
    return
  end

  local entry = { fingerprint = fingerprint, result = "dispatch_error" }
  trace("command_dispatch", "requested", { command = action, argument = content })
  results[id] = entry
  local ok, dispatched, status = pcall(dispatchCommand, action, content)
  if not ok or not dispatched then
    trace("command_dispatch", "error", luaError(dispatched))
    results[id] = nil
    acknowledge("command_error")
    return
  end
  entry.result = status
  trace("command_dispatch", status == "ok" and "dispatched" or "uncertain")
  acknowledge(entry.result)
end

local function receiveHexCharacter(char)
  if not hexActive then return end
  if char == "z" then
    local encoded = hexInput
    hexActive = false
    hexEdit:ClearFocus()
    hexEdit:Hide()
    local wire = decodeHex(encoded)
    local fields = wire and split(wire) or {}
    local id, attempt = fields[3], fields[4]
    if id and attempt and id ~= "" and attempt ~= "" then
      requestId, nonce, phase = id, attempt, "payload"
      hexRequest = true
      traceEvents = array(0)
      traceStarted = GetTime and GetTime() or 0
      markerForAttempt(attempt)
      trace("hex_transport", "payload_received", { characterCount = #encoded, byteCount = wire and #wire or 0 })
      trace("hex_transport", "terminator_received", { characterCount = #encoded, byteCount = wire and #wire or 0 })
      trace("transport_parse", wire and "decoded" or "invalid_hex", { kind = fields[1], fieldCount = #fields })
      trace("dispatch", "started", { kind = fields[1] })
      local ok, err = pcall(dispatch, fields)
      if not ok then trace("dispatch", "error", luaError(err)); acknowledge("dispatch_error") end
    else
      safeTrace("hex_transport", "invalid_payload", { characterCount = #encoded, reason = wire and "missing_identity" or "invalid_hex" })
    end
    return
  end
  if not char:match("^[%x]$") then
    safeTrace("hex_transport", "invalid_character", { character = char, characterCount = #hexInput })
    return
  end
  hexInput = hexInput .. string.lower(char)
  hexEdit:SetText(hexInput)
end

do
  local contextEvents = {
    PLAYER_ENTERING_WORLD = true, PLAYER_LEVEL_UP = true,
    ZONE_CHANGED = true, ZONE_CHANGED_INDOORS = true, ZONE_CHANGED_NEW_AREA = true,
  }
  local raster = CreateFrame("Frame", nil, UIParent)
  raster:SetFrameStrata("TOOLTIP")
  local markerParent = WorldFrame or UIParent
  local worldMarker = CreateFrame("Frame", nil, markerParent)
  worldMarker:SetFrameStrata("TOOLTIP")
  local markerCells = {}
  local markerColors = {
    { 1, 0, 0 }, { 0, 1, 0 }, { 0, 0, 1 },
    { 1, 1, 0 }, { 0, 1, 1 }, { 1, 0, 1 },
    { 1, 1, 1 }, { 0, 0, 0 }, { 1, 0.5, 0 },
  }
  for index, color in ipairs(markerColors) do
    local cell = worldMarker:CreateTexture(nil, "OVERLAY")
    cell:SetColorTexture(color[1], color[2], color[3], 1)
    markerCells[index] = cell
  end
  local function resizeWorldMarker()
    local parentWidth, parentHeight = markerParent:GetWidth(), markerParent:GetHeight()
    local physicalWidth, physicalHeight = parentWidth, parentHeight
    if GetPhysicalScreenSize then
      local width, height = GetPhysicalScreenSize()
      if width and height and width > 0 and height > 0 then
        physicalWidth, physicalHeight = width, height
      end
    end
    local unitX, unitY = parentWidth / physicalWidth, parentHeight / physicalHeight
    worldMarker:SetSize(9 * unitX, 9 * unitY)
    worldMarker:ClearAllPoints()
    worldMarker:SetPoint("TOPRIGHT", markerParent, "TOPRIGHT", -unitX, -unitY)
    for index, cell in ipairs(markerCells) do
      cell:SetSize(3 * unitX, 3 * unitY)
      cell:ClearAllPoints()
      cell:SetPoint("TOPLEFT", worldMarker, "TOPLEFT", ((index - 1) % 3) * 3 * unitX, -math.floor((index - 1) / 3) * 3 * unitY)
    end
  end
  resizeWorldMarker()
  worldMarker:Hide()
  local rasterWidth, rasterHeight = 72, 24
  local rasterCells, rendered = {}, {}
  local rasterSession, heartbeat, elapsed = 0, 0, 0
  local inWorld = false
  local function resizeRaster()
    local width, height = UIParent:GetWidth(), UIParent:GetHeight()
    raster:SetSize(width * 0.36, height * 0.105)
    raster:ClearAllPoints()
    raster:SetPoint("TOPLEFT", UIParent, "TOPLEFT", width * 0.32, -height * 0.034)
    local cellWidth, cellHeight = width * 0.36 / rasterWidth, height * 0.105 / rasterHeight
    for row = 1, rasterHeight do
      for column = 1, rasterWidth do
        local index = (row - 1) * rasterWidth + column
        local cell = rasterCells[index]
        cell:ClearAllPoints()
        cell:SetPoint("TOPLEFT", raster, "TOPLEFT", (column - 1) * cellWidth, -(row - 1) * cellHeight)
        cell:SetSize(cellWidth, cellHeight)
      end
    end
  end
  for row = 1, rasterHeight do
    for column = 1, rasterWidth do
      local index = (row - 1) * rasterWidth + column
      local cell = raster:CreateTexture(nil, "OVERLAY")
      rasterCells[index] = cell
      rendered[index] = -1
    end
  end
  resizeRaster()
  raster:Hide()

  local pulseUntil = 0
  local captureContext, publishRaster
  local function startRasterPulse()
    if not inWorld then return end
    rasterSession = rasterSession >= 0xffffffff and 1 or rasterSession + 1
    heartbeat, elapsed = 0, 0
    pulseUntil = (GetTime and GetTime() or 0) + 0.5
    local context = captureContext(nil, nil, true)
    publishRaster(context and json(context))
  end
  local function putByte(bytes, value)
    bytes[#bytes + 1] = string.char(value % 256)
  end
  publishRaster = function(encoded)
    if not encoded or #encoded > 563 then raster:Hide(); return end
    local packet = { "RDC", string.char(1) }
    for shift = 3, 0, -1 do putByte(packet, math.floor(rasterSession / (256 ^ shift))) end
    putByte(packet, math.floor(heartbeat / 256))
    putByte(packet, heartbeat)
    putByte(packet, math.floor(#encoded / 256))
    putByte(packet, #encoded)
    packet[#packet + 1] = encoded
    local body = table.concat(packet)
    local sum1, sum2 = 0, 0
    for index = 1, #body do
      sum1 = (sum1 + string.byte(body, index)) % 255
      sum2 = (sum2 + sum1) % 255
    end
    local bytes = body .. string.char(sum2, sum1)
    local byteIndex, bitOffset = 1, 7
    for row = 1, rasterHeight do
      for column = 1, rasterWidth do
        local symbol
        if row == 1 or row == rasterHeight or column == 1 or column == rasterWidth then
          if row == 1 and column == 1 then symbol = 1
          elseif row == 1 and column == rasterWidth then symbol = 2
          elseif row == rasterHeight and column == 1 then symbol = 4
          elseif row == rasterHeight and column == rasterWidth then symbol = 6
          else symbol = 7 end
        else
          symbol = 0
          if byteIndex <= #bytes then
            for _ = 1, 3 do
              local value = string.byte(bytes, byteIndex) or 0
              symbol = symbol * 2 + (math.floor(value / (2 ^ bitOffset)) % 2)
              bitOffset = bitOffset - 1
              if bitOffset < 0 then bitOffset, byteIndex = 7, byteIndex + 1 end
            end
          end
        end
        local index = (row - 1) * rasterWidth + column
        if rendered[index] ~= symbol then
          rasterCells[index]:SetColorTexture(math.floor(symbol / 4), math.floor(symbol / 2) % 2, symbol % 2, 1)
          rendered[index] = symbol
        end
      end
    end
    raster:Show()
  end
  captureContext = function(event, eventLevel, includeMap)
    local name = UnitName and UnitName("player")
    if not name or name == "" or name == UNKNOWNOBJECT then return end
    local specialization
    if GetSpecialization and GetSpecializationInfo then
      local index = GetSpecialization()
      if index then local _, label = GetSpecializationInfo(index); specialization = label end
    elseif GetPrimaryTalentTree and GetTalentTreeInfo then
      local index = GetPrimaryTalentTree()
      if index then specialization = GetTalentTreeInfo(index) end
    end
    local context = {
      name = name,
      class = UnitClass and UnitClass("player"),
      race = UnitRace and UnitRace("player"),
      specialization = specialization,
      level = event == "PLAYER_LEVEL_UP" and eventLevel or UnitLevel and UnitLevel("player"),
      zone = GetZoneText and GetZoneText(),
      subzone = GetSubZoneText and GetSubZoneText(),
    }
    if includeMap and C_Map and C_Map.GetBestMapForUnit and C_Map.GetPlayerMapPosition then
      local ok, mapId, x, y = pcall(function()
        local currentMap = C_Map.GetBestMapForUnit("player")
        local position = currentMap and C_Map.GetPlayerMapPosition(currentMap, "player")
        if not position or not position.GetXY then return end
        local px, py = position:GetXY()
        return currentMap, px and px * 100, py and py * 100
      end)
      if ok and type(mapId) == "number" and mapId > 0 and mapId % 1 == 0 and
          type(x) == "number" and x == x and x ~= math.huge and x ~= -math.huge and x >= 0 and x <= 100 and
          type(y) == "number" and y == y and y ~= math.huge and y ~= -math.huge and y >= 0 and y <= 100 then
        context.mapId, context.x, context.y = mapId, x, y
      end
    end
    return context
  end
  local lastContext
  for event in pairs(contextEvents) do frame:RegisterEvent(event) end
  frame:RegisterEvent("PLAYER_LEAVING_WORLD")
  frame:RegisterEvent("PLAYER_LOGOUT")
  raster:RegisterEvent("UI_SCALE_CHANGED")
  raster:RegisterEvent("DISPLAY_SIZE_CHANGED")
  raster:SetScript("OnEvent", function(_, event)
    if event == "UI_SCALE_CHANGED" or event == "DISPLAY_SIZE_CHANGED" then
      resizeRaster()
      resizeWorldMarker()
    end
  end)
  local rasterButton = CreateFrame("Button", "WoWForeverAssistantBridgeRasterButton", UIParent, "SecureActionButtonTemplate")
  rasterButton:RegisterForClicks("AnyDown")
  rasterButton:SetScript("OnClick", startRasterPulse)
  if SetOverrideBindingClick then
    SetOverrideBindingClick(frame, true, "CTRL-F10", "WoWForeverAssistantBridgeRasterButton")
  end
  frame:SetScript("OnUpdate", function(_, delta)
    if pulseUntil == 0 or not inWorld then return end
    local now = GetTime and GetTime() or 0
    if now >= pulseUntil then pulseUntil = 0; raster:Hide(); return end
    elapsed = elapsed + delta
    if elapsed < 0.1 then return end
    elapsed = elapsed % 0.1
    heartbeat = (heartbeat + 1) % 65536
    local context = captureContext(nil, nil, true)
    publishRaster(context and json(context))
  end)
  frame:SetScript("OnEvent", function(self, event, ...)
    if event == "PLAYER_LEAVING_WORLD" or event == "PLAYER_LOGOUT" then
      inWorld, lastContext = false, nil
      pulseUntil = 0
      raster:Hide()
      worldMarker:Hide()
      return
    end
    if not contextEvents[event] then return chatResult(self, event, ...) end
    if event == "PLAYER_ENTERING_WORLD" then
      inWorld = true
      resizeWorldMarker()
      worldMarker:Show()
    end
    if not inWorld then return end
    local context = captureContext(event, ...)
    local encoded = context and json(context)
    if encoded and C_Log and C_Log.LogMessage and (event == "PLAYER_ENTERING_WORLD" or encoded ~= lastContext) then
      local written = pcall(C_Log.LogMessage, "REALMDECK_CONTEXT_V1 " .. json({
        session = latencySession, event = event, context = context,
      }))
      if written then lastContext = encoded end
    end
  end)
end
hexEdit:SetScript("OnChar", function(_, char) receiveHexCharacter(char) end)
edit:SetScript("OnTextChanged", function(self, userInput)
  if userInput then
    local text = self:GetText()
    local protocolKind = text:match("^([^|]+)")
    if protocolKind == "start" then
      traceStartInput(text, "started", "parse_pending")
      local normalized = text:gsub("|+", "|")
      local fields = split(normalized)
      if #fields ~= 4 or fields[2] ~= "1" or fields[3] == "" or fields[4] == "" then
        markerForAttempt(uuidTokens(text)[2])
        publishMarker(2)
        traceStartInput(text, "rejected", "invalid_start_fields")
      end
      text = normalized
    elseif protocolKind == "chat" or protocolKind == "command" or protocolKind == "payload" then
      text = text:gsub("|+", "|")
    end
    local kind = text:match("^([^|]+)|")
    if kind == "start" then
      local fields = split(text)
      if #fields == 4 and fields[2] == "1" and fields[3] ~= "" and fields[4] ~= "" then
        closeTransport()
        markerForAttempt(fields[4])
        generation = generation + 1
        requestId, nonce, phase = fields[3], fields[4], "payload"
        recordReceipt("startReceived")
        traceEvents = array(0)
        traceStarted = GetTime and GetTime() or 0
        local ids = uuidTokens(text)
        if #ids >= 2 then trace("transport_parse", "accepted", { phase = "start", byteCount = #text, separatorCount = select(2, text:gsub("|", "")), uuidCount = #ids }) end
        trace("transport", "started")
        acknowledge("ready")
        phase = "payload"
      end
    elseif phase == "payload" then
      local ok, err = pcall(dispatch, split(text))
      if not ok then trace("dispatch", "error", luaError(err)); acknowledge("dispatch_error") end
    end
    releaseFocus()
  end
end)
edit:SetScript("OnEnterPressed", closeTransport)
edit:SetScript("OnEscapePressed", closeTransport)
edit:SetScript("OnEditFocusLost", function() end)
edit:SetScript("OnKeyUp", function(_, key)
  if key == "C" then
    if acknowledgedStatus == "ready" and IsControlKeyDown and IsControlKeyDown() then
      publishMarker(8)
      recordReceipt("readyCopyAttempted")
      safeTrace("ready_copy", "attempted")
    end
    local current = generation
    C_Timer.After(0, function() if generation == current then releaseFocus() end end)
  end
end)
