-- Auxiliary controls for the Vanilla touch addon. The wheel owns its own layout.
if not (RealmDeckDecorate and RealmDeckResize and RealmDeckCooldown) then return end

local _, class = UnitClass("player")
local druid, shaman = class == "DRUID", class == "SHAMAN"
local petClass = class == "HUNTER" or class == "WARLOCK"
if not druid and not shaman and not petClass then return end
if druid and not (GetNumShapeshiftForms and GetShapeshiftFormInfo and CastShapeshiftForm) then return end
if shaman and not (GetNumSpellTabs and GetSpellTabInfo and GetSpellName and CastSpell) then return end
if petClass and not (PetHasActionBar and GetPetActionInfo and CastPetAction) then return end

local controller = CreateFrame("Frame", nil, UIParent)
controller:SetFrameStrata("MEDIUM")
controller:EnableMouse(false)
local row, choices = {}, {}
local count, open, dirty, choiceCount = 0, false, true, 0
local hit, pitch = 84, 88
local petActions = {}
local totemChoices, totemResolved = { {}, {}, {}, {}, {} }, {}
local totemsByLeaf = {}
local pickedLeaf, dragGhost
local choiceHeaders = {}
local totemGroupCounts = { 0, 0, 0, 0, 0 }
local bagsOpen
local addonPath = RealmDeckForeverTouch and "RealmDeckTouch" or "RealmDeckVanilla"
local function on(value) return value and value ~= 0 end

local function makeButton(group, index, click, size, label)
	local button = CreateFrame("Button", nil, controller)
	button:Hide(); button:EnableMouse(true); button:RegisterForClicks("LeftButtonUp")
	local visual = CreateFrame("Frame", nil, button)
	visual:EnableMouse(false); visual:SetPoint("CENTER", button, "CENTER", 0, 0)
	visual:SetWidth(size); visual:SetHeight(size); RealmDeckDecorate(visual); button.visual = visual
	if label then
		local text = button:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
		text:SetPoint("BOTTOM", button, "BOTTOM", 0, 0); text:SetText(label)
	end
	button:SetScript("OnClick", function() if not RealmDeckTouchEditing then pcall(click, button, index) end end)
	group[index] = button
	return button
end

local function appearance(button, texture, active, usable)
	local visual = button.visual
	if button.texture ~= texture then button.texture = texture; visual.icon:SetTexture(texture) end
	if usable then visual.icon:SetVertexColor(1, 1, 1, 1) else visual.icon:SetVertexColor(0.45, 0.45, 0.45, 1) end
	if active then visual.ring:SetTexture(1, 0.78, 0.22) else visual.ring:SetTexture(0.54, 0.54, 0.54) end
end

local function updateForms()
	count = GetNumShapeshiftForms() or 0
	local i
	for i = 1, count do
		local texture, name, active, castable = GetShapeshiftFormInfo(i)
		local button = row[i] or makeButton(row, i, function(_, index)
			CastShapeshiftForm(index)
		end, 64)
		appearance(button, texture, on(active), on(castable))
		if GetShapeshiftFormCooldown then RealmDeckCooldown(button.visual, GetShapeshiftFormCooldown(i)) end
	end
end

local function updatePet()
	if not on(PetHasActionBar()) then count, open, petActions = 0, false, {}; return end
	count, petActions = 0, {}
	local slot
	for slot = 1, 10 do
		local name, subtext, texture, token, active, autoCastAllowed, autoCastEnabled = GetPetActionInfo(slot)
		if name then
			if on(token) and type(texture) == "string" then texture = getglobal(texture) end
			count = count + 1
			petActions[count] = { slot = slot, texture = texture, active = on(active) or on(autoCastEnabled) }
		end
	end
	local i
	for i = 1, count do
		local action = petActions[i]
		if action then
			local button = row[i] or makeButton(row, i, function(_, index) local value = petActions[index]; if value then CastPetAction(value.slot) end end, 50)
			button.hitSize, button.iconSize = 66, 50
			appearance(button, action.texture, action.active, true)
			if GetPetActionCooldown then RealmDeckCooldown(button.visual, GetPetActionCooldown(action.slot)) end
		end
	end
