-- Nearby rare alerts for the WoW 1.12 client.
RealmDeckRares = RealmDeckRares or {}
local rares = RealmDeckRares
local settings

local function loadSettings()
	if type(RealmDeckRareAlerts) ~= "table" then RealmDeckRareAlerts = {} end
	settings = RealmDeckRareAlerts
	if settings.enabled == nil then settings.enabled = true end
	if settings.sound == nil then settings.sound = true end
	if settings.timeout == nil then settings.timeout = 0 end
end

local combat, attacking = false, false
local autoRepeat = false
local scanElapsed = 0
local alerted = {}
local card

local function isRare(classification)
	return classification == "rare" or classification == "rareelite" or classification == "worldboss"
end

local cachedMap, cachedNames
local function zoneNames()
	local db = QuestieOcto and QuestieOcto.DatabaseAPI
	local ids = db and db.GetTrackingMeta and db:GetTrackingMeta("rares")
	if type(ids) ~= "table" then return nil end
	local map = db:GetMapIDByName(GetZoneText()) or db:GetMapIDByName(GetRealZoneText())
	if not map then return nil end
	if map == cachedMap and cachedNames then return cachedNames end
	local names = {}
	-- Tracking metadata keys are creature IDs; values are levels.
	for key in pairs(ids) do
		local id = tonumber(key)
		if id and id > 0 then
			for _, area in ipairs(db:GetCreatureMapIDs(id) or {}) do
				if area == map then
					local name = db:GetCreatureName(id)
					if type(name) == "string" and string.find(name, "%S") and name ~= "Creature " .. id then
						names[name] = true
					end
					break
				end
			end
		end
	end
	cachedMap, cachedNames = map, next(names) and names or nil
	return cachedNames
end

local function isValidTarget(expectedName, listed)
	if not UnitExists("target") or UnitIsDead("target") or not UnitCanAttack("target", "player") then return false end
	if expectedName and UnitName("target") ~= expectedName then return false end
	return listed or isRare(UnitClassification("target"))
end

local function restoreTarget(name)
	if name then
		if UnitName("target") ~= name then TargetByName(name, true) end
		if UnitName("target") ~= name then ClearTarget() end
	else
		ClearTarget()
	end
end

local function makeCard()
	card = CreateFrame("Button", "RealmDeckRareAlertCard", UIParent)
	card:SetFrameStrata("HIGH")
	card:SetWidth(330)
	card:SetHeight(88)
	if RealmDeckTouchShortcuts then card:SetPoint("TOP", RealmDeckTouchShortcuts, "BOTTOM", 0, -8)
	else card:SetPoint("TOP", UIParent, "TOP", 0, -42) end
	card:SetClampedToScreen(true)
	card:EnableMouse(true)
	card:RegisterForClicks("LeftButtonUp")
	card:SetBackdrop({ bgFile = "Interface\\Tooltips\\UI-Tooltip-Background", edgeFile = "Interface\\Tooltips\\UI-Tooltip-Border", tile = true, tileSize = 16, edgeSize = 16, insets = { left = 4, right = 4, top = 4, bottom = 4 } })
	card:SetBackdropColor(0.06, 0.04, 0.02, 0.96)
	card:SetBackdropBorderColor(1, 0.82, 0.2, 1)
	local portrait = card:CreateTexture(nil, "ARTWORK")
	portrait:SetWidth(64)
	portrait:SetHeight(64)
	portrait:SetPoint("LEFT", card, "LEFT", 10, 0)
	card.portrait = portrait
	local name = card:CreateFontString(nil, "OVERLAY", "GameFontNormalLarge")
	name:SetPoint("TOPLEFT", portrait, "TOPRIGHT", 10, -5)
	name:SetWidth(205)
	name:SetJustifyH("LEFT")
	card.nameText = name
	local detail = card:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
	detail:SetPoint("TOPLEFT", name, "BOTTOMLEFT", 0, -3)
	card.detailText = detail
	local hint = card:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
	hint:SetPoint("BOTTOMLEFT", portrait, "BOTTOMRIGHT", 10, 2)
	hint:SetText("Toca para targetear")
	hint:SetTextColor(1, 0.82, 0.2)
	local close = CreateFrame("Button", nil, card)
	close:SetWidth(32)
	close:SetHeight(32)
	close:SetPoint("TOPRIGHT", card, "TOPRIGHT", -2, -2)
	local closeText = close:CreateFontString(nil, "OVERLAY", "GameFontNormalLarge")
	closeText:SetAllPoints(close)
	closeText:SetText("X")
	close:SetScript("OnClick", function() card:Hide() end)
	card:SetScript("OnClick", function()
		if card.testOnly then card:Hide(); return end
		local targetName = card.rareName
		local targetClass = card.rareClass
		local original = UnitExists("target") and UnitName("target") or nil
		TargetByName(targetName, true)
		if isValidTarget(targetName, card.listed) and UnitClassification("target") == targetClass then
			card:Hide()
		else
			pcall(restoreTarget, original)
			DEFAULT_CHAT_FRAME:AddMessage("RealmDeck: ya no está cerca")
			card:Hide()
		end
	end)
	card:Hide()
