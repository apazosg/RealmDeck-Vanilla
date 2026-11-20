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

local JSON_NULL = {}

local function json(value)
  if value == JSON_NULL then return "null" end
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

local function finite(value)
  return type(value) == "number" and value == value and value ~= math.huge and value ~= -math.huge
end

local function row(length, ...)
  local values = { ... }
  local result = array(length)
  for index = 1, length do
    local value = values[index]
    if value == nil or type(value) == "number" and not finite(value) then result[index] = JSON_NULL
    else result[index] = value end
  end
  return result
end

local recipeCache = {}

local function characterContext()
  local result = { v = 1, player = {}, location = {}, state = {}, unavailable = array(0) }
  setmetatable(result, { __jsonObject = true })
  setmetatable(result.player, { __jsonObject = true })
  setmetatable(result.location, { __jsonObject = true })
  setmetatable(result.state, { __jsonObject = true })
  local unavailable = result.unavailable
  local unavailableSet = {}
  local function missing(name)
    if not unavailableSet[name] then
      unavailableSet[name] = true
      append(unavailable, name)
    end
  end
  local function pair(first, second) return row(2, first, second) end
  local player = result.player
  if UnitClass then
    local name, file, id = UnitClass("player")
    if name ~= nil or id ~= nil then player.class = pair(id, name) end
  end
  if not player.class or player.class[1] == JSON_NULL or player.class[2] == JSON_NULL then missing("player.class") end
  if UnitRace then
    local name, file, id = UnitRace("player")
    if name ~= nil or id ~= nil then player.race = pair(id, name) end
  end
  if not player.race or player.race[1] == JSON_NULL or player.race[2] == JSON_NULL then missing("player.race") end
  if UnitLevel then player.level = UnitLevel("player") end
  if not finite(player.level) then player.level = nil; missing("player.level") end
  if GetSpecialization and GetSpecializationInfo then
    local spec = GetSpecialization()
    if spec then
      local id, name = GetSpecializationInfo(spec)
      if name ~= nil or id ~= nil then player.spec = pair(id, name) end
    end
  elseif GetPrimaryTalentTree and GetTalentTreeInfo then
    local tree = GetPrimaryTalentTree()
    if tree then
      local name, _, _, _, _, id = GetTalentTreeInfo(tree)
      if name ~= nil or id ~= nil then player.spec = pair(id, name) end
    end
  end
  if not player.spec or player.spec[1] == JSON_NULL or player.spec[2] == JSON_NULL then missing("player.spec") end

  local location = result.location
  local map = C_Map and C_Map.GetBestMapForUnit and C_Map.GetBestMapForUnit("player")
  if finite(map) then location.map = map else missing("location.map") end
  if GetZoneText then location.zone = GetZoneText() end
  if type(location.zone) ~= "string" then missing("location.zone") end
  if GetSubZoneText then location.subzone = GetSubZoneText() end
  if type(location.subzone) ~= "string" then missing("location.subzone") end
  local position = map and C_Map and C_Map.GetPlayerMapPosition and C_Map.GetPlayerMapPosition(map, "player")
  if position and position.GetXY then
    local x, y = position:GetXY()
    if finite(x) and finite(y) then location.x, location.y = x * 100, y * 100 end
  elseif GetPlayerMapPosition then
    local x, y = GetPlayerMapPosition("player")
    if finite(x) and finite(y) then location.x, location.y = x * 100, y * 100 end
  end
  if not finite(location.x) then missing("location.x") end
  if not finite(location.y) then missing("location.y") end

  local state = result.state
  if UnitHealth or UnitHealthMax then state.health = pair(UnitHealth and UnitHealth("player"), UnitHealthMax and UnitHealthMax("player")) end
  if not state.health or state.health[1] == JSON_NULL or state.health[2] == JSON_NULL then missing("state.health") end
  if UnitPower or UnitPowerMax or UnitPowerType then
    local powerType = UnitPowerType and UnitPowerType("player")
    state.power = row(3, powerType, UnitPower and UnitPower("player", powerType), UnitPowerMax and UnitPowerMax("player", powerType))
  end
  if not state.power or state.power[1] == JSON_NULL or state.power[2] == JSON_NULL or state.power[3] == JSON_NULL then missing("state.power") end
  if UnitAffectingCombat then state.combat = not not UnitAffectingCombat("player") end
  if state.combat == nil then missing("state.combat") end
  if IsInRaid and IsInGroup then
    local inRaid, inGroup = IsInRaid(), IsInGroup()
    if type(inRaid) == "boolean" and type(inGroup) == "boolean" then
      local group = inRaid and "raid" or (inGroup and "party" or "solo")
      local count
      if group == "raid" then count = GetNumGroupMembers and GetNumGroupMembers()
      elseif group == "party" then
        local subgroup = GetNumSubgroupMembers and GetNumSubgroupMembers()
        if finite(subgroup) then count = subgroup + 1 end
      else count = 1 end
      state.group = pair(group, count)
      if not finite(count) then missing("state.group.count") end
    else
      state.group = row(2, nil, nil)
      missing("state.group")
    end
  elseif GetNumRaidMembers and GetNumPartyMembers then
    local raid, party = GetNumRaidMembers(), GetNumPartyMembers()
    if finite(raid) and finite(party) then
      state.group = row(2, raid > 0 and "raid" or (party > 0 and "party" or "solo"), raid > 0 and raid or (party > 0 and party + 1 or 1))
    else
      state.group = row(2, nil, nil)
      missing("state.group")
    end
  end
  if not state.group then missing("state.group") end

  local professions, professionIds, professionNameIds = {}, {}, {}
  setmetatable(professions, { __jsonArrayLength = 0 })
  if GetProfessions and GetProfessionInfo then
    local p1, p2, p3, p4, p5, p6 = GetProfessions()
    for position = 1, 6 do
      local index = ({ p1, p2, p3, p4, p5, p6 })[position]
      if index then
        local name, _, rank, maxRank, _, _, skillLineId = GetProfessionInfo(index)
        local validId = finite(skillLineId) and skillLineId > 0
        append(professions, row(4, validId and skillLineId or nil, name, rank, maxRank))
        if validId then
          professionIds[skillLineId] = true
          if type(name) == "string" and name ~= "" then professionNameIds[name] = skillLineId end
        else missing("professions.id:" .. tostring(index)) end
        if type(name) ~= "string" or name == "" then missing("professions.name:" .. tostring(index)) end
        if not finite(rank) or not finite(maxRank) then missing("professions.rank:" .. tostring(validId and skillLineId or index)) end
      end
    end
    result.professions = professions
  elseif GetNumSkillLines and GetSkillLineInfo then
    local classified = false
    for index = 1, GetNumSkillLines() do
      local name, isHeader, _, rank, _, _, maxRank, abandonable, _, _, _, _, skillLineId = GetSkillLineInfo(index)
      if not isHeader and (type(abandonable) == "boolean" or abandonable == 1) then
        classified = true
      end
      if not isHeader and (abandonable == true or abandonable == 1) then
        local validId = finite(skillLineId) and skillLineId > 0
        append(professions, row(4, validId and skillLineId or nil, name, rank, maxRank))
        if validId then
          professionIds[skillLineId] = true
          if type(name) == "string" and name ~= "" then professionNameIds[name] = skillLineId end
        else missing("professions.id:" .. tostring(index)) end
        if type(name) ~= "string" or name == "" then missing("professions.name:" .. tostring(index)) end
        if not finite(rank) or not finite(maxRank) then missing("professions.rank:" .. tostring(validId and skillLineId or index)) end
      end
    end
    result.professions = professions
    if classified then missing("professions.partial") else result.professions = nil; missing("professions") end
  else missing("professions") end
  local function ownTradeWindow(skillLineId, isGuild, isNpc)
    local linked
    if C_TradeSkillUI and C_TradeSkillUI.IsTradeSkillLinked then linked = C_TradeSkillUI.IsTradeSkillLinked()
    elseif IsTradeSkillLinked then linked = IsTradeSkillLinked() end
    return linked == false and professionIds[skillLineId] and isGuild == false and isNpc == false
  end
  local completeRecipeLists = {}
  local function recordRecipes(skillLineId, entries, partial)
    recipeCache[skillLineId] = entries
    completeRecipeLists[skillLineId] = not partial
  end
  local function readModernRecipes()
    if not C_TradeSkillUI or not C_TradeSkillUI.GetTradeSkillLine or
        not C_TradeSkillUI.GetAllRecipeIDs or not C_TradeSkillUI.GetRecipeInfo then return false end
    local skillLineId = C_TradeSkillUI.GetTradeSkillLine()
    if not skillLineId then return false end
    local isGuild = C_TradeSkillUI.IsTradeSkillGuild and C_TradeSkillUI.IsTradeSkillGuild()
    local isNpc = C_TradeSkillUI.IsNPCCrafting and C_TradeSkillUI.IsNPCCrafting()
    if not ownTradeWindow(skillLineId, isGuild, isNpc) then
      if professionIds[skillLineId] then missing("recipes.profession:" .. tostring(skillLineId)) end
      return true
    end
    local entries = array(0)
    local ids = C_TradeSkillUI.GetAllRecipeIDs()
    if ids == nil then missing("recipes.profession:" .. tostring(skillLineId)); return true end
    local partial = false
    for _, recipeId in ipairs(ids) do
      local info = C_TradeSkillUI.GetRecipeInfo(recipeId)
      if info and info.learned == true then
        append(entries, row(2, info.recipeID or recipeId, info.name))
        if info.name == nil then missing("recipes.name:" .. tostring(recipeId)) end
      elseif not info or info.learned == nil then
        partial = true
        missing("recipes.learned-status:" .. tostring(recipeId))
      end
    end
    recordRecipes(skillLineId, entries, partial)
    return true
  end
  local function readLegacyRecipes()
    if not GetTradeSkillLine or not GetNumTradeSkills or not GetTradeSkillInfo then return false end
    local professionName = GetTradeSkillLine()
    local skillLineId = professionNameIds[professionName]
    if not skillLineId then return false end
    if not ownTradeWindow(skillLineId, false, false) then
      if professionIds[skillLineId] then missing("recipes.profession:" .. tostring(skillLineId)) end
      return true
    end
    local entries = array(0)
    for index = 1, GetNumTradeSkills() do
      local name, kind = GetTradeSkillInfo(index)
      if name and kind ~= "header" and kind ~= "subheader" and kind ~= "not learned" and kind ~= "unlearned" then
        local link = GetTradeSkillRecipeLink and GetTradeSkillRecipeLink(index)
        local recipeId = link and tonumber(link:match("spell:(%d+)") or link:match("enchant:(%d+)"))
        append(entries, row(2, recipeId, name))
        if not recipeId then missing("recipes.id:" .. tostring(name)) end
      end
    end
    recordRecipes(skillLineId, entries, true)
    return true
  end
  local recipeApiAvailable = readModernRecipes() or readLegacyRecipes()
  local recipes = array(0)
  local knownRecipeLists = 0
  for skillLineId in pairs(professionIds) do
    local learned = recipeCache[skillLineId]
    if learned then
      append(recipes, row(2, skillLineId, learned))
      if not completeRecipeLists[skillLineId] then missing("recipes.profession:" .. tostring(skillLineId)) end
      knownRecipeLists = knownRecipeLists + 1
    else
      missing("recipes.profession:" .. tostring(skillLineId))
    end
  end
  if knownRecipeLists > 0 then result.recipes = recipes end
  if not recipeApiAvailable and next(professionIds) == nil then missing("recipes") end

  local quests = array(0)
  if C_QuestLog and C_QuestLog.GetNumQuestLogEntries and C_QuestLog.GetInfo then
    for index = 1, C_QuestLog.GetNumQuestLogEntries() do
      local info = C_QuestLog.GetInfo(index)
      if info and info.questID and not info.isHeader then
        if info.title == nil then missing("quests.title:" .. tostring(info.questID)) end
        if info.level == nil then missing("quests.level:" .. tostring(info.questID)) end
        local objectives = JSON_NULL
        if C_QuestLog.GetQuestObjectives then
          local objectiveList = C_QuestLog.GetQuestObjectives(info.questID)
          if objectiveList ~= nil then
            objectives = array(0)
            for _, objective in ipairs(objectiveList) do
              append(objectives, row(4, objective.text, objective.numFulfilled, objective.numRequired, objective.finished))
            end
          else missing("quests.objectives:" .. tostring(info.questID)) end
        else missing("quests.objectives") end
        append(quests, row(4, info.questID, info.title, info.level, objectives))
      elseif info == nil or not info.isHeader then missing("quests.entry:" .. tostring(index)) end
    end
    result.quests = quests
  elseif GetNumQuestLogEntries and GetQuestLogTitle then
    for index = 1, GetNumQuestLogEntries() do
      local title, level, _, isHeader, _, _, _, questId = GetQuestLogTitle(index)
      if title and not isHeader then
        if level == nil then missing("quests.level:" .. tostring(questId or index)) end
        local objectives = JSON_NULL
        if GetNumQuestLeaderBoards and GetQuestLogLeaderBoard then
          local objectiveCount = GetNumQuestLeaderBoards(index)
          if finite(objectiveCount) then
            objectives = array(0)
            for objective = 1, objectiveCount do
              local text, _, finished = GetQuestLogLeaderBoard(objective, index)
              append(objectives, row(4, text, nil, nil, finished))
              if text == nil then missing("quests.objectives:" .. tostring(questId or index)) end
            end
          else missing("quests.objectives:" .. tostring(questId or index)) end
        else missing("quests.objectives") end
        append(quests, row(4, questId, title, level, objectives))
      elseif not isHeader then missing("quests.entry:" .. tostring(index)) end
    end
    result.quests = quests
  else missing("quests") end

  local equipment, itemNames, itemIds = array(0), array(0), {}
  local function addItem(id)
    if id and not itemIds[id] then
      itemIds[id] = true
      local name = GetItemInfo and GetItemInfo(id)
      if name then append(itemNames, row(2, id, name)) else missing("items.name:" .. tostring(id)) end
    end
  end
  if GetInventoryItemID then
    for slot = 1, 19 do
      local id = GetInventoryItemID("player", slot)
      if id then
        local link = GetInventoryItemLink and GetInventoryItemLink("player", slot)
        local itemLevel = GetDetailedItemLevelInfo and link and GetDetailedItemLevelInfo(link)
        if not finite(itemLevel) and GetItemInfo then local _, _, _, level = GetItemInfo(id); itemLevel = level end
        append(equipment, row(3, slot, id, finite(itemLevel) and itemLevel or nil))
        if not finite(itemLevel) then missing("equipment.itemLevel:" .. tostring(slot)) end
        addItem(id)
      end
    end
    result.equipment = equipment
  else missing("equipment") end
  local bags, totals, unknownCounts = array(0), {}, {}
  local maxBag = NUM_TOTAL_EQUIPPED_BAG_SLOTS or NUM_BAG_SLOTS
  local getBagSlots = C_Container and C_Container.GetContainerNumSlots or GetContainerNumSlots
  local getBagInfo = C_Container and C_Container.GetContainerItemInfo
  local getBagId = GetContainerItemID
  if maxBag ~= nil and getBagSlots and (getBagInfo or getBagId) then
    local completeBags = true
    for bag = 0, maxBag do
      local slots = getBagSlots(bag)
      if not finite(slots) then
        completeBags = false
        missing("bags.slots:" .. tostring(bag))
      else
      for slot = 1, slots do
        local id, count
        if C_Container and C_Container.GetContainerItemInfo then
          local info = C_Container.GetContainerItemInfo(bag, slot)
          if info then id, count = info.itemID, info.stackCount end
        elseif GetContainerItemID then
          id = GetContainerItemID(bag, slot)
          if id and GetContainerItemInfo then local _, itemCount = GetContainerItemInfo(bag, slot); count = itemCount end
        end
        if id then
          if finite(count) then totals[id] = (totals[id] or 0) + count
          else unknownCounts[id] = true; missing("bags.count:" .. tostring(id)) end
        end
      end
      end
    end
    for id, count in pairs(totals) do
      local total = count
      if unknownCounts[id] then total = nil end
      append(bags, row(2, id, total))
      addItem(id)
    end
    for id in pairs(unknownCounts) do
      if totals[id] == nil then append(bags, row(2, id, nil)); addItem(id) end
    end
    table.sort(bags, function(a, b) return a[1] < b[1] end)
    if completeBags then result.bags = bags else missing("bags") end
  else missing("bags") end
  table.sort(itemNames, function(a, b) return a[1] < b[1] end)
  result.items = itemNames
  return json(result)