end

local function iconLeaf(texture)
	if not texture then return nil end
	local start = 1
	local found
	while true do
		found = string.find(texture, "\\", start, true)
		if not found then return string.sub(texture, start) end
		start = found + 1
	end
end

local function rankNumber(rank)
	if not rank then return 0 end
	local _, _, digits = string.find(rank, "(%d+)")
	return tonumber(digits) or 0
end

local totemSlotsByTexture = {
	Spell_Fire_SealOfFire = 1, Spell_Nature_GuardianWard = 1, Spell_FrostResistanceTotem_01 = 1,
	Spell_Fire_SelfDestruct = 1, Spell_Fire_SearingTotem = 1,
	Spell_Nature_StrengthOfEarthTotem02 = 2, Spell_Nature_StoneClawTotem = 2, Spell_Nature_StoneSkinTotem = 2,
	Spell_Nature_EarthBindTotem = 2, Spell_Nature_TremorTotem = 2,
	Spell_Nature_DiseaseCleansingTotem = 3, Spell_FireResistanceTotem_01 = 3, INV_Spear_04 = 3,
	Spell_Nature_ManaRegenTotem = 3, Spell_Frost_SummonWaterElemental = 3, Spell_Nature_PoisonCleansingTotem = 3,
	Spell_Nature_InvisibilityTotem = 4, Spell_Nature_GroundingTotem = 4, Spell_Nature_NatureResistanceTotem = 4,
	Spell_Nature_Brilliance = 4, Spell_Nature_Windfury = 4, Spell_Nature_EarthBind = 4,
}

local totemGroupByLeaf = {}
do local key, slot for key, slot in pairs(totemSlotsByTexture) do totemGroupByLeaf[string.lower(key)] = slot end end
local function totemGroupByName(name)
	local n = string.lower(name or "")
	if string.find(n, "searing", 1, true) or string.find(n, "magma", 1, true) or string.find(n, "fire nova", 1, true)
		or string.find(n, "flametongue", 1, true) or string.find(n, "frost resistance", 1, true)
		or string.find(n, "llamas", 1, true) or string.find(n, "lengua de fuego", 1, true) or string.find(n, "resistencia a la escarcha", 1, true) then return 1 end
	if string.find(n, "grounding", 1, true) or string.find(n, "toma de tierra", 1, true) or string.find(n, "grace of air", 1, true)
		or string.find(n, "windfury", 1, true) or string.find(n, "windwall", 1, true) or string.find(n, "nature resistance", 1, true)
		or string.find(n, "tranquil air", 1, true) or string.find(n, "gracia del aire", 1, true) or string.find(n, "ira de viento", 1, true)
		or string.find(n, "resistencia a la naturaleza", 1, true) then return 4 end
	if string.find(n, "healing stream", 1, true) or string.find(n, "mana spring", 1, true) or string.find(n, "mana tide", 1, true)
		or string.find(n, "poison cleansing", 1, true) or string.find(n, "disease cleansing", 1, true) or string.find(n, "fire resistance", 1, true)
		or string.find(n, "sanaci", 1, true) or string.find(n, "manantial", 1, true) or string.find(n, "marea", 1, true)
		or string.find(n, "limpieza", 1, true) or string.find(n, "resistencia al fuego", 1, true) then return 3 end
	if string.find(n, "earthbind", 1, true) or string.find(n, "stoneclaw", 1, true) or string.find(n, "stoneskin", 1, true)
		or string.find(n, "strength of earth", 1, true) or string.find(n, "tremor", 1, true)
		or string.find(n, "tierra", 1, true) or string.find(n, "piedra", 1, true) then return 2 end
	return nil