end

local function showAlert(name, classification, level, test)
	if not settings then loadSettings() end
	if not card then makeCard() end
	card.rareName = name
	card.rareClass = classification
	card.nameText:SetText(name or "Rare cercano")
	local detail = classification or "Rare"
	if level and level > 0 then detail = detail .. " · nivel " .. tostring(level) end
	card.detailText:SetText(detail)
	card.testOnly = test
	card.shownAt = GetTime()
	card:Show()
	if settings.sound and PlaySound then PlaySound("TellMessage") end
end

local function scan()
	if combat or attacking or autoRepeat or (UnitAffectingCombat and UnitAffectingCombat("player")) then
		return nil, "Escaneo pausado durante el combate o ataque"
	end
	local original = UnitExists("target") and UnitName("target") or nil
	local ready, names = pcall(zoneNames)
	if not ready then names = nil end
	local notice
	if not names then notice = "Questie: sin lista de zona o cargando; solo objetivo actual" end
	local oldErrors, oldSound = UIErrorsFrame_OnEvent, PlaySound
	UIErrorsFrame_OnEvent = function() end
	PlaySound = function() end
	local foundName, foundClass, foundLevel
	local detected
	local ok = pcall(function()
		if not names and not original then return end
		for candidate in pairs(names or { [original] = true }) do
			if names then TargetByName(candidate, true) end
			if isValidTarget(candidate, names ~= nil) then
				detected = candidate
				local previous = alerted[candidate]
				if settings.enabled and (not previous or GetTime() - previous >= 60) then
					foundName = candidate
					foundClass = UnitClassification("target")
					foundLevel = UnitLevel("target")
					if not card then makeCard() end
					SetPortraitTexture(card.portrait, "target")
					alerted[candidate] = GetTime()
					break
				end
			end
		end
	end)
	if names then pcall(restoreTarget, original) end
	UIErrorsFrame_OnEvent = oldErrors
	PlaySound = oldSound
	if ok and foundName then
		card.listed = names ~= nil
		showAlert(foundName, foundClass, foundLevel, false)
	end
	return detected, notice
end

function rares:IsEnabled()
	if not settings then loadSettings() end
	return settings.enabled
end

function rares:SetEnabled(enabled)
	if not settings then loadSettings() end
	settings.enabled = enabled and true or false
	if not settings.enabled and card then card:Hide() end
	return settings.enabled
end

function rares:SetSound(enabled)
	if not settings then loadSettings() end
	settings.sound = enabled and true or false
	return settings.sound
end

function rares:IsSoundEnabled()
	if not settings then loadSettings() end
	return settings.sound
end

function rares:Scan()
	return scan()
end

