-- RealmDeck auxiliary touch controls: shapeshift forms, pet commands and shaman totems.
local screenWidth, screenHeight = 1440, 664
local buttons, formButtons, stanceButtons, totemMenuButtons = {}, {}, {}, {}
local selectorOpen = false
local totemMenuOpen = false
local stances = {
	{ "PASSIVE", "PetPassiveMode", "Interface\\Icons\\Ability_Seal" },
	{ "DEFENSIVE", "PetDefensiveMode", "Interface\\Icons\\Ability_Defend" },
	{ "AGGRESSIVE", "PetAggressiveMode", "Interface\\Icons\\Ability_Rogue_Ambush" }
}
-- Vanilla 1.12 totem icon textures -> element slot (1 fire, 2 earth, 3 water, 4 air).
-- Same mapping used by pfUI's libtotem for 1.12.
local totemSlotsByTexture = {
	Spell_Fire_SealOfFire = 1,
	Spell_Nature_GuardianWard = 1,
	Spell_FrostResistanceTotem_01 = 1,
	Spell_Fire_SelfDestruct = 1,
	Spell_Fire_SearingTotem = 1,
	Spell_Nature_StrengthOfEarthTotem02 = 2,
	Spell_Nature_StoneClawTotem = 2,
	Spell_Nature_StoneSkinTotem = 2,
	Spell_Nature_EarthBindTotem = 2,
	Spell_Nature_TremorTotem = 2,
	Spell_Nature_DiseaseCleansingTotem = 3,
	Spell_FireResistanceTotem_01 = 3,
	INV_Spear_04 = 3,
	Spell_Nature_ManaRegenTotem = 3,
	Spell_Frost_SummonWaterElemental = 3,
	Spell_Nature_PoisonCleansingTotem = 3,
	Spell_Nature_InvisibilityTotem = 4,
	Spell_Nature_GroundingTotem = 4,
	Spell_Nature_NatureResistanceTotem = 4,
	Spell_Nature_Brilliance = 4,
	Spell_Nature_Windfury = 4,
	Spell_Nature_EarthBind = 4,
}
local totemChoices = { {}, {}, {}, {} } -- per slot: list of { icon, name, index, rank }
local totemSelected = {} -- per slot: { icon }
local totemResolved = {} -- per slot: choice entry (with index)
local controller = CreateFrame("Frame", nil, UIParent)

local function protectedCall(fn, a, b)
	if type(fn) ~= "function" then return end
	if pcall then return pcall(fn, a, b) end
	return fn(a, b)
end

local function isShamanClass()
	local localized, token = UnitClass("player")
	local candidate = string.upper(tostring(token or localized or ""))
	return string.find(candidate, "SHAMAN", 1, true) ~= nil or string.find(candidate, "CHAM", 1, true) ~= nil
end

local function anchor(button, x, y, size)
	local sx, sy = UIParent:GetWidth() / screenWidth, UIParent:GetHeight() / screenHeight
	button:SetWidth(size * sx)
	button:SetHeight(size * sy)
	button:ClearAllPoints()
	button:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x * sx, UIParent:GetHeight() - y * sy)
end

local function ensureIcon(button, icon)
	if not button.icon then
		local texture = button:CreateTexture(nil, "ARTWORK")
		texture:SetAllPoints(button)
		button.icon = texture
	end
	if icon then button.icon:SetTexture(icon) end
end

local function makeButton(name, icon, x, y, size, click)
	local button = CreateFrame("Button", name, UIParent)
	button:SetFrameStrata("MEDIUM")
	button:EnableMouse(true)
	button:RegisterForClicks("LeftButtonUp")
	anchor(button, x, y, size)
	if type(RealmDeckDecorate) == "function" then protectedCall(RealmDeckDecorate, button) end
	ensureIcon(button, icon)
	button:SetScript("OnClick", click)
	return button
end

local function setIcon(button, texture)
	if texture then ensureIcon(button, texture) end
end

local function setEnabled(button, enabled)
	if button.icon and button.icon.SetVertexColor then
		if enabled then button.icon:SetVertexColor(1, 1, 1, 1) else button.icon:SetVertexColor(0.45, 0.45, 0.45, 1) end
	end
end