end

local function scanTotems()
	totemChoices = { {}, {}, {}, {}, {} }
	totemsByLeaf = {}
	local tab
	for tab = 1, GetNumSpellTabs() or 0 do
		local _, _, offset, total = GetSpellTabInfo(tab)
		if offset and total then
			local index
			for index = offset + 1, offset + total do
				local name, rank = GetSpellName(index, BOOKTYPE_SPELL)
				local icon = GetSpellTexture and GetSpellTexture(index, BOOKTYPE_SPELL)
				if name and icon then
					local lower = string.lower(name)
					local leaf = string.lower(iconLeaf(icon))
					local hasTotem = string.find(lower, "totem", 1, true) or string.find(lower, "tótem", 1, true)
					-- Only real totem spells belong here: weapon imbues share names/icons with totems.
					local group = hasTotem and (totemGroupByName(name) or totemGroupByLeaf[leaf] or 5) or nil
					if group then
						local list = totemChoices[group]
						local entry = totemsByLeaf[leaf]
						local value = rankNumber(rank)
						if entry then
							if value > entry.rank then entry.rank, entry.index, entry.name = value, index, name end
						else
							entry = { leaf = leaf, icon = icon, name = name, index = index, rank = value, group = group }
							totemsByLeaf[leaf] = entry
							list[table.getn(list) + 1] = entry
						end
					end
				end
			end
		end
	end
	local saved = RealmDeckTouchLayout and RealmDeckTouchLayout.totems
	local slot
	for slot = 1, 6 do
		local texture = saved and saved[slot]
		local leaf = iconLeaf(texture)
		totemResolved[slot] = nil
		if leaf then totemResolved[slot] = totemsByLeaf[string.lower(leaf)] end
	end
end

local elementNames = { enUS = { "FIRE", "EARTH", "WATER", "AIR", "OTHER" }, esES = { "FUEGO", "TIERRA", "AGUA", "AIRE", "OTROS" }, esMX = { "FUEGO", "TIERRA", "AGUA", "AIRE", "OTROS" } }
local function groupName(i)
	local locale = GetLocale and GetLocale() or "enUS"
	local labels = elementNames[locale] or elementNames.enUS
	return labels[i]
end

local function saveTotem(slot, entry)
	if not RealmDeckTouchLayout then RealmDeckTouchLayout = {} end
	if not RealmDeckTouchLayout.totems then RealmDeckTouchLayout.totems = {} end
	RealmDeckTouchLayout.totems[slot] = entry and entry.icon or nil
	totemResolved[slot] = entry
	dirty = true
end

local function assignPickedTotem(slot)
	local entry = pickedLeaf and totemsByLeaf[pickedLeaf]
	pickedLeaf, dirty = nil, true
	if entry then saveTotem(slot, entry) end
end

local function castTotem(slot)
	local entry = totemResolved[slot]
	if entry and CastSpell then CastSpell(entry.index, BOOKTYPE_SPELL) end
end

local function closeTotems()
	open, pickedLeaf, dirty = false, nil, true
	if dragGhost then dragGhost:Hide() end
	for _, header in pairs(choiceHeaders) do header:Hide() end
end

