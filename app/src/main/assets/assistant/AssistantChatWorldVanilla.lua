local relayWidth, relayHeight = 72, 24
local relay = CreateFrame("Frame", nil, UIParent)
relay:SetFrameStrata("TOOLTIP")
relay:Hide()

local pixels = {}
local queued, sequence, age = {}, 0, 0
local recentWhispers, nameplates = {}, {}

local function characterName(name)
  if not name or name == "" then return nil end
  return name
end

local function preparePixels()
  if table.getn(pixels) > 0 then return end
  local uiWidth, uiHeight = UIParent:GetWidth(), UIParent:GetHeight()
  local frameWidth, frameHeight = uiWidth * 0.36, uiHeight * 0.105
  local pixelWidth, pixelHeight = frameWidth / relayWidth, frameHeight / relayHeight
  relay:SetWidth(frameWidth)
  relay:SetHeight(frameHeight)
  relay:ClearAllPoints()
  relay:SetPoint("TOPLEFT", UIParent, "TOPLEFT", uiWidth * 0.32, -uiHeight * 0.034)
  for row = 1, relayHeight do
    for column = 1, relayWidth do
      local index = (row - 1) * relayWidth + column
      local texture = relay:CreateTexture(nil, "OVERLAY")
      texture:SetWidth(pixelWidth)
      texture:SetHeight(pixelHeight)
      texture:SetPoint("TOPLEFT", relay, "TOPLEFT", (column - 1) * pixelWidth, -(row - 1) * pixelHeight)
      pixels[index] = texture
    end
  end
end

local function setSymbol(index, value)
  local red = math.floor(value / 4)
  local green = math.mod(math.floor(value / 2), 2)
  local blue = math.mod(value, 2)
  pixels[index]:SetTexture(red, green, blue, 1)
end

local function showNext()
  local text = table.remove(queued, 1)
  if not text then relay:Hide(); return end
  preparePixels()
  sequence = math.mod(sequence, 65535) + 1
  local body = "RDH" .. string.char(1, math.floor(sequence / 256), math.mod(sequence, 256), math.floor(string.len(text) / 256), math.mod(string.len(text), 256)) .. text
  local checksumA, checksumB = 0, 0
  for index = 1, string.len(body) do
    checksumA = math.mod(checksumA + string.byte(body, index), 255)
    checksumB = math.mod(checksumB + checksumA, 255)
  end
  local packet = body .. string.char(checksumB, checksumA)
  local bitIndex = 0
  for row = 1, relayHeight do
    for column = 1, relayWidth do
      local symbol = 0
      if row == 1 or row == relayHeight or column == 1 or column == relayWidth then
        if row == 1 and column == 1 then symbol = 1
        elseif row == 1 and column == relayWidth then symbol = 2
        elseif row == relayHeight and column == 1 then symbol = 4
        elseif row == relayHeight and column == relayWidth then symbol = 6
        else symbol = 7 end
      else
        for bit = 1, 3 do
          local byte = string.byte(packet, math.floor(bitIndex / 8) + 1) or 0
          local shift = 7 - math.mod(bitIndex, 8)
          local bitValue = math.mod(math.floor(byte / 2 ^ shift), 2)
          symbol = symbol * 2 + bitValue
          bitIndex = bitIndex + 1
        end
      end
      setSymbol((row - 1) * relayWidth + column, symbol)
    end
  end
  age = 0
  relay:Show()
end

relay:SetScript("OnUpdate", function()
  age = age + (arg1 or 0)
  if age >= 0.22 then showNext() end
end)

local function addPlayer(lines, seen, source, name, online)
  name = characterName(name)
  if not name then return end
  local key = source .. "\t" .. name
  if seen[key] then return end
  seen[key] = true
  local onlineValue = ""
  if online == true or online == 1 then onlineValue = "1"
  elseif online == false or online == 0 then onlineValue = "0" end
  table.insert(lines, key .. "\t" .. onlineValue)
end

