-- Auxiliary controls for the Vanilla touch addon. The wheel owns its own layout.
if not (RealmDeckDecorate and RealmDeckResize and RealmDeckCooldown) then return end

local _, class = UnitClass("player")
local druid = class == "DRUID"
local shaman = class == "SHAMAN"
local petClass = class == "HUNTER" or class == "WARLOCK"
if not druid and not shaman and not petClass then return end
if druid and not (GetNumShapeshiftForms and GetShapeshiftFormInfo and CastShapeshiftForm) then return end
if petClass and not (PetHasActionBar and GetPetActionInfo) then return end

local controller = CreateFrame("Frame", nil, UIParent)
controller:SetFrameStrata("MEDIUM")
controller:EnableMouse(false)
local row, choices = {}, {}
local count, open, dirty = 0, false, true
local hit, pitch = 84, 88
local petCommands = {
	{ "PET_ATTACK", PetAttack, "Ability_GhoulFrenzy" },
	{ "PET_FOLLOW", PetFollow, "Ability_Tracking" },
	{ "PET_WAIT", PetWait, "Spell_Nature_TimeStop" },
	{ "PET_MODE_PASSIVE", PetPassiveMode, "Ability_Seal" },
	{ "PET_MODE_DEFENSIVE", PetDefensiveMode, "Ability_Defend" },
	{ "PET_MODE_AGGRESSIVE", PetAggressiveMode, "Ability_Racial_BloodRage" },
}
-- Vanilla 1.12 shaman totem icon textures -> element slot (1 fire, 2 earth, 3 water, 4 air).
-- Same icon mapping pfUI's libtotem uses for 1.12.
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
local totemChoices = { {}, {}, {}, {} }
local totemSelected = {}
local totemResolved = {}
local choiceCount = 0
local function on(value) return value and value ~= 0 end

local function makeButton(group, index, click, label)
	local button = CreateFrame("Button", nil, controller)
	button:Hide()
	button:EnableMouse(true)
	button:RegisterForClicks("LeftButtonUp")
	local visual = CreateFrame("Frame", nil, button)
	visual:EnableMouse(false)
	visual:SetPoint("CENTER", button, "CENTER", 0, label and 7 or 0)
	visual:SetWidth(64)
	visual:SetHeight(64)
	RealmDeckDecorate(visual)
	button.visual = visual
	if label then
		local text = button:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
		text:SetPoint("BOTTOM", button, "BOTTOM", 0, 0)
		text:SetText(label)
	end
	button:SetScript("OnClick", function() if RealmDeckTouchEditing then return end pcall(click, button, index) end)
	group[index] = button
	return button
end

local function appearance(button, texture, active, usable)
	local visual = button.visual
	if button.texture ~= texture then
		button.texture = texture
		visual.icon:SetTexture(texture)
	end
	if usable then visual.icon:SetVertexColor(1, 1, 1, 1)
	else visual.icon:SetVertexColor(0.45, 0.45, 0.45, 1) end
	if active then visual.ring:SetTexture(1, 0.78, 0.22)
	else visual.ring:SetTexture(0.54, 0.54, 0.54) end
end

local function updateForms()
	count = GetNumShapeshiftForms() or 0
	for i = 1, count do
		local texture, name, active, castable = GetShapeshiftFormInfo(i)
		local button = row[i] or makeButton(row, i, function(_, index) CastShapeshiftForm(index) end)
		appearance(button, texture, on(active), on(castable))
		if GetShapeshiftFormCooldown then RealmDeckCooldown(button.visual, GetShapeshiftFormCooldown(i)) end
	end
end

local function castPet(index)
	if not on(PetHasActionBar()) then return end
	local command = petCommands[index]
	if command[2] then command[2]()
	elseif command.slot and CastPetAction then CastPetAction(command.slot) end
	open, dirty = false, true
	for i = 1, table.getn(choices) do choices[i]:Hide() end
end