local function updateTotems()
	count = 6
	local i
	for i = 1, 6 do
		local entry = totemResolved[i]
		local saved = RealmDeckTouchLayout and RealmDeckTouchLayout.totems
		local button = row[i] or makeButton(row, i, function(_, index)
			if RealmDeckTouchEditing then return end
			if open and pickedLeaf then assignPickedTotem(index)
			elseif (RealmDeckTouchLayout and RealmDeckTouchLayout.totems and RealmDeckTouchLayout.totems[index]) then if open then saveTotem(index, nil) else castTotem(index) end end
		end, 64)
		local texture = saved and saved[i] or (entry and entry.icon)
		if not texture then texture = "Interface\\Buttons\\UI-Quickslot2" end
		appearance(button, texture, false, entry ~= nil)
		if entry and GetSpellCooldown then RealmDeckCooldown(button.visual, GetSpellCooldown(entry.index, BOOKTYPE_SPELL)) else RealmDeckCooldown(button.visual, 0, 0, 0) end
	end
	local emblem = row[7] or makeButton(row, 7, function()
		if open then closeTotems() else open, dirty = true, true end
	end, 72)
	appearance(emblem, "Interface\\AddOns\\" .. addonPath .. "\\AuxTotemEmblem", true, true)
	local list = {}
	totemGroupCounts = { 0, 0, 0, 0, 0 }
	local group, j
	for group = 1, 5 do
		if table.getn(totemChoices[group]) > 0 then
			totemGroupCounts[group] = table.getn(totemChoices[group])
			for j = 1, table.getn(totemChoices[group]) do list[table.getn(list) + 1] = totemChoices[group][j] end
		end
	end
	choiceCount = table.getn(list)
	for i = 1, choiceCount do
		local item = list[i]
		local button = choices[i] or makeButton(choices, i, function(self, index)
			local picked = choices[index].totemEntry
			if picked then pickedLeaf = picked.leaf; open = true; dirty = true end
		end, 46)
		button.hitSize, button.iconSize = 42, 36
		button.totemEntry = item
		appearance(button, item.icon, pickedLeaf == item.leaf, true)
		button:RegisterForDrag("LeftButton")
		button:SetScript("OnDragStart", function()
			local source = this
			local picked = source and source.totemEntry
			if not picked or not open or RealmDeckTouchEditing or bagsOpen() then return end
			pickedLeaf = picked.leaf
			open = true
			if not dragGhost then
				dragGhost = CreateFrame("Frame", nil, UIParent)
				dragGhost:SetFrameStrata("DIALOG"); dragGhost:EnableMouse(false)
				dragGhost:SetWidth(64); dragGhost:SetHeight(64)
				local visual = CreateFrame("Frame", nil, dragGhost)
				visual:SetPoint("CENTER", dragGhost, "CENTER", 0, 0)
				visual:SetWidth(64); visual:SetHeight(64)
				RealmDeckDecorate(visual); dragGhost.visual = visual
			end
			dragGhost.visual.icon:SetTexture(picked.icon); dragGhost:Show()
		end)
		button:SetScript("OnDragStop", function()
			if not dragGhost or not dragGhost:IsShown() then return end
			dragGhost:Hide()
			if not open or RealmDeckTouchEditing or bagsOpen() then pickedLeaf, dirty = nil, true; return end
			local x, y = GetCursorPosition(); local scale = UIParent:GetEffectiveScale()
			x, y = x / scale, y / scale
			local slot
			for slot = 1, 6 do
				local target = row[slot]
				local bx, by = target:GetCenter()
				if target:IsShown() and bx and math.abs(x - bx) <= target:GetWidth() / 2 and math.abs(y - by) <= target:GetHeight() / 2 then assignPickedTotem(slot); return end
			end
			pickedLeaf, dirty = nil, true
		end)
	end
	for i = choiceCount + 1, table.getn(choices) do choices[i]:Hide() end
end

bagsOpen = function()
	local i
	for i = 1, NUM_CONTAINER_FRAMES or 13 do local bag = getglobal("ContainerFrame" .. i); if bag and bag:IsVisible() then return true end end
	return false
end

local layoutCenterX, layoutCenterY, layoutSpan
local layoutDirty = true
local function place(button, x, y, width, height, size)
	local sx, sy = width / 1440, height / 664
	button:SetWidth((button.hitSize or hit) * size * math.min(sx, sy)); button:SetHeight((button.hitSize or hit) * size * math.min(sx, sy))
	button:ClearAllPoints(); button:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x * sx, height - y * sy)
	if button.visual then
		button.visual:SetWidth((button.iconSize or 64) * size * math.min(sx, sy)); button.visual:SetHeight((button.iconSize or 64) * size * math.min(sx, sy)); RealmDeckResize(button.visual)
	end