local function placeButtons()
	local wheelX, wheelY = RealmDeckWheelX or 1294, RealmDeckWheelY or 507
	local rowCount = 4
	if isShamanClass() then rowCount = 5 end
	local startX = math.max(120, wheelX - (table.getn(formButtons) + rowCount) * 88 - 100)
	local y = math.max(95, wheelY - 142)
	local i
	for i = 1, table.getn(formButtons) do anchor(formButtons[i], startX + (i - 1) * 88, y, 84) end
	local petX = startX + table.getn(formButtons) * 88 + 20
	for i = 1, 4 do anchor(buttons[i], petX + (i - 1) * 88, y, 84) end
	anchor(buttons[5], petX + 4 * 88, y, 84)
	for i = 1, 3 do anchor(stanceButtons[i], petX + 88 + (i - 1) * 88, y + 88, 80) end
	for i = 1, table.getn(totemMenuButtons) do
		local col = math.mod(i - 1, 6)
		local row = math.floor((i - 1) / 6)
		anchor(totemMenuButtons[i], petX + col * 88, y + 88 + row * 88, 80)
	end
end

local function isBagOpen()
	local i
	for i = 1, NUM_CONTAINER_FRAMES or 13 do
		local frame = getglobal and getglobal("ContainerFrame" .. i)
		if frame and frame.IsVisible and frame:IsVisible() then return true end
	end
	return false
end

local function hideAll()
	local i
	for i = 1, table.getn(formButtons) do formButtons[i]:Hide() end
	for i = 1, 5 do buttons[i]:Hide() end
	for i = 1, 3 do stanceButtons[i]:Hide() end
	for i = 1, table.getn(totemMenuButtons) do totemMenuButtons[i]:Hide() end
end

local function petAction(index)
	local name, subtext, texture, isToken, active
	if GetPetActionInfo then name, subtext, texture, isToken, active = GetPetActionInfo(index) end
	if isToken and name and getglobal then texture = getglobal(name) or texture end
	return name, texture, active
end

local function findPetAction(wanted)
	local index
	for index = 1, 10 do
		local name = petAction(index)
		if name and string.find(string.upper(name), wanted, 1, true) then return index end
	end
end

local function castPet(index, fallback)
	if fallback and type(_G[fallback]) == "function" then protectedCall(_G[fallback])
	elseif index and CastPetAction then protectedCall(CastPetAction, index) end
end

local function updateForms()
	local count = GetNumShapeshiftForms and GetNumShapeshiftForms() or 0
	local i
	for i = 1, count do
		local index = i
		local texture, name, active, castable = GetShapeshiftFormInfo(index)
		local button = formButtons[i]
		if not button then
			button = makeButton("RealmDeckAuxForm" .. i, texture, 340, 300, 84, function() protectedCall(CastShapeshiftForm, index) end)
			formButtons[i] = button
		end
		setIcon(button, texture)
		button.formName = name
		setEnabled(button, castable ~= 0 and castable ~= false)
		if button.ring then
			if active then button.ring:SetTexture(1, 0.72, 0.18) else button.ring:SetTexture(0.94, 0.77, 0.46) end
		end
		local start, duration, enabled = 0, 0, 0
		if GetShapeshiftFormCooldown then start, duration, enabled = GetShapeshiftFormCooldown(i) end
		if RealmDeckCooldown then pcall(RealmDeckCooldown, button, start, duration, enabled) end
		button:Show()
	end
	for i = count + 1, table.getn(formButtons) do formButtons[i]:Hide() end
	placeButtons()
end