end

local function splitContext(value)
  local fields = {}
  for index = 1, 4 do
    local separator = value:find("|", 1, true)
    if not separator then fields[#fields + 1] = value; return fields end
    fields[#fields + 1] = value:sub(1, separator - 1)
    value = value:sub(separator + 1)
  end
  fields[#fields + 1] = value
  return fields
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
local focusButton = CreateFrame("Button", "WoWForeverAssistantBridgeFocusButton", UIParent, "SecureActionButtonTemplate")
focusButton:RegisterForClicks("AnyDown")
focusButton:SetScript("OnClick", focusTransport)
if SetOverrideBindingClick then
  SetOverrideBindingClick(frame, true, "CTRL-F12", "WoWForeverAssistantBridgeFocusButton")
end

local requestId, nonce, phase
local generation = 0
local results = {}
local pending
local processingCommand = false
local traceEvents, traceSequence, traceStarted = array(0), 0, 0

trace = function(stage, status, data)
  pcall(function()
    traceSequence = traceSequence + 1
    append(traceEvents, { seq = traceSequence,
      elapsedMs = math.max(0, math.floor(((GetTime and GetTime() or traceStarted) - traceStarted) * 1000)),
      stage = stage, status = status, data = data })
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
  edit:SetText("")
  releaseFocus()
  edit:Hide()
end

local function acknowledge(status)
  if not requestId or not nonce then return end
  phase = "ack"
  safeTrace("acknowledgement", status)
  local response = "WFBRIDGE:1:" .. requestId .. ":" .. nonce .. ":" .. status
  local metadata = traceMetadata()
  if metadata then response = response .. "|trace:" .. metadata end
  edit:SetText(response)
  edit:HighlightText()
  edit:Show()
  releaseFocus()
end

local function acknowledgeContext(payload)
  phase = "ack"
  safeTrace("context", "captured")
  local response = "WFBRIDGE:1:" .. requestId .. ":" .. nonce .. ":context:" .. payload
  local metadata = traceMetadata()
  if metadata then response = "WFBRIDGE:1:" .. requestId .. ":" .. nonce .. ":context:" .. payload:sub(1, -2) .. ',"_trace":' .. metadata .. "}" end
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
  if kind == "context" then
    if #fields ~= 4 or fields[2] ~= "1" or id ~= requestId or attempt ~= nonce then
      acknowledge("context_error")
      return
    end
    trace("context", "requested")
    local ok, payload = pcall(characterContext)
    if ok and type(payload) == "string" then acknowledgeContext(payload)
    else trace("context", "error", luaError(payload)); acknowledge("context_error") end
    return
  end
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
    acknowledge("command_error")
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

frame:SetScript("OnEvent", chatResult)
edit:SetScript("OnTextChanged", function(self, userInput)
  if userInput then
    local text = self:GetText()
    local kind = text:match("^([^|]+)|")
    if kind == "start" then
      local fields = split(text)
      if #fields == 4 and fields[2] == "1" and fields[3] ~= "" and fields[4] ~= "" then
        closeTransport()
        generation = generation + 1
        requestId, nonce, phase = fields[3], fields[4], "payload"
        traceEvents, traceSequence = array(0), 0
        traceStarted = GetTime and GetTime() or 0
        trace("transport", "started")
        acknowledge("ready")
        phase = "payload"
      end
    elseif phase == "payload" then
      local ok, err = pcall(dispatch, kind == "context" and splitContext(text) or split(text))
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
    local current = generation
    C_Timer.After(0, function() if generation == current then releaseFocus() end end)
  end
end)