end

local function ringRadius(n, diameter)
	local minimum = 36 + diameter / 2 + 6
	if n <= 1 then return minimum end
	return math.max(minimum, (diameter + 5) / (2 * math.sin(math.pi / n)))
end

local function auxCenter(saved, scale)
	local x, y = layoutCenterX, layoutCenterY
	if saved and saved[1] and saved[2] then x, y = saved[1], saved[2] end
	if druid then return x, y end
	local edge = layoutSpan * scale / 2
	return math.max(edge, math.min(1440 - edge, x)), math.max(edge, math.min(664 - edge, y))
end

local function layout(width, height)
	if count == 0 and not RealmDeckTouchEditing then return end
	local sx, sy = width / 1440, height / 664
	local wheelX, wheelY = RealmDeckWheelX or 1294, RealmDeckWheelY or 507
	local wheelScale = 1.86 * (RealmDeckWheelPercent or 100) / 100
	local saved = RealmDeckTouchLayout and RealmDeckTouchLayout.aux
	local scale = saved and saved[3] or 1
	local radius, boundsRadius
	if not druid then
		radius = ringRadius(count, shaman and 64 or 50)
		boundsRadius = radius + (petClass and 33 or hit / 2)
		layoutSpan = boundsRadius * 2
		local margin = boundsRadius * scale + 12
		layoutCenterX = wheelX - 162 * wheelScale - margin
		if layoutCenterX < margin then layoutCenterX = wheelX + 75 * wheelScale + margin end
		layoutCenterY = math.max(margin, math.min(664 - margin, wheelY - 70))
	else
		local span = (count - 1) * pitch + hit
		local left = math.max(12, math.min(1190, wheelX - 100) - span)
		local top = wheelY - 162 * wheelScale
		local y = top - hit / 2 - 8
		local minY = 104
		if y < minY then
			local leftOfWheel = wheelX - 162 * wheelScale - span - 8
			local rightOfWheel = wheelX + 75 * wheelScale + 8
			if leftOfWheel >= 12 then left, y = math.min(left, leftOfWheel), minY
			elseif rightOfWheel + span <= 1190 then left, y = rightOfWheel, minY
			else
				local maxY = 664 - hit / 2
				y = math.min(maxY, wheelY + 73 * wheelScale + hit / 2 + 8)
			end
		end
		layoutCenterX, layoutCenterY = left + span / 2, y
		layoutSpan = span
	end
	local centerX, centerY = auxCenter(saved, scale)
	local function at(x, y)
		return centerX + x * scale, centerY + y * scale
	end
	local i
	if druid then
		local span = (count - 1) * pitch
		for i = 1, count do local x, y = at(-span / 2 + (i - 1) * pitch, 0); place(row[i], x, y, width, height, scale) end
	elseif shaman then
		for i = 1, 6 do
			local angle = (i - 1) * math.pi / 3 - math.pi / 2
			local x, y = at(math.cos(angle) * radius, math.sin(angle) * radius); place(row[i], x, y, width, height, scale)
		end
		row[7].iconSize = 72; local x, y = centerX, centerY; place(row[7], x, y, width, height, scale)
		if open then
			local maxItems = 1
			for i = 1, 5 do if totemGroupCounts[i] > maxItems then maxItems = totemGroupCounts[i] end end
			local groupsVisible = 0
			for i = 1, 5 do if totemGroupCounts[i] > 0 then groupsVisible = groupsVisible + 1 end end
			local itemPitch, rowHeight, labelWidth = 54, 54, 62
			local panelWidth = labelWidth + maxItems * itemPitch + 6
			local panelHeight = groupsVisible * rowHeight + 8
			local extent = boundsRadius * scale + 10
			local leftEdge, rightEdge, topEdge, bottomEdge = 8, 1432, 8, 656
			local panelLeft = x - extent - panelWidth
			if panelLeft < leftEdge then
				panelLeft = x + extent
				if panelLeft + panelWidth > rightEdge then panelLeft = math.max(leftEdge, math.min(rightEdge - panelWidth, x - panelWidth / 2)) end
			end
			local panelTop = math.max(topEdge, math.min(bottomEdge - panelHeight, y - panelHeight / 2))
			local rowY = panelTop + 4 + rowHeight / 2
			local group, index = 0, 0
			for group = 1, 5 do
				if totemGroupCounts[group] > 0 then
					local header = choiceHeaders[group]
					if not header then header = controller:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall"); choiceHeaders[group] = header end
					header:SetText(groupName(group)); header:ClearAllPoints()
					header:SetPoint("RIGHT", UIParent, "BOTTOMLEFT", (panelLeft + labelWidth - 8) * sx, height - rowY * sy)
					header:SetJustifyH("RIGHT")
					header:Show()
					local j
					for j = 1, totemGroupCounts[group] do
						index = index + 1
						local button = choices[index]
						button.hitSize = 50
						button.iconSize = 44
						place(button, panelLeft + labelWidth + (j - 0.5) * itemPitch, rowY, width, height, 1)
					end
					rowY = rowY + rowHeight
				elseif choiceHeaders[group] then choiceHeaders[group]:Hide() end
			end
		else
			local group
			for group = 1, 5 do if choiceHeaders[group] then choiceHeaders[group]:Hide() end end
		end
	else
		local portrait = row[0]
		place(portrait, centerX, centerY, width, height, scale)
		-- The pet portrait is a real portrait texture, independent of the decorated icon.
		for i = 1, count do
			if row[i] then
				local angle = (i - 1) * math.pi * 2 / math.max(count, 1) - math.pi / 2
				local px, py = at(math.cos(angle) * radius, math.sin(angle) * radius); place(row[i], px, py, width, height, scale)
			end
		end
	end