local function updatePet()
	local hasPet = PetHasActionBar and PetHasActionBar()
	local names = { "ATTACK", "FOLLOW", "WAIT", "POSTURE" }
	local icons = { "Interface\\Icons\\Ability_Hunter_Pet_Assist", "Interface\\Icons\\Ability_Hunter_Pet_Come", "Interface\\Icons\\Ability_Hunter_Pet_Stay", "Interface\\Icons\\Ability_Druid_CatForm" }
	local i
	for i = 1, 3 do
		local buttonIndex = i
		local index = findPetAction(names[buttonIndex])
		local fallback = ({ "PetAttack", "PetFollow", "PetWait" })[buttonIndex]
		buttons[buttonIndex].petActionIndex = index
		if index then local _, texture = petAction(index); setIcon(buttons[buttonIndex], texture) else setIcon(buttons[buttonIndex], icons[buttonIndex]) end
		buttons[buttonIndex]:SetScript("OnClick", function() castPet(buttons[buttonIndex].petActionIndex, fallback) end)
	end
	local postureIndex = findPetAction("PASSIVE") or findPetAction("DEFENSIVE") or findPetAction("AGGRESSIVE")
	buttons[4].petActionIndex = postureIndex
	if postureIndex then
		local _, texture, active = petAction(postureIndex)
		setIcon(buttons[4], texture)
		if buttons[4].ring then
			if active then buttons[4].ring:SetTexture(1, 0.72, 0.18) else buttons[4].ring:SetTexture(0.94, 0.77, 0.46) end
		end
	else setIcon(buttons[4], icons[4]) end
	buttons[4]:SetScript("OnClick", function() selectorOpen = not selectorOpen; updatePet() end)
	for i = 1, 3 do
		local active = false
		local index = findPetAction(stances[i][1])
		if index then local _, _, current = petAction(index); active = current end
		if stanceButtons[i].ring then
			if active then stanceButtons[i].ring:SetTexture(1, 0.72, 0.18) else stanceButtons[i].ring:SetTexture(0.94, 0.77, 0.46) end
		end
	end
	if hasPet then for i = 1, 4 do buttons[i]:Show() end else for i = 1, 4 do buttons[i]:Hide() end; selectorOpen = false end
	for i = 1, 3 do if hasPet and selectorOpen then stanceButtons[i]:Show() else stanceButtons[i]:Hide() end end
	buttons[5]:Hide()
	for i = 1, table.getn(totemMenuButtons) do totemMenuButtons[i]:Hide() end
end

local function rankNumber(rank)
	if not rank then return 0 end
	local _, _, num = string.find(rank, "(%d+)")
	return tonumber(num) or 0
end

local function totemSlotForIcon(icon)
	if not icon then return nil end
	local key, slot
	for key, slot in pairs(totemSlotsByTexture) do
		if string.find(icon, key, 1, true) then return slot end
	end
	return nil
end

local function scanTotems()
	totemChoices = { {}, {}, {}, {} }
	if type(GetNumSpellTabs) ~= "function" or type(GetSpellTabInfo) ~= "function" or type(GetSpellName) ~= "function" then return end
	local tabs = GetNumSpellTabs() or 0
	local tab
	for tab = 1, tabs do
		local tabName, tabTexture, offset, count = GetSpellTabInfo(tab)
		if offset and count then
			local i
			for i = offset + 1, offset + count do
				local name, rank = GetSpellName(i, BOOKTYPE_SPELL)
				local icon = nil
				if GetSpellTexture then
					local ok, texture = pcall(GetSpellTexture, i, BOOKTYPE_SPELL)
					if ok then icon = texture end
				end
				local slot = totemSlotForIcon(icon)
				if slot and name then
					local list = totemChoices[slot]
					local found = nil
					local j
					for j = 1, table.getn(list) do
						if list[j].icon == icon then found = list[j] end
					end
					local rankValue = rankNumber(rank)
					if found then
						if rankValue > found.rank then
							found.rank = rankValue
							found.index = i
							found.name = name
						end
					else
						list[table.getn(list) + 1] = { icon = icon, name = name, index = i, rank = rankValue, slot = slot }
					end
				end
			end
		end
	end
	local slot
	for slot = 1, 4 do
		local list = totemChoices[slot]
		local selected = nil
		local wantIcon = totemSelected[slot] and totemSelected[slot].icon
		local i
		for i = 1, table.getn(list) do
			if wantIcon and list[i].icon == wantIcon then selected = list[i] end
		end
		if not selected then
			for i = 1, table.getn(list) do
				if not selected or list[i].rank > selected.rank then selected = list[i] end
			end
			if selected then totemSelected[slot] = { icon = selected.icon } end
		end
		totemResolved[slot] = selected
	end
end

local function castTotemSlot(slot)
	local entry = totemResolved[slot]
	if entry and type(CastSpell) == "function" then protectedCall(CastSpell, entry.index, BOOKTYPE_SPELL) end
end

local function refreshTotemMenu()
	local list = {}
	local slot, i
	for slot = 1, 4 do
		local arr = totemChoices[slot]
		for i = 1, table.getn(arr) do
			arr[i].slot = slot
			list[table.getn(list) + 1] = arr[i]
		end
	end
	for i = 1, table.getn(list) do
		if not totemMenuButtons[i] then
			totemMenuButtons[i] = makeButton("RealmDeckAuxTotem" .. i, list[i].icon, 0, 0, 80, function() end)
		end
		local button = totemMenuButtons[i]
		local entry = list[i]
		setIcon(button, entry.icon)
		button:SetScript("OnClick", function()
			totemSelected[entry.slot] = { icon = entry.icon }
			totemResolved[entry.slot] = entry
			totemMenuOpen = false
			refreshTotemMenu()
		end)
		button:Show()
	end
	for i = table.getn(list) + 1, table.getn(totemMenuButtons) do totemMenuButtons[i]:Hide() end
	placeButtons()
