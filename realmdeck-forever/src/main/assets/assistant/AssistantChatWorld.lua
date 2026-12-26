local parent = WorldFrame or UIParent
local marker = CreateFrame("Frame", nil, parent)
marker:SetFrameStrata("TOOLTIP")
local colors = {
  { 1, 0, 0 }, { 0, 1, 0 }, { 0, 0, 1 },
  { 1, 1, 0 }, { 0, 1, 1 }, { 1, 0, 1 },
  { 1, 1, 1 }, { 0, 0, 0 }, { 1, 0.5, 0 },
}
local cells = {}
for index, color in ipairs(colors) do
  local cell = marker:CreateTexture(nil, "OVERLAY")
  cell:SetColorTexture(color[1], color[2], color[3], 1)
  cells[index] = cell
end
local general = {}
for i = 1, 2 do general[i] = marker:CreateTexture(nil, "OVERLAY") end

local function colorSymbol(texture, value)
  texture:SetColorTexture(math.floor(value / 4), math.floor(value / 2) % 2, value % 2, 1)
end

local function updateGeneral()
  local id = C_ChatInfo and C_ChatInfo.GetGeneralChannelLocalID and C_ChatInfo.GetGeneralChannelLocalID()
  local generalID = id and id >= 1 and id <= 63 and id or 0
  colorSymbol(general[1], math.floor(generalID / 8))
  colorSymbol(general[2], generalID % 8)
end

local function publishWorldState(inWorld)
  if C_Log and C_Log.LogMessage then
    pcall(C_Log.LogMessage, "REALMDECK_WORLD_STATE_V1 " .. (inWorld and "1" or "0"))
  end
end

local worldState, worldStateElapsed, worldStateHeartbeatElapsed = nil, 0, 0
local function currentWorldState()
  return UnitExists and UnitExists("player") == true
    and UnitIsConnected and UnitIsConnected("player") == true
end

-- Read-only, short-lived pixels. No chat logs, saved variables or calls to send chat.
local width, height = 72, 24
local relay = CreateFrame("Frame", nil, UIParent)
relay:SetFrameStrata("TOOLTIP")
local pixels = {}
local function resizeRelay()
  local uiWidth, uiHeight = UIParent:GetWidth(), UIParent:GetHeight()
  if uiWidth <= 0 or uiHeight <= 0 then return end
  -- Reuse the original context raster's upper-center footprint.
  local relayWidth, relayHeight = uiWidth * 0.36, uiHeight * 0.105
  local x, y = relayWidth / width, relayHeight / height
  relay:SetSize(relayWidth, relayHeight)
  relay:ClearAllPoints()
  relay:SetPoint("TOPLEFT", UIParent, "TOPLEFT", uiWidth * 0.32, -uiHeight * 0.034)
  for i, pixel in ipairs(pixels) do
    pixel:ClearAllPoints()
    pixel:SetPoint("TOPLEFT", relay, "TOPLEFT", ((i - 1) % width) * x, -math.floor((i - 1) / width) * y)
    pixel:SetSize(x, y)
  end
end
relay:Hide()

local pending, sequence, age = {}, 0, 0
local recentWhispers, nameplates = {}, {}