end

if petClass then
	local portrait = CreateFrame("Button", nil, controller)
	portrait:Hide(); portrait:EnableMouse(false); portrait:SetWidth(72); portrait:SetHeight(72); portrait.hitSize = 72
	portrait.portrait = portrait:CreateTexture(nil, "ARTWORK"); portrait.portrait:SetAllPoints(portrait); row[0] = portrait
end

local function updatePortrait()
	if petClass and row[0] then SetPortraitTexture(row[0].portrait, "pet") end
end

local function auxBounds()
	if count == 0 or not layoutCenterX then return nil end
	local saved = RealmDeckTouchLayout and RealmDeckTouchLayout.aux
	local scale = saved and saved[3] or 1
	local x, y = auxCenter(saved, scale)
	if druid then return x, y, layoutSpan * scale, hit * scale end
	return x, y, layoutSpan * scale, layoutSpan * scale
end
local function auxPlace(x, y, scale)
	if not RealmDeckTouchLayout then RealmDeckTouchLayout = {} end
	RealmDeckTouchLayout.aux = { x, y, scale }; dirty = true; layoutDirty = true
end
local function auxRestore()
	if RealmDeckTouchLayout then RealmDeckTouchLayout.aux = nil end
	dirty = true; layoutDirty = true
end
RealmDeckTouchComponents = RealmDeckTouchComponents or {}
RealmDeckTouchComponents.aux = { bounds = auxBounds, place = auxPlace, restore = auxRestore }