local function updatePet()
	if not on(PetHasActionBar()) then count, open = 0, false; return end
	count = 4
	for _, command in ipairs(petCommands) do
		command.slot, command.active = nil, false
		command.texture = "Interface\\Icons\\" .. command[3]
	end
	for slot = 1, 10 do
		local name, subtext, texture, token, active = GetPetActionInfo(slot)
		for _, command in ipairs(petCommands) do
			if name == command[1] then
				if on(token) and texture then texture = getglobal(texture) end
				command.slot, command.texture, command.active = slot, texture or command.texture, on(active)
				break
			end
		end
	end
	local stanceIcon = "Interface\\Icons\\Ability_Hunter_BeastCall"
	for i, command in ipairs(petCommands) do
		if i <= 3 then
			local button = row[i] or makeButton(row, i, function(_, index) castPet(index) end)
			appearance(button, command.texture, command.active, true)
			if command.slot and GetPetActionCooldown then
				RealmDeckCooldown(button.visual, GetPetActionCooldown(command.slot))
			else RealmDeckCooldown(button.visual, 0, 0, 0) end
		else
			local button = choices[i - 3] or makeButton(choices, i - 3, function(_, index) castPet(index + 3) end, getglobal(command[1]))
			appearance(button, command.texture, command.active, true)
			if command.active then stanceIcon = command.texture end
		end
	end
	local button = row[4] or makeButton(row, 4, function() open, dirty = not open, true end)
	appearance(button, stanceIcon, open, true)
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
	if not (GetNumSpellTabs and GetSpellTabInfo and GetSpellName) then return end
	local tabs = GetNumSpellTabs() or 0
	local tab
	for tab = 1, tabs do
		local _, _, offset, total = GetSpellTabInfo(tab)
		if offset and total then
			local i
			for i = offset + 1, offset + total do
				local name, rank = GetSpellName(i, BOOKTYPE_SPELL)
				local icon = GetSpellTexture and GetSpellTexture(i, BOOKTYPE_SPELL) or nil
				local slot = totemSlotForIcon(icon)
				if slot and name then
					local list = totemChoices[slot]
					local found = nil
					local j
					for j = 1, table.getn(list) do
						if list[j].icon == icon then found = list[j] end
					end
					local value = rankNumber(rank)
					if found then
						if value > found.rank then found.rank, found.index, found.name = value, i, name end
					else
						list[table.getn(list) + 1] = { icon = icon, name = name, index = i, rank = value, slot = slot }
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

local function castTotem(slot)
	local entry = totemResolved[slot]
	if entry and CastSpell then CastSpell(entry.index, BOOKTYPE_SPELL) end
end

local function updateTotems()
	scanTotems()
	local available = 0
	local slot
	for slot = 1, 4 do
		local entry = totemResolved[slot]
		if entry then
			available = available + 1
			local button = row[available] or makeButton(row, available, function(_, index)
				local target = row[index]
				if target and target.totemSlot then castTotem(target.totemSlot) end
			end)
			button.totemSlot = slot
			appearance(button, entry.icon, false, true)
			if GetSpellCooldown then
				local start, duration, enabled = GetSpellCooldown(entry.index, BOOKTYPE_SPELL)
				RealmDeckCooldown(button.visual, start, duration, enabled)
			else RealmDeckCooldown(button.visual, 0, 0, 0) end
		end
	end
	if available == 0 then count, open = 0, false; choiceCount = 0; return end
	count = available + 1
	local menu = row[count] or makeButton(row, count, function() open, dirty = not open, true end)
	appearance(menu, "Interface\\Icons\\Spell_Nature_ManaRegenTotem", open, true)
	local list = {}
	local i
	for slot = 1, 4 do
		local arr = totemChoices[slot]
		for i = 1, table.getn(arr) do list[table.getn(list) + 1] = arr[i] end
	end
	for i = 1, table.getn(list) do
		local button = choices[i] or makeButton(choices, i, function(self, index)
			local picked = choices[index].totemEntry
			if picked then totemSelected[picked.slot] = { icon = picked.icon }; totemResolved[picked.slot] = picked end
			open = false
			dirty = true
		end)
		button.totemEntry = list[i]
		appearance(button, list[i].icon, false, true)
		RealmDeckCooldown(button.visual, 0, 0, 0)
	end
	for i = table.getn(list) + 1, table.getn(choices) do choices[i]:Hide() end
	choiceCount = table.getn(list)
end

local function bagsOpen()
	for i = 1, NUM_CONTAINER_FRAMES or 13 do
		local bag = getglobal("ContainerFrame" .. i)
		if bag and bag:IsVisible() then return true end
	end
	return false
end

local function place(button, x, y, width, height, multiplier)
	local sx, sy = width / 1440, height / 664
	local size = math.min(sx, sy) * (multiplier or 1)
	button:SetWidth(hit * size)
	button:SetHeight(hit * size)
	button:ClearAllPoints()
	button:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x * sx, height - y * sy)
	button.visual:SetWidth(64 * size)
	button.visual:SetHeight(64 * size)
	RealmDeckResize(button.visual)
end

