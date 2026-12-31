-- Auxiliary controls for the Vanilla touch addon. The wheel owns its own layout.
if not (RealmDeckDecorate and RealmDeckResize and RealmDeckCooldown) then return end

local _, class = UnitClass("player")
local druid = class == "DRUID"
if not druid and class ~= "HUNTER" and class ~= "WARLOCK" then return end
if druid and not (GetNumShapeshiftForms and GetShapeshiftFormInfo and CastShapeshiftForm) then return end
if not druid and not (PetHasActionBar and GetPetActionInfo) then return end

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
	button:SetScript("OnClick", function() pcall(click, button, index) end)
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

local function bagsOpen()
	for i = 1, NUM_CONTAINER_FRAMES or 13 do
		local bag = getglobal("ContainerFrame" .. i)
		if bag and bag:IsVisible() then return true end
	end
	return false
end

local function place(button, x, y, width, height)
	local sx, sy = width / 1440, height / 664
	local size = math.min(sx, sy)
	button:SetWidth(hit * size)
	button:SetHeight(hit * size)
	button:ClearAllPoints()
	button:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x * sx, height - y * sy)
	button.visual:SetWidth(64 * size)
	button.visual:SetHeight(64 * size)
	RealmDeckResize(button.visual)
end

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
	for i = 1, count do place(row[i], left + hit / 2 + (i - 1) * pitch, y, width, height) end
	if not druid then
		for i = 1, 3 do place(choices[i], left + hit / 2 + (i - 1) * pitch, y + choiceOffset, width, height) end
	end
end

local function hideButtons(group)
	for _, button in ipairs(group) do button:Hide() end
end

controller:RegisterEvent("PLAYER_ENTERING_WORLD")
local events
if druid then
	events = { "UPDATE_SHAPESHIFT_FORMS", "PLAYER_AURAS_CHANGED", "SPELL_UPDATE_COOLDOWN", "SPELL_UPDATE_USABLE" }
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

local elapsed, blocked, lastWidth, lastHeight, wheelX, wheelY, wheelPercent = 0
local function refresh()
	local hidden = RealmDeckTouchEditing or bagsOpen()
	if hidden then
		if not blocked then hideButtons(row); hideButtons(choices) end
		blocked, open, dirty = true, false, true
		return
	end
	blocked = false
	local width, height = UIParent:GetWidth(), UIParent:GetHeight()
	if width <= 0 or height <= 0 then return end
	local oldCount = count
	if dirty then
		if druid then updateForms() else updatePet() end
		dirty = false
	end
	if count ~= oldCount or width ~= lastWidth or height ~= lastHeight or wheelX ~= RealmDeckWheelX
		or wheelY ~= RealmDeckWheelY or wheelPercent ~= RealmDeckWheelPercent then
		layout(width, height)
		lastWidth, lastHeight = width, height
		wheelX, wheelY, wheelPercent = RealmDeckWheelX, RealmDeckWheelY, RealmDeckWheelPercent
	end
	for i, button in ipairs(row) do if i <= count then button:Show() else button:Hide() end end
	for _, button in ipairs(choices) do if count > 0 and open then button:Show() else button:Hide() end end
end
controller:SetScript("OnUpdate", function()
	elapsed = elapsed + (arg1 or 0)
	if elapsed < 0.10 then return end
	elapsed = 0
	if not pcall(refresh) then hideButtons(row); hideButtons(choices) end
end)
