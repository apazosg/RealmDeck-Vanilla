-- RealmDeck auxiliary touch controls for shapeshift forms and pet commands.
local screenWidth, screenHeight = 1440, 664
local buttons, formButtons, stanceButtons = {}, {}, {}
local selectorOpen = false
local stances = {
	{ "PASSIVE", "PetPassiveMode", "Interface\\Icons\\Ability_Seal" },
	{ "DEFENSIVE", "PetDefensiveMode", "Interface\\Icons\\Ability_Defend" },
	{ "AGGRESSIVE", "PetAggressiveMode", "Interface\\Icons\\Ability_Rogue_Ambush" }
}
local controller = CreateFrame("Frame", nil, UIParent)

local function protectedCall(fn, ...)
	if type(fn) ~= "function" then return end
	if pcall then return pcall(fn, ...) end
	return fn(...)
end

local function anchor(button, x, y, size)
	local sx, sy = UIParent:GetWidth() / screenWidth, UIParent:GetHeight() / screenHeight
	button:SetWidth(size * sx)
	button:SetHeight(size * sy)
	button:ClearAllPoints()
	button:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x * sx, UIParent:GetHeight() - y * sy)
end

local function makeButton(name, icon, x, y, size, click)
	local button = CreateFrame("Button", name, UIParent)
	button:SetFrameStrata("MEDIUM")
	button:EnableMouse(true)
	button:RegisterForClicks("LeftButtonUp")
	anchor(button, x, y, size)
	if RealmDeckDecorate then
		RealmDeckDecorate(button)
		button.icon:SetTexture(icon)
	else
		local texture = button:CreateTexture(nil, "ARTWORK")
		texture:SetTexture(icon)
		texture:SetAllPoints(button)
		button.icon = texture
	end
	button:SetScript("OnClick", click)
	return button
end

local function setIcon(button, texture)
	if texture and button.icon then button.icon:SetTexture(texture) end
end

local function setEnabled(button, enabled)
	if button.icon and button.icon.SetVertexColor then
		if enabled then button.icon:SetVertexColor(1, 1, 1, 1) else button.icon:SetVertexColor(0.45, 0.45, 0.45, 1) end
	end
end

local function placeButtons()
	local wheelX, wheelY = RealmDeckWheelX or 1294, RealmDeckWheelY or 507
	local startX = math.max(120, wheelX - (table.getn(formButtons) + 4) * 88 - 100)
	local y = math.max(95, wheelY - 142)
	local i
	for i = 1, table.getn(formButtons) do anchor(formButtons[i], startX + (i - 1) * 88, y, 84) end
	local petX = startX + table.getn(formButtons) * 88 + 20
	for i = 1, 4 do anchor(buttons[i], petX + (i - 1) * 88, y, 84) end
	for i = 1, 3 do anchor(stanceButtons[i], petX + 88 + (i - 1) * 88, y + 88, 80) end
end

local function isBagOpen()
	local i
	for i = 1, NUM_CONTAINER_FRAMES or 13 do
		local frame = getglobal and getglobal("ContainerFrame" .. i)
		if frame and frame.IsVisible and frame:IsVisible() then return true end
	end
	return false
end

local function petAction(index)
	local name, subtext, texture, isToken, active, autoCastAllowed, autoCastEnabled
	if GetPetActionInfo then name, subtext, texture, isToken, active, autoCastAllowed, autoCastEnabled = GetPetActionInfo(index) end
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
		if RealmDeckCooldown then RealmDeckCooldown(button, start, duration, enabled) end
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
end

buttons[1] = makeButton("RealmDeckAuxPetAttack", "Interface\\Icons\\Ability_Hunter_Pet_Assist", 0, 0, 84, function() end)
buttons[2] = makeButton("RealmDeckAuxPetFollow", "Interface\\Icons\\Ability_Hunter_Pet_Come", 0, 0, 84, function() end)
buttons[3] = makeButton("RealmDeckAuxPetWait", "Interface\\Icons\\Ability_Hunter_Pet_Stay", 0, 0, 84, function() end)
buttons[4] = makeButton("RealmDeckAuxPetStance", "Interface\\Icons\\Ability_Druid_CatForm", 0, 0, 84, function() end)
local i
for i = 1, 3 do
	local index = i
	local stance = stances[index]
	stanceButtons[index] = makeButton("RealmDeckAuxPet" .. stance[1], stance[3], 0, 0, 80, function()
		local fn = _G[stance[2]]
		if type(fn) == "function" then protectedCall(fn) else castPet(findPetAction(stance[1])) end
		selectorOpen = false
		updatePet()
	end)
end

local function refresh()
	local hidden = RealmDeckTouchEditing or isBagOpen()
	local i
	if hidden then
		for i = 1, table.getn(formButtons) do formButtons[i]:Hide() end
		for i = 1, 4 do buttons[i]:Hide() end
		for i = 1, 3 do stanceButtons[i]:Hide() end
		return
	end
	updateForms()
	updatePet()
end

controller:RegisterEvent("PLAYER_ENTERING_WORLD")
controller:RegisterEvent("UPDATE_SHAPESHIFT_FORMS")
controller:RegisterEvent("PLAYER_AURAS_CHANGED")
controller:RegisterEvent("SPELL_UPDATE_COOLDOWN")
controller:RegisterEvent("SPELL_UPDATE_USABLE")
controller:RegisterEvent("UNIT_PET")
controller:RegisterEvent("PET_BAR_UPDATE")
controller:RegisterEvent("PET_BAR_UPDATE_COOLDOWN")
controller:RegisterEvent("UNIT_FLAGS")
controller:SetScript("OnEvent", function(self, event)
	if event == "UNIT_PET" or event == "UNIT_FLAGS" then
		if arg1 and arg1 ~= "player" then return end
	end
	refresh()
end)
controller:SetScript("OnUpdate", function(self, elapsed)
	local event, total = nil, (self.elapsed or 0) + (elapsed or 0)
	if total < 0.25 then self.elapsed = total; return end
	self.elapsed = 0
	refresh()
end)
placeButtons()
refresh()