end

local function updateTotems()
	local i
	for i = 1, 4 do
		local button = buttons[i]
		local entry = totemResolved[i]
		if entry then
			local slot = i
			setIcon(button, entry.icon)
			button:SetScript("OnClick", function() castTotemSlot(slot) end)
			button:Show()
			if GetSpellCooldown and RealmDeckCooldown then
				local ok, start, duration, enabled = pcall(GetSpellCooldown, entry.index, BOOKTYPE_SPELL)
				if ok then pcall(RealmDeckCooldown, button, start, duration, enabled) end
			end
		else
			button:Hide()
		end
	end
	setIcon(buttons[5], "Interface\\Icons\\INV_Misc_QuestionMark")
	buttons[5]:SetScript("OnClick", function() totemMenuOpen = not totemMenuOpen; refreshTotemMenu() end)
	buttons[5]:Show()
	if totemMenuOpen then refreshTotemMenu() else
		for i = 1, table.getn(totemMenuButtons) do totemMenuButtons[i]:Hide() end
	end
	selectorOpen = false
	for i = 1, 3 do stanceButtons[i]:Hide() end
end

local function refresh()
	if RealmDeckTouchEditing or isBagOpen() then hideAll(); return end
	updateForms()
	if isShamanClass() then updateTotems() else updatePet() end
end

buttons[1] = makeButton("RealmDeckAuxPetAttack", "Interface\\Icons\\Ability_Hunter_Pet_Assist", 0, 0, 84, function() end)
buttons[2] = makeButton("RealmDeckAuxPetFollow", "Interface\\Icons\\Ability_Hunter_Pet_Come", 0, 0, 84, function() end)
buttons[3] = makeButton("RealmDeckAuxPetWait", "Interface\\Icons\\Ability_Hunter_Pet_Stay", 0, 0, 84, function() end)
buttons[4] = makeButton("RealmDeckAuxPetStance", "Interface\\Icons\\Ability_Druid_CatForm", 0, 0, 84, function() end)
buttons[5] = makeButton("RealmDeckAuxTotemMenu", "Interface\\Icons\\INV_Misc_QuestionMark", 0, 0, 84, function() end)
local i
for i = 1, 3 do
	local stance = stances[i]
	stanceButtons[i] = makeButton("RealmDeckAuxPet" .. stance[1], stance[3], 0, 0, 80, function()
		local fn = _G[stance[2]]
		if type(fn) == "function" then protectedCall(fn) else castPet(findPetAction(stance[1])) end
		selectorOpen = false
		updatePet()
	end)
end

controller:RegisterEvent("PLAYER_ENTERING_WORLD")
controller:RegisterEvent("PLAYER_LOGIN")
controller:RegisterEvent("SPELLS_CHANGED")
controller:RegisterEvent("UPDATE_SHAPESHIFT_FORMS")
controller:RegisterEvent("PLAYER_AURAS_CHANGED")
controller:RegisterEvent("SPELL_UPDATE_COOLDOWN")
controller:RegisterEvent("SPELL_UPDATE_USABLE")
controller:RegisterEvent("UNIT_PET")
controller:RegisterEvent("PET_BAR_UPDATE")
controller:RegisterEvent("PET_BAR_UPDATE_COOLDOWN")
controller:RegisterEvent("UNIT_FLAGS")
controller:SetScript("OnEvent", function()
	local ev = event
	local target = arg1
	if (ev == "UNIT_PET" or ev == "UNIT_FLAGS") and target and target ~= "player" then return end
	if ev == "SPELLS_CHANGED" or ev == "PLAYER_LOGIN" or ev == "PLAYER_ENTERING_WORLD" then
		if isShamanClass() then scanTotems() end
	end
	refresh()
end)
controller:SetScript("OnUpdate", function()
	local elapsed = arg1 or 0
	if type(elapsed) ~= "number" then elapsed = 0 end
	local total = (controller.elapsed or 0) + elapsed
	if total < 0.25 then controller.elapsed = total; return end
	controller.elapsed = 0
	refresh()
end)
if isShamanClass() then scanTotems() end
placeButtons()
refresh()