local function command(message)
	local _, _, action, value = string.find(message or "", "^(%S*)%s*(%S*)")
	action = string.lower(action or "")
	value = string.lower(value or "")
	if action == "on" or action == "off" then
		rares:SetEnabled(action == "on")
		DEFAULT_CHAT_FRAME:AddMessage("RealmDeck rares: " .. action)
	elseif action == "sound" and (value == "on" or value == "off") then
		rares:SetSound(value == "on")
		DEFAULT_CHAT_FRAME:AddMessage("RealmDeck rare sound: " .. value)
	elseif action == "timeout" then
		local seconds = value == "off" and 0 or tonumber(value)
		if not seconds or seconds < 0 then
			DEFAULT_CHAT_FRAME:AddMessage("/rdrare timeout off|<segundos>")
			return
		end
		settings.timeout = seconds
		if card and card:IsShown() then card.shownAt = GetTime() end
		DEFAULT_CHAT_FRAME:AddMessage("RealmDeck autocierre: " .. (seconds > 0 and seconds .. " s" or "off"))
	elseif action == "status" then
		if not settings then loadSettings() end
		DEFAULT_CHAT_FRAME:AddMessage("RealmDeck rares: " .. (settings.enabled and "on" or "off") .. ", sonido " .. (settings.sound and "on" or "off"))
	elseif action == "test" then
		local name = UnitExists("target") and UnitName("target") or "Rare de prueba"
		if UnitExists("target") then
			if not card then makeCard() end
			SetPortraitTexture(card.portrait, "target")
		else
			if not card then makeCard() end
			card.portrait:SetTexture("Interface\\Icons\\INV_Misc_MonsterScales_15")
		end
		showAlert(name, UnitExists("target") and UnitClassification("target") or "Rare", UnitExists("target") and UnitLevel("target") or nil, true)
	elseif action == "scan" then
		local found, notice = scan()
		if notice then
			DEFAULT_CHAT_FRAME:AddMessage(notice)
			if not found then return end
		end
		DEFAULT_CHAT_FRAME:AddMessage(found and ("RealmDeck: rare encontrado: " .. found) or "RealmDeck: no se encontró ningún rare cercano")
	else
		DEFAULT_CHAT_FRAME:AddMessage("/rdrare on|off, sound on|off, timeout off|<segundos>, test, status, scan")
	end
end

SLASH_REALDECKRARE1 = "/rdrare"
SlashCmdList["REALDECKRARE"] = command

local events = CreateFrame("Frame")
events:RegisterEvent("VARIABLES_LOADED")
events:RegisterEvent("PLAYER_REGEN_DISABLED")
events:RegisterEvent("PLAYER_REGEN_ENABLED")
events:RegisterEvent("PLAYER_ENTER_COMBAT")
events:RegisterEvent("PLAYER_LEAVE_COMBAT")
events:RegisterEvent("START_AUTOREPEAT_SPELL")
events:RegisterEvent("STOP_AUTOREPEAT_SPELL")
local zoneEvents = { PLAYER_ENTERING_WORLD = true, ZONE_CHANGED = true, ZONE_CHANGED_NEW_AREA = true, MINIMAP_ZONE_CHANGED = true }
for name in pairs(zoneEvents) do events:RegisterEvent(name) end
events:SetScript("OnEvent", function(self, eventName)
	local event = eventName or event
	if zoneEvents[event] then cachedMap, cachedNames = nil, nil end
	if event == "VARIABLES_LOADED" then loadSettings()
	elseif event == "PLAYER_ENTER_COMBAT" then attacking = true
	elseif event == "PLAYER_REGEN_DISABLED" then combat = true
	elseif event == "PLAYER_LEAVE_COMBAT" then attacking = false
	elseif event == "PLAYER_REGEN_ENABLED" then combat = false
	elseif event == "START_AUTOREPEAT_SPELL" then autoRepeat = true
	elseif event == "STOP_AUTOREPEAT_SPELL" then autoRepeat = false end
end)

local ticker = CreateFrame("Frame")
ticker:SetScript("OnUpdate", function(self, elapsed)
	elapsed = elapsed or 0
	if card and card:IsShown() and settings.timeout > 0 and GetTime() - card.shownAt >= settings.timeout then
		card:Hide()
	end
	if not settings or not settings.enabled or combat or attacking or autoRepeat then return end
	scanElapsed = scanElapsed + elapsed
	if scanElapsed >= 1.25 then
		scanElapsed = 0
		scan()
	end
end)