local function capturePlayers()
  local lines, seen = {}, {}
  if GetChannelName then
    for index = 1, 10 do
      local id, name = GetChannelName(index)
      if id and id > 0 and name and name ~= "" then
        table.insert(lines, "channel\t" .. tostring(id) .. "\t" .. name)
      end
    end
  end
  for index = 1, table.getn(recentWhispers) do
    addPlayer(lines, seen, "recent", recentWhispers[index], nil)
  end
  if UnitIsPlayer and UnitIsPlayer("target") then
    addPlayer(lines, seen, "target", UnitName("target"), true)
  end
  if GetNumFriends and GetFriendInfo then
    for index = 1, GetNumFriends() do
      local name, level, class, area, connected = GetFriendInfo(index)
      if connected == true or connected == 1 then
        addPlayer(lines, seen, "friend", name, 1)
      end
    end
  elseif C_FriendList and C_FriendList.GetNumFriends and C_FriendList.GetFriendInfoByIndex then
    for index = 1, C_FriendList.GetNumFriends() do
      local info = C_FriendList.GetFriendInfoByIndex(index)
      if info and (info.connected == true or info.connected == 1) then
        addPlayer(lines, seen, "friend", info.name, 1)
      end
    end
  end
  local units = nameplates
  if C_NamePlate and C_NamePlate.GetNamePlateGUIDs then
    units = {}
    for _, guid in ipairs(C_NamePlate.GetNamePlateGUIDs()) do units[guid] = true end
  end
  for unit in pairs(units) do
    if UnitIsPlayer(unit) and not UnitIsUnit(unit, "player") and not UnitIsUnit(unit, "target") then
      addPlayer(lines, seen, "nearby", UnitName(unit), true)
    end
  end
  return lines
end

local function enqueueSnapshot(lines)
  local chunks, payload = { "\1begin" }, ""
  for index = 1, table.getn(lines) do
    local line = lines[index]
    local candidate = payload == "" and line or payload .. "\n" .. line
    if string.len(candidate) > 566 then
      if payload ~= "" then table.insert(chunks, "\1" .. payload) end
      payload = line
    else
      payload = candidate
    end
  end
  if payload ~= "" then table.insert(chunks, "\1" .. payload) end
  table.insert(chunks, "\1done")
  for index = table.getn(chunks), 1, -1 do table.insert(queued, 1, chunks[index]) end
  if not relay:IsShown() then showNext() end
end

local scan = CreateFrame("Frame")
scan:Hide()
local frames = 0
scan:SetScript("OnUpdate", function()
  frames = frames + 1
  if frames < 2 then return end
  scan:Hide()
  local ok, lines = pcall(capturePlayers)
  if not FRIENDNAMEPLATES_ON then HideFriendNameplates() end
  if ok then enqueueSnapshot(lines) else error(lines) end
end)

function RealmDeckVanillaSnapshot()
  -- Let the engine allocate friendly plates before querying ClassicAPI.
  if C_NamePlate and C_NamePlate.GetNamePlateGUIDs and not FRIENDNAMEPLATES_ON
      and ShowFriendNameplates and HideFriendNameplates then
    ShowFriendNameplates()
    frames = 0
    scan:Show()
  else
    enqueueSnapshot(capturePlayers())
  end
end

local events = CreateFrame("Frame")
events:RegisterEvent("PLAYER_LOGIN")
events:RegisterEvent("CHAT_MSG_WHISPER")
pcall(events.RegisterEvent, events, "NAME_PLATE_UNIT_ADDED")
pcall(events.RegisterEvent, events, "NAME_PLATE_UNIT_REMOVED")
events:SetScript("OnEvent", function()
  if event == "PLAYER_LOGIN" then
    SetBinding("CTRL-F10", "REALMDECK_ASSISTANT_SNAPSHOT")
  elseif event == "CHAT_MSG_WHISPER" then
    local sender = arg2
    if type(sender) == "string" then
      local name = UnitName("player")
      local separator = string.find(sender, "-", 1, true)
      local shortName = separator and string.sub(sender, 1, separator - 1) or sender
      if sender ~= name and shortName ~= name then
        local fullName = characterName(sender)
        local existing = nil
        for index = 1, table.getn(recentWhispers) do
          if recentWhispers[index] == fullName then existing = index; break end
        end
        if existing then table.remove(recentWhispers, existing) end
        table.insert(recentWhispers, 1, fullName)
        if table.getn(recentWhispers) > 20 then table.remove(recentWhispers) end
      end
    end
  elseif event == "NAME_PLATE_UNIT_ADDED" then
    if arg1 then nameplates[arg1] = true end
  elseif event == "NAME_PLATE_UNIT_REMOVED" then
    if arg1 then nameplates[arg1] = nil end
  end
end)