local layoutCenterX, layoutCenterY, layoutSpan
local function layout(width, height)
	if count == 0 then return end
	local wheelX, wheelY = RealmDeckWheelX or 1294, RealmDeckWheelY or 507
	local scale = 1.86 * (RealmDeckWheelPercent or 100) / 100
	local span = (count - 1) * pitch + hit
	local left = math.max(12, math.min(1190, wheelX - 100) - span)
	local top = wheelY - 162 * scale
	local y = top - hit / 2 - 8
	local minY = druid and 104 or 190 -- Keep the optional selector clear of the top toolbar.
	local choiceOffset = -pitch
	if y < minY then
		local leftOfWheel = wheelX - 162 * scale - span - 8
		local rightOfWheel = wheelX + 75 * scale + 8
		if leftOfWheel >= 12 then left, y = math.min(left, leftOfWheel), minY
		elseif rightOfWheel + span <= 1190 then left, y = rightOfWheel, minY
		else
			choiceOffset = pitch
			local maxY = 664 - hit / 2 - (druid and 0 or pitch)
			y = math.min(maxY, wheelY + 73 * scale + hit / 2 + 8)
		end
	end
	local centerX, centerY = left + span / 2, y
	layoutCenterX, layoutCenterY, layoutSpan = centerX, centerY, span
	local saved = RealmDeckTouchLayout and RealmDeckTouchLayout.aux
	local custom = saved and saved[1] and saved[2] and saved[3]
	local mult = custom and saved[3] or 1
	local function at(x, yy)
		if custom then return saved[1] + (x - centerX) * mult, saved[2] + (yy - centerY) * mult end
		return x, yy
	end
	for i = 1, count do
		local x, py = at(left + hit / 2 + (i - 1) * pitch, y)
		place(row[i], x, py, width, height, mult)
	end
	if shaman then
		for i = 1, choiceCount do
			local col = math.mod(i - 1, 6)
			local line = math.floor((i - 1) / 6)
			local x, py = at(left + hit / 2 + col * pitch, y + pitch * (line + 1))
			place(choices[i], x, py, width, height, mult)
		end
	elseif not druid then
		for i = 1, 3 do
			local x, py = at(left + hit / 2 + (i - 1) * pitch, y + choiceOffset)
			place(choices[i], x, py, width, height, mult)
		end
	end
end

local function hideButtons(group)
	for _, button in ipairs(group) do button:Hide() end
end

controller:RegisterEvent("PLAYER_ENTERING_WORLD")
local events
if druid then
	events = { "UPDATE_SHAPESHIFT_FORMS", "PLAYER_AURAS_CHANGED", "SPELL_UPDATE_COOLDOWN", "SPELL_UPDATE_USABLE" }
elseif shaman then
	events = { "SPELLS_CHANGED", "SPELL_UPDATE_COOLDOWN", "SPELL_UPDATE_USABLE" }
else
	events = { "UNIT_PET", "PET_BAR_UPDATE", "PET_BAR_UPDATE_COOLDOWN", "UNIT_FLAGS" }
end
for _, name in ipairs(events) do controller:RegisterEvent(name) end
controller:SetScript("OnEvent", function()
	if event == "UNIT_PET" then
		if arg1 ~= "player" then return end
		open = false
	end
	dirty = true
end)

local elapsed, blocked, lastOpen, lastWidth, lastHeight, wheelX, wheelY, wheelPercent = 0, false
local function refresh()
	local editing = RealmDeckTouchEditing
	local hidden = bagsOpen() and not editing
	if hidden then
		if not blocked then hideButtons(row); hideButtons(choices) end
		blocked, open, dirty = true, false, true
		return
	end
	blocked = false
	if editing then open = false end
	local width, height = UIParent:GetWidth(), UIParent:GetHeight()
	if width <= 0 or height <= 0 then return end
	local oldCount = count
	if dirty then
		if druid then updateForms() elseif shaman then updateTotems() else updatePet() end
		dirty = false
	end
	if count ~= oldCount or open ~= lastOpen or width ~= lastWidth or height ~= lastHeight or wheelX ~= RealmDeckWheelX
		or wheelY ~= RealmDeckWheelY or wheelPercent ~= RealmDeckWheelPercent then
		layout(width, height)
		lastOpen, lastWidth, lastHeight = open, width, height
		wheelX, wheelY, wheelPercent = RealmDeckWheelX, RealmDeckWheelY, RealmDeckWheelPercent
	end
	for i, button in ipairs(row) do if i <= count then button:Show() else button:Hide() end end
	for i, button in ipairs(choices) do if count > 0 and open and (not shaman or i <= choiceCount) then button:Show() else button:Hide() end end
end
controller:SetScript("OnUpdate", function()
	elapsed = elapsed + (arg1 or 0)
	if elapsed < 0.10 then return end
	elapsed = 0
	if not pcall(refresh) then hideButtons(row); hideButtons(choices) end
end)
local function auxBounds()
	if count == 0 or not layoutCenterX then return end
	local saved = RealmDeckTouchLayout and RealmDeckTouchLayout.aux
	if saved and saved[1] and saved[2] and saved[3] then
		return saved[1], saved[2], layoutSpan * saved[3], hit * saved[3]
	end
	return layoutCenterX, layoutCenterY, layoutSpan, hit
end
local function auxPlace(x, y, scale)
	if not RealmDeckTouchLayout then RealmDeckTouchLayout = {} end
	RealmDeckTouchLayout.aux = { x, y, scale }
	lastWidth = nil
end
local function auxRestore()
	if RealmDeckTouchLayout then RealmDeckTouchLayout.aux = nil end
	lastWidth = nil
end
RealmDeckTouchComponents = RealmDeckTouchComponents or {}
RealmDeckTouchComponents.aux = { bounds = auxBounds, place = auxPlace, restore = auxRestore }