controller:RegisterEvent("PLAYER_ENTERING_WORLD")
local events
if druid then events = { "UPDATE_SHAPESHIFT_FORMS", "PLAYER_AURAS_CHANGED", "SPELL_UPDATE_COOLDOWN", "SPELL_UPDATE_USABLE" }
elseif shaman then events = { "SPELLS_CHANGED", "SPELL_UPDATE_COOLDOWN", "SPELL_UPDATE_USABLE" }
else events = { "UNIT_PET", "UNIT_PORTRAIT_UPDATE", "PET_BAR_UPDATE", "PET_BAR_UPDATE_COOLDOWN", "UNIT_FLAGS" } end
local i
for i = 1, table.getn(events) do controller:RegisterEvent(events[i]) end
controller:SetScript("OnEvent", function(self, eventName, eventArg1)
	eventName = eventName or event; eventArg1 = eventArg1 or arg1
	if (eventName == "UNIT_PET" or eventName == "UNIT_PORTRAIT_UPDATE" or eventName == "UNIT_FLAGS") and eventArg1 ~= "player" and eventArg1 ~= "pet" then return end
	if eventName == "PLAYER_ENTERING_WORLD" or eventName == "UNIT_PET" or eventName == "UNIT_PORTRAIT_UPDATE" then updatePortrait() end
	if shaman and (eventName == "PLAYER_ENTERING_WORLD" or eventName == "SPELLS_CHANGED") then scanTotems() end
	if eventName == "UNIT_PET" then open = false end
	dirty = true; layoutDirty = true
end)

local elapsed, lastWidth, lastHeight, lastWheelX, lastWheelY, lastWheelPercent = 0
local lastEditing
controller:SetScript("OnUpdate", function(self, delta)
	if dragGhost and dragGhost:IsShown() then
		local x, y = GetCursorPosition(); local scale = UIParent:GetEffectiveScale()
		dragGhost:ClearAllPoints(); dragGhost:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x / scale, y / scale)
	end
	elapsed = elapsed + (delta or arg1 or 0)
	if elapsed < 0.10 then return end
	elapsed = 0
	local editing = RealmDeckTouchEditing
	if editing ~= lastEditing then lastEditing = editing; layoutDirty = true end
	if bagsOpen() and not editing then
		if shaman and open then closeTotems() end
		if row[0] then row[0]:Hide() end
		local rowLimit = petClass and 10 or shaman and 7 or table.getn(row)
		for i = 1, rowLimit do if row[i] then row[i]:Hide() end end
		for i = 1, table.getn(choices) do choices[i]:Hide() end
		return
	end
	if shaman and editing and open then closeTotems() end
	local width, height = UIParent:GetWidth(), UIParent:GetHeight()
	if width <= 0 or height <= 0 then return end
	if dirty then
		if druid then updateForms() elseif shaman then updateTotems() else updatePet() end
		dirty = false; layoutDirty = true
	end
	if width ~= lastWidth or height ~= lastHeight or lastWheelX ~= RealmDeckWheelX or lastWheelY ~= RealmDeckWheelY or lastWheelPercent ~= RealmDeckWheelPercent then
		lastWidth, lastHeight, lastWheelX, lastWheelY, lastWheelPercent = width, height, RealmDeckWheelX, RealmDeckWheelY, RealmDeckWheelPercent
		layoutDirty = true
	end
	if layoutDirty then layout(width, height); layoutDirty = false end
	local i
	local rowLimit = petClass and 10 or shaman and 7 or table.getn(row)
	for i = 1, rowLimit do
		local button = row[i]
		if button then
			local show = i <= count
			if petClass then show = petActions[i] ~= nil end
			if shaman and i <= 6 then show = open or (RealmDeckTouchLayout and RealmDeckTouchLayout.totems and RealmDeckTouchLayout.totems[i] ~= nil) end
			if shaman and i == 7 then show = true end
			if show then button:Show() else button:Hide() end
		end
	end
	if petClass and row[0] then
		if count > 0 then row[0]:Show() else row[0]:Hide() end
	end
	for i = 1, table.getn(choices) do choices[i]:SetAlpha(1); if shaman and open and i <= choiceCount then choices[i]:Show() else choices[i]:Hide() end end
end)