local function showNext()
  local text = table.remove(pending, 1)
  if not text then relay:Hide(); return end
  if #pixels == 0 then
    for i = 1, width * height do pixels[i] = relay:CreateTexture(nil, "OVERLAY") end
    resizeRelay()
  end
  sequence = sequence % 65535 + 1
  local body = "RDH\1" .. string.char(math.floor(sequence / 256), sequence % 256, math.floor(#text / 256), #text % 256) .. text
  local a, b = 0, 0
  for i = 1, #body do a = (a + body:byte(i)) % 255; b = (b + a) % 255 end
  local packet = body .. string.char(b, a)
  local bit = 0
  for row = 1, height do
    for col = 1, width do
      local symbol = 0
      if row == 1 or row == height or col == 1 or col == width then
        if row == 1 and col == 1 then symbol = 1
        elseif row == 1 and col == width then symbol = 2
        elseif row == height and col == 1 then symbol = 4
        elseif row == height and col == width then symbol = 6
        else symbol = 7 end
      else
        for _ = 1, 3 do
          symbol = symbol * 2 + math.floor((packet:byte(math.floor(bit / 8) + 1) or 0) / 2 ^ (7 - bit % 8)) % 2
          bit = bit + 1
        end
      end
      colorSymbol(pixels[(row - 1) * width + col], symbol)
    end
  end
  age = 0
  relay:Show()
end

local function characterName(name, realm)
  if not name or name == "" then return nil end
  if name:find("-", 1, true) then return name end
  if not realm or realm == "" then realm = GetNormalizedRealmName and GetNormalizedRealmName() end
  if realm and realm ~= "" then return name .. "-" .. realm end
  return name
end

relay:SetScript("OnUpdate", function(_, elapsed)
  age = age + elapsed
  if age >= 0.22 then showNext() end
end)

local function rememberWhisperSender(_, sender, _, _, _, _, _, _, _, _, _, guid)
  if (guid and guid ~= "" and guid == UnitGUID("player")) or type(sender) ~= "string" then return end
  local name = UnitName("player")
  if sender == name or (name and sender:match("^[^-]+") == name and (not guid or guid == "")) then return end
  local fullName = characterName(sender)
  if not fullName then return end
  for i, previous in ipairs(recentWhispers) do
    if previous == fullName then table.remove(recentWhispers, i); break end
  end
  table.insert(recentWhispers, 1, fullName)
  if #recentWhispers > 20 then table.remove(recentWhispers) end
end

local function fullUnitName(unit)
  if not UnitExists or not UnitExists(unit) then return nil end
  local name, realm
  if UnitFullName then name, realm = UnitFullName(unit) end
  if not name and UnitName then name, realm = UnitName(unit) end
  return characterName(name, realm)
end

local function onlineValue(value)
  if value == nil then return "" end
  return (value == true or value == 1) and "1" or "0"
end

local function capturePlayers()
  local lines, seen = {}, {}
  local generalChannel = C_ChatInfo and C_ChatInfo.GetGeneralChannelLocalID and C_ChatInfo.GetGeneralChannelLocalID()
  local channelIds = {}
  if GetChannelName then
    for index = 1, 10 do
      local id, name = GetChannelName(index)
      if id and id > 0 and name and name ~= "" then
        lines[#lines + 1] = "channel\t" .. tostring(id) .. "\t" .. name
        channelIds[id] = true
      end
    end
  end
  if generalChannel and generalChannel >= 1 and generalChannel <= 63 and not channelIds[generalChannel] then
    lines[#lines + 1] = "channel\t" .. tostring(generalChannel) .. "\tGeneral"
  end
  local function add(source, name, online)
    name = characterName(name)
    if not name then return end
    local key = source .. "\t" .. name
    if seen[key] then return end
    seen[key] = true
    lines[#lines + 1] = key .. "\t" .. onlineValue(online)
  end
  for _, name in ipairs(recentWhispers) do add("recent", name, nil) end
  -- Friends: support both the modern structured API and the legacy roster API.
  if C_FriendList and C_FriendList.GetNumFriends and C_FriendList.GetFriendInfoByIndex then
    for i = 1, C_FriendList.GetNumFriends() do
      local info = C_FriendList.GetFriendInfoByIndex(i)
      if info then add("friend", info.name, info.connected) end
    end
  elseif GetNumFriends and GetFriendInfo then
    for i = 1, GetNumFriends() do
      local name, level, class, area, connected = GetFriendInfo(i)
      add("friend", name, connected)
    end
  end
  -- Guild roster APIs expose an online boolean per member.
  if GetNumGuildMembers and GetGuildRosterInfo then
    local count = GetNumGuildMembers()
    for i = 1, count do
      local name, _, _, _, _, _, _, _, online = GetGuildRosterInfo(i)
      add("guild", name, online)
    end
  end
  -- Group tokens vary between party and raid; only add actual player units.
  if GetNumGroupMembers and UnitIsPlayer then
    local raid = IsInRaid and IsInRaid()
    local count = raid and GetNumGroupMembers() or (GetNumSubgroupMembers and GetNumSubgroupMembers() or 0)
    for i = 1, count do
      local unit = (raid and "raid" or "party") .. i
      if UnitExists(unit) and (not UnitIsUnit or not UnitIsUnit(unit, "player")) then
        local connected = nil
        if UnitIsConnected then connected = UnitIsConnected(unit) end
        add("group", fullUnitName(unit), connected)
      end
    end
  end
  if UnitIsPlayer and UnitIsPlayer("target") then add("target", fullUnitName("target"), true) end
  if UnitIsPlayer then for unit in pairs(nameplates) do
    if UnitIsPlayer(unit) then add("nearby", fullUnitName(unit), true) end
  end end
  return lines
end

local function enqueueSnapshot(lines, terminator)
  local start = terminator == "who-done" and "who-begin" or "begin"
  local payload, chunks = "", { "\1" .. start }
  for _, line in ipairs(lines) do
    local candidate = payload == "" and line or (payload .. "\n" .. line)
    if #candidate > 566 then
      if payload ~= "" then chunks[#chunks + 1] = "\1" .. payload end
      payload = line
    else
      payload = candidate
    end
  end
  if payload ~= "" then chunks[#chunks + 1] = "\1" .. payload end
  chunks[#chunks + 1] = "\1" .. terminator
  for i, text in ipairs(chunks) do table.insert(pending, i, text) end
  if not relay:IsShown() then showNext() end
end

local snapshotButton = CreateFrame("Button", "WoWForeverAssistantChatWorldSnapshotButton", UIParent, "SecureActionButtonTemplate")
snapshotButton:RegisterForClicks("AnyDown")
snapshotButton:SetScript("OnClick", function()
  if marker:IsShown() then enqueueSnapshot(capturePlayers(), "done") end
end)
if SetOverrideBindingClick then
  SetOverrideBindingClick(marker, true, "CTRL-F10", "WoWForeverAssistantChatWorldSnapshotButton")
end

local closeAfterNextChatEnter = false
local closeRequest = 0
local function hookChatEditBox(editBox)
  if not editBox or editBox.assistantCloseHooked or not editBox.HookScript then return end
  editBox.assistantCloseHooked = true
  editBox:HookScript("OnEnterPressed", function(self)
    if not closeAfterNextChatEnter then return end
    closeAfterNextChatEnter = false
    C_Timer.After(0, function()
      if not self:HasFocus() then return end
      local deactivate = ChatEdit_DeactivateChat or (ChatFrameUtil and ChatFrameUtil.DeactivateChat)
      if deactivate then deactivate(self) end
    end)
  end)
end

for _, chatFrameName in pairs(CHAT_FRAMES or {}) do
  local chatFrame = _G[chatFrameName]
  hookChatEditBox(chatFrame and chatFrame.editBox)
end
hookChatEditBox(DEFAULT_CHAT_FRAME and DEFAULT_CHAT_FRAME.editBox)
hookChatEditBox(ChatFrame1 and ChatFrame1.editBox)
hookChatEditBox(ChatFrame1EditBox)
hookChatEditBox(ChatFrame1Editbox)

local closeChatButton = CreateFrame("Button", "WoWForeverAssistantChatWorldCloseButton", UIParent, "SecureActionButtonTemplate")
closeChatButton:RegisterForClicks("AnyDown")
closeChatButton:SetScript("OnClick", function()
  closeRequest = closeRequest + 1
  local request = closeRequest
  closeAfterNextChatEnter = true
  C_Timer.After(2, function()
    if closeRequest == request then closeAfterNextChatEnter = false end
  end)
end)
if SetOverrideBindingClick then
  SetOverrideBindingClick(marker, true, "CTRL-F11", "WoWForeverAssistantChatWorldCloseButton")
end

local voicePicker = CreateFrame("Frame", "RealmdeckVoiceChatPicker", UIParent, "BackdropTemplate")
voicePicker:SetSize(360, 510)
voicePicker:SetPoint("CENTER")
voicePicker:SetFrameStrata("DIALOG")
voicePicker:SetBackdrop({ bgFile = "Interface/Tooltips/UI-Tooltip-Background", edgeFile = "Interface/Tooltips/UI-Tooltip-Border", tile = true, tileSize = 16, edgeSize = 16, insets = { left = 4, right = 4, top = 4, bottom = 4 } })
voicePicker:SetBackdropColor(0, 0, 0, 0.95)
voicePicker:Hide()

local voiceText = voicePicker:CreateFontString(nil, "OVERLAY", "GameFontNormal")
local voiceTranscriptScroll = CreateFrame("ScrollFrame", nil, voicePicker, "UIPanelScrollFrameTemplate")
voiceTranscriptScroll:SetPoint("TOPLEFT", voicePicker, "TOPLEFT", 12, -12)
voiceTranscriptScroll:SetSize(320, 130)
local voiceTranscriptContent = CreateFrame("Frame", nil, voiceTranscriptScroll)
voiceTranscriptContent:SetSize(300, 1)
voiceTranscriptScroll:SetScrollChild(voiceTranscriptContent)
voiceText:SetParent(voiceTranscriptContent)
voiceText:SetPoint("TOPLEFT", voiceTranscriptContent, "TOPLEFT", 0, 0)
voiceText:SetWidth(300)
voiceText:SetJustifyH("LEFT")
voiceText:SetJustifyV("TOP")
voiceText:SetWordWrap(true)
voiceText:SetHeight(1)

local voiceScroll = CreateFrame("ScrollFrame", nil, voicePicker, "UIPanelScrollFrameTemplate")
voiceScroll:SetPoint("TOPLEFT", voicePicker, "TOPLEFT", 12, -154)
voiceScroll:SetPoint("BOTTOMRIGHT", voicePicker, "BOTTOMRIGHT", -32, 48)
local voiceContent = CreateFrame("Frame", nil, voiceScroll)
voiceContent:SetSize(310, 1)
voiceScroll:SetScrollChild(voiceContent)
local voiceButtons, voiceHeaders = {}, {}
local voiceButtonIndex, voiceHeaderIndex = 0, 0

local function closeVoicePicker()
  voicePicker:Hide()
end

local function addVoiceChoice(label, handler, offset)
  voiceButtonIndex = voiceButtonIndex + 1
  local index = voiceButtonIndex
  local button = voiceButtons[index]
  if not button then
    button = CreateFrame("Button", nil, voiceContent, "UIPanelButtonTemplate")
    button:SetSize(300, 30)
    voiceButtons[index] = button
  end
  button:ClearAllPoints()
  button:SetPoint("TOPLEFT", voiceContent, "TOPLEFT", 0, -offset)
  button:SetText(label)
  button:SetScript("OnClick", function()
    if handler() then closeVoicePicker() end
  end)
  button:Show()
end

local function addVoiceHeader(label, offset)
  voiceHeaderIndex = voiceHeaderIndex + 1
  local index = voiceHeaderIndex
  local heading = voiceHeaders[index]
  if not heading then
    heading = voiceContent:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
    voiceHeaders[index] = heading
  end
  heading:ClearAllPoints()
  heading:SetPoint("TOPLEFT", voiceContent, "TOPLEFT", 4, -offset)
  heading:SetText(label)
  heading:Show()
end

local function sendVoiceChat(text, route, target)
  local send = SendChatMessage or (C_ChatInfo and C_ChatInfo.SendChatMessage)
  if not send then return false end
  if route == "GUILD" and not IsInGuild() then return false end
  if route == "PARTY" and not IsInGroup() then return false end
  if route == "RAID" and not IsInRaid() then return false end
  if route == "CHANNEL" then
    local channel = C_ChatInfo and C_ChatInfo.GetGeneralChannelLocalID and C_ChatInfo.GetGeneralChannelLocalID()
    if not channel or channel < 1 then return false end
    send(text, route, nil, channel)
  elseif route == "WHISPER" then
    if not target or target == "" then return false end
    send(text, route, nil, target)
  else
    send(text, route)
  end
  return true
end

local function showVoicePicker(text)
  text = (text or ""):match("^%s*(.-)%s*$")
  if text == "" then return end
  voiceText:SetText("Dictado: " .. text)
  voiceText:SetHeight(math.max(voiceTranscriptScroll:GetHeight(), voiceText:GetStringHeight()))
  voiceTranscriptContent:SetHeight(voiceText:GetHeight())
  voiceTranscriptScroll:SetVerticalScroll(0)
  for _, button in ipairs(voiceButtons) do button:Hide() end
  for _, heading in ipairs(voiceHeaders) do heading:Hide() end
  voiceButtonIndex, voiceHeaderIndex = 0, 0
  local row = 0
  local function choice(label, route, target)
    addVoiceChoice(label, function() return sendVoiceChat(text, route, target) end, row * 34)
    row = row + 1
  end
  local function header(label, offset)
    addVoiceHeader(label, offset)
  end
  choice("Decir", "SAY")
  if C_ChatInfo and C_ChatInfo.GetGeneralChannelLocalID and (C_ChatInfo.GetGeneralChannelLocalID() or 0) > 0 then choice("General", "CHANNEL") end
  choice("Gritar", "YELL")
  if IsInGuild() then choice("Hermandad", "GUILD") end
  if IsInGroup() then choice("Grupo", "PARTY") end
  if IsInRaid() then choice("Banda", "RAID") end
  local target = UnitIsPlayer and UnitIsPlayer("target") and fullUnitName("target")
  if target then choice("Susurrar a objetivo: " .. target, "WHISPER", target) end
  local nearby, seen = {}, {}
  for unit in pairs(nameplates) do
    if UnitIsPlayer and UnitIsPlayer(unit) then
      local name = fullUnitName(unit)
      if name and not seen[name] then seen[name] = true; nearby[#nearby + 1] = name end
    end
  end
  table.sort(nearby)
  if #nearby > 0 then
    header("Cercanos", row * 34 + 8)
    row = row + 1
    for _, name in ipairs(nearby) do choice("Susurrar a " .. name, "WHISPER", name) end
  end
  if #recentWhispers > 0 then
    header("Recientes", row * 34 + 8)
    row = row + 1
    for _, name in ipairs(recentWhispers) do choice("Susurrar a " .. name, "WHISPER", name) end
  end
  for index = voiceButtonIndex + 1, #voiceButtons do voiceButtons[index]:Hide() end
  for index = voiceHeaderIndex + 1, #voiceHeaders do voiceHeaders[index]:Hide() end
  voiceContent:SetHeight(math.max(1, row * 34))
  voiceScroll:SetVerticalScroll(0)
  voicePicker:Show()
end

local cancelVoiceButton = CreateFrame("Button", nil, voicePicker, "UIPanelButtonTemplate")
cancelVoiceButton:SetSize(120, 30)
cancelVoiceButton:SetPoint("BOTTOM", voicePicker, "BOTTOM", 0, 10)
cancelVoiceButton:SetText("Cancelar")
cancelVoiceButton:SetScript("OnClick", closeVoicePicker)

SLASH_REALMDECKVOICE1 = "/rdvoz"
SlashCmdList.REALMDECKVOICE = showVoicePicker

local function resize()
  if #pixels ~= 0 then resizeRelay() end
  local width, height = parent:GetWidth(), parent:GetHeight()
  local physicalWidth, physicalHeight = width, height
  if GetPhysicalScreenSize then physicalWidth, physicalHeight = GetPhysicalScreenSize() end
  if width <= 0 or height <= 0 or not physicalWidth or not physicalHeight or physicalWidth <= 0 or physicalHeight <= 0 then return end
  local x, y = width / physicalWidth, height / physicalHeight
  marker:SetSize(9 * x, 9 * y)
  marker:ClearAllPoints()
  marker:SetPoint("TOPRIGHT", parent, "TOPRIGHT", -x, -y)
  for index, cell in ipairs(cells) do
    cell:SetSize(3 * x, 3 * y)
    cell:ClearAllPoints()
    cell:SetPoint("TOPLEFT", marker, "TOPLEFT", ((index - 1) % 3) * 3 * x, -math.floor((index - 1) / 3) * 3 * y)
  end
  for i, pixel in ipairs(general) do
    pixel:ClearAllPoints()
    pixel:SetPoint("TOPRIGHT", marker, "TOPLEFT", 0, -(i - 1) * 3 * y)
    pixel:SetSize(3 * x, 3 * y)
  end
end

marker:Hide()
marker:RegisterEvent("PLAYER_ENTERING_WORLD")
marker:RegisterEvent("PLAYER_LEAVING_WORLD")
marker:RegisterEvent("UI_SCALE_CHANGED")
marker:RegisterEvent("DISPLAY_SIZE_CHANGED")
marker:RegisterEvent("CHANNEL_UI_UPDATE")
marker:RegisterEvent("CHAT_MSG_CHANNEL_NOTICE")
marker:RegisterEvent("WHO_LIST_UPDATE")
marker:RegisterEvent("NAME_PLATE_UNIT_ADDED")
marker:RegisterEvent("NAME_PLATE_UNIT_REMOVED")
marker:RegisterEvent("CHAT_MSG_WHISPER")
local worldStatePoller = CreateFrame("Frame", nil, UIParent)
worldStatePoller:SetScript("OnUpdate", function(_, elapsed)
  worldStateElapsed = worldStateElapsed + elapsed
  if worldStateElapsed < 1 then return end
  worldStateElapsed = 0
  local inWorld = currentWorldState()
  if inWorld ~= worldState then
    worldState = inWorld
    worldStateHeartbeatElapsed = 0
    publishWorldState(inWorld)
  elseif inWorld then
    worldStateHeartbeatElapsed = worldStateHeartbeatElapsed + 1
    if worldStateHeartbeatElapsed >= 5 then
      -- Reconcile missed world-entry events and renew Android's expiring state.
      worldStateHeartbeatElapsed = 0
      publishWorldState(true)
    end
  end
  if inWorld and not marker:IsShown() then
    resize()
    updateGeneral()
    marker:Show()
  elseif not inWorld and marker:IsShown() then
    marker:Hide()
    relay:Hide()
    closeVoicePicker()
    pending = {}
    recentWhispers, nameplates = {}, {}
  end
end)
marker:SetScript("OnEvent", function(self, event, ...)
  if event == "PLAYER_LEAVING_WORLD" then
    worldState = false
    publishWorldState(false)
    self:Hide()
    relay:Hide()
    closeVoicePicker()
    pending = {}
    recentWhispers, nameplates = {}, {}
  elseif event == "NAME_PLATE_UNIT_ADDED" then
    local unit = ...
    if unit then nameplates[unit] = true end
  elseif event == "NAME_PLATE_UNIT_REMOVED" then
    local unit = ...
    if unit then nameplates[unit] = nil end
  elseif event == "WHO_LIST_UPDATE" and self:IsShown() then
    local lines = {}
    if C_FriendList and C_FriendList.GetNumWhoResults and C_FriendList.GetWhoInfo then
      for i = 1, C_FriendList.GetNumWhoResults() do
        local info = C_FriendList.GetWhoInfo(i)
        local name = info and characterName(info.fullName)
        if name then lines[#lines + 1] = "who\t" .. name .. "\t1" end
      end
    elseif GetNumWhoResults and GetWhoInfo then
      for i = 1, GetNumWhoResults() do
        local name = characterName(GetWhoInfo(i))
        if name then lines[#lines + 1] = "who\t" .. name .. "\t1" end
      end
    end
    enqueueSnapshot(lines, "who-done")
  elseif event == "CHANNEL_UI_UPDATE" or event == "CHAT_MSG_CHANNEL_NOTICE" then
    if self:IsShown() then updateGeneral() end
  elseif event == "CHAT_MSG_WHISPER" then
    if self:IsShown() then rememberWhisperSender(...) end
  else
    resize()
    if event == "PLAYER_ENTERING_WORLD" then
      worldState = true
      publishWorldState(true)
      updateGeneral()
      self:Show()
    end
  end
end)
