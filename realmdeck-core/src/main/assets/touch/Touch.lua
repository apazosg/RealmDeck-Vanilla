-- RealmDeck Vanilla touch controls: a 1·5·7 action wheel and grouped shortcuts.
local forever = RealmDeckForeverTouch == true
if not forever then RealmDeckForeverTouch = nil end
local function colorTexture(texture, r, g, b, a)
	if texture.SetColorTexture then texture:SetColorTexture(r, g, b, a) else texture:SetTexture(r, g, b, a) end
end
local function arraySize(items)
	local size = 0
	while items[size + 1] do size = size + 1 end
	return size
end
local screenWidth, screenHeight = 1440, 664
local wheelX, wheelY, wheelScale = 1294, 507, 1.86
local baseWheelX, baseWheelY, baseWheelScale = wheelX, wheelY, wheelScale
local wheelPage, actionButtons, pendingWheelPage = 1, {}, nil
local pageBars = { [2] = 6, [3] = 5, [4] = 3 }
RealmDeckTouchEditing = RealmDeckTouchEditing or false
RealmDeckTouchLayout = RealmDeckTouchLayout or {}
local editing, dragging = RealmDeckTouchEditing, false
local activeDragButton
local wheelDragStartX, wheelDragStartY, wheelDragX, wheelDragY
local innerAngles, outerAngles, attack, enemy, friend, pageAngles
local enterEditing
local selectForEdit, deviceFrames, settings
local selectedKind, dragKind, dragStartControlX, dragStartControlY
local editZones, componentState, originalComponentState
local baseControls = {
	stick = { 152, 526, 178 },
	jump = { 1209, 594, 88 },
	settings = { 1406, 180, 62 }
}
-- Older builds persisted even untouched defaults on entering the world.
local function upgradeLayout(layout)
	if layout.version then return end
	local previous = {
		stick = { 230.4, 517.92, 179.28 }, jump = { 1238.4, 517.92, 106.24 },
		settings = { 1388, 610, 62 }, wheel = { 1320, 414, 100 }
	}
	for kind, old in pairs(previous) do
		local saved = layout[kind]
		if saved and saved[1] == old[1] and saved[2] == old[2] and saved[3] == old[3] then
			layout[kind] = nil
		elseif kind == "wheel" and saved and saved[3] then
			saved[3] = math.floor(saved[3] * 1.55 / baseWheelScale + 0.5)
		end
	end
	layout.version = 2
end
local baseComponents = {
	chat = { screenWidth / 2, screenHeight - 64, 1 },
	minimap = { screenWidth - 80, 80, 1 }
}
local controlState = {}
componentState, originalComponentState, editZones = {}, {}, {}
local function componentFrame(kind)
	if kind == "quests" then return QuestieOctoTrackerFrame end
	if kind == "castbar" then return CastingBarFrame end
	if kind == "chat" then return ChatFrame1 end
	return MinimapCluster
end
local function externalComponent(kind)
	return RealmDeckTouchComponents and RealmDeckTouchComponents[kind]
end
local function componentBoundsForFrame(frame)
	if not frame then return end
	local scale = frame:GetEffectiveScale() / UIParent:GetEffectiveScale()
	local left, right, top, bottom = frame:GetLeft(), frame:GetRight(), frame:GetTop(), frame:GetBottom()
	if left and right and top and bottom then
		left, right, top, bottom = left * scale, right * scale, top * scale, bottom * scale
		return (left + right) / 2 / UIParent:GetWidth() * screenWidth,
			(UIParent:GetHeight() - (top + bottom) / 2) / UIParent:GetHeight() * screenHeight,
			(right - left) / UIParent:GetWidth() * screenWidth,
			(top - bottom) / UIParent:GetHeight() * screenHeight
	end
end
local function captureComponent(kind, frame)
	if not frame then return end
	if not originalComponentState[kind] then
		local points, index = {}, 1
		for index = 1, frame:GetNumPoints() do
			local point, relativeTo, relativePoint, x, y = frame:GetPoint(index)
			points[index] = { point, relativeTo, relativePoint, x, y }
		end
		originalComponentState[kind] = { points = points, scale = frame:GetScale() }
	end
	local x, y = componentBoundsForFrame(frame)
	if x and y then componentState[kind] = { x, y, 1 } end
end
captureComponent("chat", ChatFrame1)
captureComponent("minimap", MinimapCluster)
local function publishControl(kind)
	local state = controlState[kind]
	local published = { state[1], state[2], state[3] }
	if kind == "stick" then RealmDeckStick = published
	elseif kind == "jump" then RealmDeckJump = published
	else RealmDeckSettings = published end
end
local function updateOuterVisibility()
	local index
	local target = UnitExists("target")
	for index = 6, 12 do
		local button = actionButtons[index]
		if target or editing or dragging then button:Show()
		else button:Hide() end
	end
end

local function anchor(button, x, y, size)
	local sx, sy = UIParent:GetWidth() / screenWidth, UIParent:GetHeight() / screenHeight
	local diameter = size * sx
	button:SetWidth(diameter)
	button:SetHeight(diameter)
	button:ClearAllPoints()
	button:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x * sx, UIParent:GetHeight() - y * sy)
	button.touchX, button.touchY, button.touchSize = x, y, size
end

local function decorate(button, size)
	RealmDeckDecorate(button)
	button.touchDecorated = true
end

local function setRingAlpha(button, alpha)
	button.baseRingAlpha = alpha
	button.ring:SetAlpha(alpha)
end

local function makeButton(name, x, y, size, icon, click, isWheel, secureMacro)
	local button = CreateFrame("Button", name, UIParent, (forever and secureMacro) and "SecureActionButtonTemplate" or nil)
	button:SetFrameStrata("MEDIUM")
	button:EnableMouse(true)
	button:RegisterForClicks("LeftButtonUp", "RightButtonUp")
	if isWheel then button:RegisterForDrag("LeftButton") end
	anchor(button, x, y, size)
	decorate(button, size)
	button.icon:SetTexture(icon)
	setRingAlpha(button, 0.65)
	if forever and secureMacro then
		button:SetAttribute("type", "macro")
		button:SetAttribute("macrotext", secureMacro)
		button:SetAttribute("useOnKeyDown", false)
	else
		button:SetScript("OnClick", function() if not editing and click then click() end end)
	end
	button:SetScript("OnMouseDown", function(self)
		button.ring:SetAlpha(1)
		if editing and isWheel and selectForEdit then selectForEdit("wheel") end
	end)
	button:SetScript("OnMouseUp", function() button.ring:SetAlpha(button.baseRingAlpha or 0.65) end)
	if isWheel then button:SetScript("OnDragStart", function()
		if not editing then return end
		if selectForEdit then selectForEdit("wheel") end
		local cx, cy = GetCursorPosition()
		local scale = UIParent:GetEffectiveScale()
		wheelDragStartX, wheelDragStartY = cx / scale * screenWidth / UIParent:GetWidth(), (UIParent:GetHeight() - cy / scale) * screenHeight / UIParent:GetHeight()
		wheelDragX, wheelDragY = wheelX, wheelY
		activeDragButton = button
		dragKind = "wheel"
	end) end
	if isWheel then button:SetScript("OnDragStop", function() activeDragButton = nil; dragKind = nil end) end
	button:Show()
	return button
end

local function actionPage()
	if GetActionBarPage then return GetActionBarPage() end
	return CURRENT_ACTIONBAR_PAGE or 1
end

local function actionSlot(index)
	local bar = pageBars[wheelPage]
	if bar then return (bar - 1) * 12 + index end
	local bonus = GetBonusBarOffset and GetBonusBarOffset() or 0
	if bonus and bonus > 0 then return (5 + bonus) * 12 + index end
	return (actionPage() - 1) * 12 + index
end

local function place(button, x, y, size)
	local resized = size ~= button.touchSize
	anchor(button, x, y, size)
	if resized then RealmDeckResize(button) end
end

local function saveWheelLayout()
	RealmDeckTouchLayout.wheel = { wheelX, wheelY, math.floor(wheelScale / baseWheelScale * 100 + 0.5) }
	RealmDeckWheelX, RealmDeckWheelY, RealmDeckWheelPercent = wheelX, wheelY, RealmDeckTouchLayout.wheel[3]
end

local function layoutWheel()
	local index, angle
	for index, angle in ipairs(innerAngles) do
		place(actionButtons[index], wheelX + 86 * wheelScale * math.cos(math.rad(angle)), wheelY - 86 * wheelScale * math.sin(math.rad(angle)), 40 * wheelScale)
	end
	for index, angle in ipairs(outerAngles) do
		place(actionButtons[index + 5], wheelX + 142 * wheelScale * math.cos(math.rad(angle)), wheelY - 142 * wheelScale * math.sin(math.rad(angle)), 40 * wheelScale)
	end
	place(attack, wheelX, wheelY, 64 * wheelScale)
	for index, angle in ipairs(pageAngles) do
		place(actionButtons[index].pageDot, wheelX + 45 * wheelScale * math.cos(math.rad(angle)), wheelY - 45 * wheelScale * math.sin(math.rad(angle)), 18 * wheelScale)
	end
	place(enemy, wheelX + 54 * wheelScale, wheelY - 52 * wheelScale, 42 * wheelScale)
	place(friend, wheelX + 54 * wheelScale, wheelY + 52 * wheelScale, 42 * wheelScale)
	local crossIndex, crossBar
	for crossIndex, crossBar in ipairs(friend.crossBars or {}) do
		crossBar:SetWidth(friend:GetWidth() * crossBar.touchWidth)
		crossBar:SetHeight(friend:GetHeight() * crossBar.touchHeight)
	end
end

local function applyWheel(x, y, percent)
	local toolbarBottom = 58
	local leftExtent, rightExtent, topExtent, bottomExtent = 162, 75, 162, 73
	local maxScale = (screenHeight - toolbarBottom) / (topExtent + bottomExtent)
	local maxPercent = math.floor(maxScale / baseWheelScale * 100)
	percent = math.max(50, math.min(maxPercent, percent))
	wheelScale = baseWheelScale * percent / 100
	wheelX = math.max(leftExtent * wheelScale, math.min(screenWidth - rightExtent * wheelScale, x))
	wheelY = math.max(toolbarBottom + topExtent * wheelScale, math.min(screenHeight - bottomExtent * wheelScale, y))
	layoutWheel()
	saveWheelLayout()
	if selectedKind == "wheel" and selectForEdit then selectForEdit("wheel") end
end

local function updateAction(button)
	local slot = button.actionSlot
	local texture, start, duration, enabled, count
	if slot then
		texture = GetActionTexture and GetActionTexture(slot)
		if GetActionCooldown then start, duration, enabled = GetActionCooldown(slot) end
		count = GetActionCount and GetActionCount(slot) or 0
	end
	if texture ~= button.lastTexture then
		button.icon:SetTexture(texture)
		if texture then button.icon:SetTexCoord(0.08, 0.92, 0.08, 0.92) end
		button.lastTexture = texture
	end
	setRingAlpha(button, texture and 0.85 or 0.34)
	button.number:SetText(count and count > 1 and count or "")
	if start and start > 0 and duration and duration > 0 then
		RealmDeckCooldown(button, start, duration, enabled)
	else
		RealmDeckCooldown(button, 0, 0, 0)
	end
	if texture and IsUsableAction then
		local usable, noMana = IsUsableAction(slot)
		if usable then button.icon:SetVertexColor(1, 1, 1)
		elseif noMana then button.icon:SetVertexColor(0.5, 0.5, 1)
		else button.icon:SetVertexColor(0.4, 0.4, 0.4) end
	end
end

local function updateWheel()
	local index
	local inCombat = forever and InCombatLockdown and InCombatLockdown()
	for index = 1, 12 do
		local button = actionButtons[index]
		if inCombat then
			button.actionSlot = button:GetAttribute("action")
		else
			button.actionSlot = actionSlot(index)
			if forever then button:SetAttribute("action", button.actionSlot) end
		end
		updateAction(button)
	end
	for index = 1, 4 do
		local dot = actionButtons[index].pageDot
		if dot then
			local active = index == wheelPage
			dot.well:SetAlpha(active and 1 or 0.45)
			setRingAlpha(dot, active and 1 or 0.3)
		end
	end
end

-- The native cursor is hidden in touch mode. Keep the dragged icon above the finger.
local preview = CreateFrame("Frame", nil, UIParent)
preview:Hide()
preview:SetFrameStrata("TOOLTIP")
preview:EnableMouse(false)
local previewIcon = preview:CreateTexture(nil, "ARTWORK")
previewIcon:SetAllPoints(preview)
local function followFinger()
	local x, y = GetCursorPosition()
	local scale = UIParent:GetEffectiveScale()
	local r = preview:GetWidth() / 2
	x = math.max(r, math.min(UIParent:GetWidth() - r, x / scale))
	y = y / scale
	if y + 3 * r > UIParent:GetHeight() then y = y - 2 * r else y = y + 2 * r end
	preview:ClearAllPoints()
	preview:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x, y)
end
preview:SetScript("OnUpdate", followFinger)
local function showDrag(texture)
	dragging = true
	updateOuterVisibility()
	if not texture then return end
	local size = 64 * UIParent:GetWidth() / screenWidth
	preview:SetWidth(size)
	preview:SetHeight(size)
	previewIcon:SetTexture(texture)
	followFinger()
	preview:Show()
end
local function stopDrag()
	preview:Hide()
	dragging = false
	updateOuterVisibility()
end

local function hookSpellDrag(button)
	local start = button:GetScript("OnDragStart")
	local stop = button:GetScript("OnDragStop")
	if not start then return end
	button:SetScript("OnDragStart", function()
		if editing then return end
		local icon = getglobal(button:GetName() .. "IconTexture")
		start()
		if icon and CursorHasSpell() then showDrag(icon:GetTexture()) end
	end)
	button:SetScript("OnDragStop", function()
		stopDrag()
		if stop then stop() end
	end)
end
if SPELLS_PER_PAGE then for i = 1, SPELLS_PER_PAGE do
	local button = getglobal("SpellButton" .. i)
	if button then hookSpellDrag(button) end
end end

local function makeAction(index, x, y, size)
	local button = CreateFrame("Button", "RealmDeckTouchAction" .. index, UIParent, forever and "SecureActionButtonTemplate" or nil)
	button:SetFrameStrata("MEDIUM")
	button:EnableMouse(true)
	button:RegisterForClicks("LeftButtonUp", "RightButtonUp")
	button:RegisterForDrag("LeftButton")
	anchor(button, x, y, size)
	decorate(button, size)
	button.number = button:CreateFontString(nil, "OVERLAY", "NumberFontNormalSmall")
	button.number:SetPoint("BOTTOMRIGHT", button, "BOTTOMRIGHT", -3, 3)
	if forever then
		button:SetAttribute("type", "action")
		button:SetAttribute("action", actionSlot(index))
		button:SetAttribute("useOnKeyDown", false)
	else button:SetScript("OnClick", function(self)
		local button = self or this
		if editing then return end
		local slot = button.actionSlot
		if not slot then return end
		if (CursorHasItem and CursorHasItem()) or (CursorHasSpell and CursorHasSpell()) or (CursorHasMacro and CursorHasMacro()) or (CursorHasAction and CursorHasAction()) then
			PlaceAction(slot)
		else
			UseAction(slot, 0)
		end
	end) end
	if not forever then button:SetScript("OnReceiveDrag", function() if not editing and button.actionSlot then PlaceAction(button.actionSlot) end end) end
	button:SetScript("OnDragStart", function(self)
		local button = self or this
		if editing then
			if selectForEdit then selectForEdit("wheel") end
			local cx, cy = GetCursorPosition()
			local scale = UIParent:GetEffectiveScale()
			wheelDragStartX, wheelDragStartY = cx / scale * screenWidth / UIParent:GetWidth(), (UIParent:GetHeight() - cy / scale) * screenHeight / UIParent:GetHeight()
			wheelDragX, wheelDragY = wheelX, wheelY
			activeDragButton = button
			dragKind = "wheel"
			updateOuterVisibility()
			return
		end
		if not forever and button.actionSlot and HasAction(button.actionSlot) then
			showDrag(GetActionTexture(button.actionSlot))
			PickupAction(button.actionSlot)
		end
	end)
	button:SetScript("OnDragStop", function()
		if editing then
			activeDragButton = nil
			dragKind = nil
			stopDrag()
		else stopDrag() end
	end)
	button:SetScript("OnMouseDown", function() if editing and selectForEdit then selectForEdit("wheel") end end)
	button:Show()
	return button
end

-- Five inner and seven outer slots face upper-left; empty slots keep a visible Vanilla border for drag-and-drop.
innerAngles = { 72, 100, 128, 156, 184 }
outerAngles = { 72, 90, 108, 126, 144, 162, 180 }
local i, angle
for i, angle in ipairs(innerAngles) do
	local button = makeAction(i, wheelX + 86 * wheelScale * math.cos(math.rad(angle)), wheelY - 86 * wheelScale * math.sin(math.rad(angle)), 40 * wheelScale)
	actionButtons[i] = button
end
for i, angle in ipairs(outerAngles) do
	local index = i + 5
	local button = makeAction(index, wheelX + 142 * wheelScale * math.cos(math.rad(angle)), wheelY - 142 * wheelScale * math.sin(math.rad(angle)), 40 * wheelScale)
	actionButtons[index] = button
end

local defaultAttack = "Interface\\Icons\\Ability_MeleeDamage"
local shooting = false
local attacking = false
local function wandTexture()
	-- In Vanilla these classes can only equip wands in the ranged slot.
	local _, class = UnitClass("player")
	if class == "MAGE" or class == "PRIEST" or class == "WARLOCK" then
		return GetInventoryItemTexture("player", 18)
	end
end

local function updateAttack()
	attack.icon:SetTexture(wandTexture() or GetInventoryItemTexture("player", 16) or defaultAttack)
	attack.icon:SetTexCoord(0.08, 0.92, 0.08, 0.92)
end

attack = makeButton("RealmDeckTouchAttack", wheelX, wheelY, 64 * wheelScale, defaultAttack, function()
	if editing then return end
	if not forever and not UnitExists("target") and TargetNearestEnemy then TargetNearestEnemy() end
	if not UnitExists("target") then return end
	if wandTexture() then
		if shooting then return end
		local slot = 1
		while GetSpellName(slot, BOOKTYPE_SPELL) do
			local texture = GetSpellTexture(slot, BOOKTYPE_SPELL)
			if texture and string.find(string.lower(texture), "ability_shootwand$") then
				CastSpell(slot, BOOKTYPE_SPELL)
				return
			end
			slot = slot + 1
		end
	end
	if AttackTarget then AttackTarget() end
end, true, "/startattack")
local function paintAttack()
	local active = attacking or shooting
	if active then
		attack.ring:SetTexture(1, 0.24, 0.14)
		setRingAlpha(attack, 1)
		attack.glow:SetAlpha(0.35)
	else
		attack.ring:SetTexture(0.94, 0.77, 0.46)
		setRingAlpha(attack, 0.9)
		attack.glow:SetAlpha(0)
	end
end
attack:SetScript("OnUpdate", function()
	if not (attacking or shooting) then return end
	attack.glow:SetAlpha(0.35 + 0.22 * math.sin(GetTime() * 6))
end)
updateAttack()
paintAttack()

local function setPage(page)
	if forever and InCombatLockdown and InCombatLockdown() then pendingWheelPage = page; return end
	wheelPage = page
	updateWheel()
end

local pageColors = {
	{ 1.00, 0.76, 0.24 },
	{ 0.30, 0.72, 1.00 },
	{ 0.35, 0.95, 0.45 },
	{ 0.82, 0.46, 1.00 },
}
pageAngles = { 82, 112, 142, 172 }
local pageIndex, pageAngle
for pageIndex, pageAngle in ipairs(pageAngles) do
	local page = pageIndex
	local dot = makeButton("RealmDeckTouchPage" .. page, wheelX + 45 * wheelScale * math.cos(math.rad(pageAngle)), wheelY - 45 * wheelScale * math.sin(math.rad(pageAngle)), 18 * wheelScale,
		"Interface\\Buttons\\WHITE8X8", function() setPage(page) end, true)
	dot.icon:Hide()
	local color = pageColors[page]
	dot.well:SetTexture(color[1], color[2], color[3])
	dot.ring:SetTexture(color[1], color[2], color[3])
	dot.well:SetAlpha(page == wheelPage and 1 or 0.45)
	setRingAlpha(dot, page == wheelPage and 1 or 0.3)
	actionButtons[page].pageDot = dot
end

enemy = makeButton("RealmDeckTouchEnemy", wheelX + 54 * wheelScale, wheelY - 52 * wheelScale, 42 * wheelScale,
		"Interface\\TargetingFrame\\UI-RaidTargetingIcons", function() if TargetNearestEnemy then TargetNearestEnemy() end end, true, "/targetenemy")
enemy.icon:SetTexCoord(0.5, 0.75, 0.25, 0.5) -- Raid marker 7: red cross
enemy.ring:SetTexture(1, 0.18, 0.12)

friend = makeButton("RealmDeckTouchFriend", wheelX + 54 * wheelScale, wheelY + 52 * wheelScale, 42 * wheelScale,
		nil, function() if TargetNearestFriend then TargetNearestFriend() end end, true, "/targetfriend")
friend.ring:SetTexture(0.18, 1, 0.48)
friend.crossBars = {}
local function crossBar(width, height)
	local bar = friend:CreateTexture(nil, "ARTWORK")
	if bar.SetColorTexture then bar:SetColorTexture(0.32, 1, 0.56) else bar:SetTexture(0.32, 1, 0.56) end
	bar.touchWidth, bar.touchHeight = width, height
	bar:SetWidth(friend:GetWidth() * width)
	bar:SetHeight(friend:GetHeight() * height)
	bar:SetPoint("CENTER", friend, "CENTER", 0, 0)
	table.insert(friend.crossBars, bar)
end
crossBar(0.58, 0.18)
crossBar(0.18, 0.58)

local autoLabels = {}
local function updateAutoLabels()
	local on, off = "|cff55ff55ON|r", "|cffffaaaaOFF|r"
	autoLabels.AutoLoot:SetText("AutoLoot\n" .. (RealmDeckTouchLayout.autoLoot and on or off))
	autoLabels.AutoSell:SetText("AutoSell\n" .. (RealmDeckTouchLayout.autoSell and on or off))
	autoLabels.AutoRepair:SetText("AutoRepair\n" .. (RealmDeckTouchLayout.autoRepair and on or off))
	autoLabels.Rares:SetText("Rares\n" .. (RealmDeckRares and RealmDeckRares:IsEnabled() and on or off))
end

local function sellGreyItems()
	local slots = C_Container and C_Container.GetContainerNumSlots or GetContainerNumSlots
	local link = C_Container and C_Container.GetContainerItemLink or GetContainerItemLink
	local sell = C_Container and C_Container.UseContainerItem or UseContainerItem
	for bag = 0, NUM_BAG_FRAMES do
		for slot = 1, slots(bag) do
			local item = link(bag, slot)
			-- Vanilla item links carry the quality color even when bag info omits quality.
			if item and string.find(item, "^|cff9d9d9d|Hitem:") then sell(bag, slot) end
		end
	end
end

-- Convert a completed hold to the item's native right click, leaving drag scripts alone.
local function hookBagItem(button)
	local down, click = button:GetScript("OnMouseDown"), button:GetScript("OnClick")
	local pressedAt, item
	button:SetScript("OnMouseDown", function(self, mouseButton)
		pressedAt, item = nil, nil
		local bag = button:GetParent():GetID()
		if (mouseButton or arg1) == "LeftButton" and bag >= 0 and bag <= NUM_BAG_FRAMES then
			local link = C_Container and C_Container.GetContainerItemLink or GetContainerItemLink
			pressedAt, item = GetTime(), link(bag, button:GetID())
		end
		if down then down() end
	end)
	button:SetScript("OnClick", function(self, mouseButton)
		local held = pressedAt and GetTime() - pressedAt >= 0.5
		pressedAt = nil
		local link = C_Container and C_Container.GetContainerItemLink or GetContainerItemLink
		if held and (mouseButton or arg1) == "LeftButton" and item and item == link(button:GetParent():GetID(), button:GetID()) then
			ContainerFrameItemButton_OnClick("RightButton")
		elseif click then click() end
	end)
end
if not forever and NUM_CONTAINER_FRAMES then for frame = 1, NUM_CONTAINER_FRAMES do
	for slot = 1, MAX_CONTAINER_ITEMS do
		local button = getglobal("ContainerFrame" .. frame .. "Item" .. slot)
		if button then hookBagItem(button) end
	end
end end

local originalUpdateContainerFrameAnchors = not forever and updateContainerFrameAnchors
if originalUpdateContainerFrameAnchors then
	updateContainerFrameAnchors = function()
		originalUpdateContainerFrameAnchors()
		if BankFrame:IsVisible() then return end
		local columns, columnWidths, rowHeights = 3, {}, { 0, 0 }
		local bags, index = {}, 0
		for _, name in ipairs(ContainerFrame1.bags) do
			local bag = getglobal(name)
			local bagID = bag:GetID()
			if bagID >= 0 and bagID <= NUM_BAG_FRAMES then
				index = index + 1
				local column, row = mod(index - 1, columns) + 1, math.floor((index - 1) / columns) + 1
				local width, height = bag:GetWidth(), bag:GetHeight()
				bags[index] = { bag, column, row }
				columnWidths[column] = math.max(columnWidths[column] or 0, width)
				rowHeights[row] = math.max(rowHeights[row] or 0, height)
			end
		end
		if index == 0 then return end
		local scale = math.min(1.4, UIParent:GetHeight() / (rowHeights[1] + rowHeights[2] + 42), UIParent:GetWidth() / (columns * (CONTAINER_WIDTH + 14)))
		local columnX, rowY = { 12 }, { 12, 24 + rowHeights[1] }
		for column = 2, columns do
			columnX[column] = columnX[column - 1] + (columnWidths[column - 1] or 0) + 12
		end
		for index = 1, arraySize(bags) do
			local bag, column, row = bags[index][1], bags[index][2], bags[index][3]
			bag:ClearAllPoints()
			bag:SetScale(scale)
			bag:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -columnX[column], -rowY[row])
		end
	end
end

local shortcutMenu = CreateFrame("Frame", "RealmDeckTouchShortcuts", UIParent)
shortcutMenu:SetFrameStrata("HIGH")
shortcutMenu:Hide()
do
local unit = UIParent:GetWidth() / screenWidth
local left, gap, cell = 0, 12 * unit, 84 * unit
shortcutMenu:SetPoint("TOP", UIParent, "TOP", 0, -14 * unit)
shortcutMenu:SetHeight(134 * unit)

local function addShortcutGroup(title, items)
	local width = arraySize(items) * cell
	local background = shortcutMenu:CreateTexture(nil, "BACKGROUND")
	background:SetPoint("TOPLEFT", shortcutMenu, "TOPLEFT", left, 0)
	background:SetWidth(width)
	background:SetHeight(shortcutMenu:GetHeight())
	colorTexture(background, 0.06, 0.04, 0.02, 0.92)
	local heading = shortcutMenu:CreateFontString(nil, "OVERLAY", "GameFontNormal")
	heading:SetPoint("TOP", background, "TOP", 0, -7 * unit)
	heading:SetText(title)
	for index = 1, arraySize(items) do
		local item = items[index]
		local button = makeButton("RealmDeckTouch" .. item[1], 0, 0, 60, item[2], function()
			if item[4] then shortcutMenu:Hide() end
			item[3]()
		end)
		button:SetParent(shortcutMenu)
		button:SetFrameStrata("HIGH")
		button:ClearAllPoints()
		button:SetPoint("CENTER", shortcutMenu, "TOPLEFT", left + (index - 0.5) * cell, -59 * unit)
		button:SetHitRectInsets(0, 0, 0, -36 * unit)
		local label = button:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
		label:SetPoint("TOP", button, "BOTTOM", 0, -4 * unit)
		label:SetTextColor(1, 1, 1)
		if item[4] then label:SetText(item[4]) else autoLabels[item[1]] = label end
	end
	shortcutMenu:SetWidth(left + width)
	left = left + width + gap
end

addShortcutGroup("Personaje", {
	{ "Bags", "Interface\\Icons\\INV_Misc_Bag_08", function()
		if ToggleAllBags then ToggleAllBags() else OpenAllBags() end
	end, "Bolsas" },
	{ "Character", "Interface\\Icons\\INV_Misc_Head_Human_01", function() if ToggleCharacter then ToggleCharacter("PaperDollFrame") end end, "Ficha" },
	{ "Spells", "Interface\\Icons\\INV_Misc_Book_09", function() if ToggleSpellBook then ToggleSpellBook(BOOKTYPE_SPELL) end end, "Hechizos" },
	{ "Talents", "Interface\\Icons\\Spell_Nature_StarFall", function()
		if ToggleTalentFrame then ToggleTalentFrame()
		elseif PlayerSpellsUtil and PlayerSpellsUtil.TogglePlayerSpellsFrame then
			PlayerSpellsUtil.TogglePlayerSpellsFrame(PlayerSpellsUtil.FrameTabs.ClassTalents)
		end
	end, "Talentos" },
})
addShortcutGroup("Mundo", {
	{ "Map", "Interface\\Icons\\INV_Misc_Map_01", function() if ToggleWorldMap then ToggleWorldMap() end end, "Mapa" },
	{ "Quests", "Interface\\Icons\\INV_Letter_15", function() if ToggleQuestLog then ToggleQuestLog() end end, "Misiones" },
	{ "Social", "Interface\\Icons\\Spell_Holy_PrayerOfHealing", function() ToggleFriendsFrame() end, "Social" },
})
-- Keep the original five-cell width for the six settings shortcuts.
cell = cell * 5 / 6
addShortcutGroup("Ajustes", {
	{ "Menu", "Interface\\Icons\\INV_Misc_Note_01", function()
		if ToggleGameMenu then ToggleGameMenu()
		elseif GameMenuFrame then
			if GameMenuFrame:IsShown() then HideUIPanel(GameMenuFrame) else ShowUIPanel(GameMenuFrame) end
		end
	end, "Menú" },
	{ "Edit", "Interface\\Icons\\Trade_Engineering", function() if enterEditing then enterEditing() end end, "Editar" },
	{ "AutoLoot", "Interface\\Icons\\INV_Misc_Coin_01", function()
		RealmDeckTouchLayout.autoLoot = not RealmDeckTouchLayout.autoLoot
		updateAutoLabels()
	end },
	{ "AutoSell", "Interface\\Icons\\INV_Misc_Coin_06", function()
		RealmDeckTouchLayout.autoSell = not RealmDeckTouchLayout.autoSell
		updateAutoLabels()
	end },
	{ "AutoRepair", "Interface\\Icons\\Trade_BlackSmithing", function()
		RealmDeckTouchLayout.autoRepair = not RealmDeckTouchLayout.autoRepair
		updateAutoLabels()
	end },
	{ "Rares", "Interface\\Icons\\Ability_Hunter_SniperShot", function()
		RealmDeckRares:SetEnabled(not RealmDeckRares:IsEnabled())
		updateAutoLabels()
	end }
})
shortcutMenu:SetScript("OnShow", updateAutoLabels)
updateAutoLabels()
end

settings = makeButton("RealmDeckTouchSettings", screenWidth - 52, screenHeight - 54, 62,
	"Interface\\Icons\\Trade_Engineering", function()
		if shortcutMenu:IsShown() then shortcutMenu:Hide() else shortcutMenu:Show() end
	end)
deviceFrames = {}
local kind, defaults
for kind, defaults in pairs(baseControls) do
	controlState[kind] = { defaults[1], defaults[2], defaults[3] }
	if kind == "settings" then
		anchor(settings, defaults[1], defaults[2], defaults[3])
		settings:RegisterForDrag("LeftButton")
	else
		local button = CreateFrame("Button", "RealmDeckTouch" .. (kind == "stick" and "Stick" or "Jump") .. "EditProxy", UIParent)
		button:SetFrameStrata("MEDIUM")
		button:EnableMouse(true)
		button:RegisterForClicks("LeftButtonUp")
		button:RegisterForDrag("LeftButton")
		anchor(button, defaults[1], defaults[2], defaults[3])
		decorate(button, defaults[3])
		button.icon:SetTexture(kind == "stick" and "Interface\\Icons\\Ability_Rogue_Sprint" or "Interface\\Icons\\Ability_Kick")
		local label = button:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
		label:SetPoint("CENTER", button, "CENTER", 0, 0)
		label:SetText(kind == "stick" and "JOYSTICK" or "JUMP")
		deviceFrames[kind] = button
		button:Hide()
	end
	publishControl(kind)
end

local editButton = CreateFrame("Frame", "RealmDeckTouchEditBar", UIParent)
-- Catch empty-space drags before they reach WorldFrame, below the editable controls.
local editBackdrop = CreateFrame("Frame", nil, UIParent)
editBackdrop:SetFrameStrata("BACKGROUND")
editBackdrop:SetAllPoints(UIParent)
editBackdrop:EnableMouse(true)
editBackdrop:Hide()
editButton:SetScript("OnShow", function() editBackdrop:Show() end)
editButton:SetScript("OnHide", function() editBackdrop:Hide() end)
editButton:SetFrameStrata("DIALOG")
editButton:EnableMouse(true)
anchor(editButton, screenWidth / 2, 30, 520)
editButton:SetHeight(48 * UIParent:GetWidth() / screenWidth)
local editBackground = editButton:CreateTexture(nil, "BACKGROUND")
editBackground:SetAllPoints(editButton)
	colorTexture(editBackground, 0.06, 0.04, 0.02, 0.94)
local editLabel = editButton:CreateFontString(nil, "OVERLAY", "GameFontNormal")
editLabel:SetPoint("LEFT", editButton, "LEFT", 12, 0)
editLabel:SetText("EDIT MODE")
local editPercent = editButton:CreateFontString(nil, "OVERLAY", "GameFontNormal")
editPercent:SetWidth(52 * UIParent:GetWidth() / screenWidth)
editPercent:SetPoint("RIGHT", editButton, "RIGHT", -130 * UIParent:GetWidth() / screenWidth, 0)
local function updateEditPercent()
	local percent
	if selectedKind and selectedKind ~= "wheel" and controlState[selectedKind] then
		percent = math.floor(controlState[selectedKind][3] / baseControls[selectedKind][3] * 100 + 0.5)
	elseif componentState[selectedKind] then
		percent = math.floor(componentState[selectedKind][3] * 100 + 0.5)
	else
		percent = math.floor(wheelScale / baseWheelScale * 100 + 0.5)
	end
	editPercent:SetText(tostring(percent) .. "%")
end
local function editControl(text, width, x, callback)
	local control = CreateFrame("Button", nil, editButton)
	control:SetWidth(width * UIParent:GetWidth() / screenWidth)
	control:SetHeight(36 * UIParent:GetWidth() / screenWidth)
	control:SetPoint("RIGHT", editButton, "RIGHT", x * UIParent:GetWidth() / screenWidth, 0)
	local label = control:CreateFontString(nil, "OVERLAY", "GameFontNormal")
	label:SetPoint("CENTER", control, "CENTER", 0, 0)
	label:SetText(text)
	control:SetScript("OnClick", callback)
	return control
end
local selectionFrame = CreateFrame("Frame", nil, UIParent)
selectionFrame:SetFrameStrata("TOOLTIP")
selectionFrame:EnableMouse(false)
local selectionFill = selectionFrame:CreateTexture(nil, "BACKGROUND")
selectionFill:SetAllPoints(selectionFrame)
	colorTexture(selectionFill, 0.08, 1, 0.18, 0.16)
local selectionBorders = {}
local borderIndex
for borderIndex = 1, 4 do
	selectionBorders[borderIndex] = selectionFrame:CreateTexture(nil, "OVERLAY")
	colorTexture(selectionBorders[borderIndex], 0.15, 1, 0.24, 0.9)
end
local function placeSelection(x, y, width, height)
	local sx, sy = UIParent:GetWidth() / screenWidth, UIParent:GetHeight() / screenHeight
	local line = 3 * sx
	selectionFrame:SetWidth(width * sx)
	selectionFrame:SetHeight(height * sy)
	selectionFrame:ClearAllPoints()
	selectionFrame:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x * sx, UIParent:GetHeight() - y * sy)
	selectionBorders[1]:ClearAllPoints(); selectionBorders[1]:SetPoint("TOPLEFT", selectionFrame, "TOPLEFT", 0, 0); selectionBorders[1]:SetPoint("TOPRIGHT", selectionFrame, "TOPRIGHT", 0, 0); selectionBorders[1]:SetHeight(line)
	selectionBorders[2]:ClearAllPoints(); selectionBorders[2]:SetPoint("BOTTOMLEFT", selectionFrame, "BOTTOMLEFT", 0, 0); selectionBorders[2]:SetPoint("BOTTOMRIGHT", selectionFrame, "BOTTOMRIGHT", 0, 0); selectionBorders[2]:SetHeight(line)
	selectionBorders[3]:ClearAllPoints(); selectionBorders[3]:SetPoint("TOPLEFT", selectionFrame, "TOPLEFT", 0, 0); selectionBorders[3]:SetPoint("BOTTOMLEFT", selectionFrame, "BOTTOMLEFT", 0, 0); selectionBorders[3]:SetWidth(line)
	selectionBorders[4]:ClearAllPoints(); selectionBorders[4]:SetPoint("TOPRIGHT", selectionFrame, "TOPRIGHT", 0, 0); selectionBorders[4]:SetPoint("BOTTOMRIGHT", selectionFrame, "BOTTOMRIGHT", 0, 0); selectionBorders[4]:SetWidth(line)
	selectionFrame:Show()
end
local refreshZones
selectForEdit = function(kind)
	if not editing then return end
	selectedKind = kind
	if kind == "wheel" then
		local leftExtent, rightExtent, topExtent, bottomExtent = 162, 75, 162, 73
		placeSelection(wheelX + (rightExtent - leftExtent) * wheelScale / 2, wheelY + (bottomExtent - topExtent) * wheelScale / 2,
			(leftExtent + rightExtent) * wheelScale, (topExtent + bottomExtent) * wheelScale)
	elseif controlState[kind] then
		local state = controlState[kind]
		placeSelection(state[1], state[2], state[3], state[3])
	elseif componentState[kind] then
		local frame = componentFrame(kind)
		local x, y, width, height = componentBoundsForFrame(frame)
		if x then placeSelection(x, y, width, height) end
	else
		local ext = externalComponent(kind)
		if ext then
			local x, y, width, height = ext.bounds()
			if x then placeSelection(x, y, width, height) end
		end
	end
	if refreshZones then refreshZones() end
	updateEditPercent()
end
local function saveControl(kind, x, y, diameter)
	local state = { x, y, diameter }
	controlState[kind] = state
	RealmDeckTouchLayout[kind] = { x, y, diameter }
	if kind == "settings" then
		place(settings, x, y, diameter)
	else
		place(deviceFrames[kind], x, y, diameter)
	end
	publishControl(kind)
	if selectedKind == kind then selectForEdit(kind) end
end
local function beginSelectedDrag(kind)
	if not editing then return end
	selectForEdit(kind)
	local cx, cy = GetCursorPosition()
	local scale = UIParent:GetEffectiveScale()
	dragStartControlX = cx / scale * screenWidth / UIParent:GetWidth()
	dragStartControlY = (UIParent:GetHeight() - cy / scale) * screenHeight / UIParent:GetHeight()
	dragKind = kind
	activeDragButton = kind == "settings" and settings or deviceFrames[kind]
end
local function finishSelectedDrag()
	activeDragButton = nil
	dragKind = nil
end
-- Keep the top edge fixed as Octo changes the number of visible rows.
local function placeQuests(frame, left, top, scale)
	local target = originalComponentState.quests.scale * scale
	local resized = math.abs(frame:GetScale() - target) > 0.0001
	frame:SetScale(target)
	local ratio = frame:GetEffectiveScale() / UIParent:GetEffectiveScale()
	frame:ClearAllPoints()
	frame:SetPoint("TOPLEFT", UIParent, "TOPLEFT", left * UIParent:GetWidth() / ratio, -top * UIParent:GetHeight() / ratio)
	if resized then QuestieOcto.TrackerFrame:Render() end
	captureComponent("quests", frame)
	if componentState.quests then componentState.quests[3] = scale end
end
local function saveQuestLayout(frame)
	local x, y, w, h = componentBoundsForFrame(frame)
	if not x or not originalComponentState.quests then return end
	local scale = frame:GetScale() / originalComponentState.quests.scale
	local left, top = (x-w/2)/screenWidth, (y-h/2)/screenHeight
	RealmDeckTouchLayout.quests = {left, top, scale}
end
function RealmDeckMobile.InitQuestLayout(frame)
	if not frame then return end
	captureComponent("quests", frame)
	local saved = RealmDeckTouchLayout.quests
	if saved then placeQuests(frame, saved[1], saved[2], saved[3]) end
	refreshZones()
end
local function applyComponent(kind, x, y, scale)
	local ext = externalComponent(kind)
	if ext then
		componentState[kind] = { x, y, scale }
		RealmDeckTouchLayout[kind] = { x, y, scale }
		ext.place(x, y, scale)
		if selectedKind == kind then selectForEdit(kind) end
		return
	end
	local frame = componentFrame(kind)
	local original = originalComponentState[kind]
	if not frame or not original then return end
	if kind == "quests" then
		local _, _, w, h = componentBoundsForFrame(frame)
		placeQuests(frame, (x-w/2)/screenWidth, (y-h/2)/screenHeight, scale)
		saveQuestLayout(frame)
		selectForEdit(kind)
		return
	end
	componentState[kind] = { x, y, scale }
	-- Keep Vanilla's dock manager from restoring the bottom-left anchor.
	if kind == "chat" then frame:SetUserPlaced(true) end
	if kind == "castbar" and UIPARENT_MANAGED_FRAME_POSITIONS then
		original.managed = original.managed or UIPARENT_MANAGED_FRAME_POSITIONS.CastingBarFrame
		UIPARENT_MANAGED_FRAME_POSITIONS.CastingBarFrame = nil
	end
	frame:SetScale(original.scale * scale)
	frame:ClearAllPoints()
	local scaleRatio = frame:GetEffectiveScale() / UIParent:GetEffectiveScale()
	frame:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x * UIParent:GetWidth() / screenWidth / scaleRatio,
		(UIParent:GetHeight() - y * UIParent:GetHeight() / screenHeight) / scaleRatio)
	RealmDeckTouchLayout[kind] = { x, y, scale }
	if selectedKind == kind then selectForEdit(kind) end
end
local function restoreComponent(kind)
	local ext = externalComponent(kind)
	if ext then
		RealmDeckTouchLayout[kind] = nil
		ext.restore()
		local x, y = ext.bounds()
		if x then componentState[kind] = { x, y, ext.defaultScale or 1 } else componentState[kind] = nil end
		if selectedKind == kind then selectForEdit(kind) end
		return
	end
	if kind == "quests" then
		local frame = componentFrame(kind)
		placeQuests(frame, 12/UIParent:GetWidth(), 0.13, 1)
		saveQuestLayout(frame)
		selectForEdit(kind)
		return
	end
	if kind == "chat" then
		local defaults = baseComponents.chat
		applyComponent(kind, defaults[1], defaults[2], defaults[3])
		return
	end
	local frame = componentFrame(kind)
	local original = originalComponentState[kind]
	if not frame or not original then return end
	if kind == "castbar" and original.managed then
		UIPARENT_MANAGED_FRAME_POSITIONS.CastingBarFrame = original.managed
	end
	frame:ClearAllPoints()
	local index
	for index = 1, arraySize(original.points) do
		local point = original.points[index]
		frame:SetPoint(point[1], point[2], point[3], point[4], point[5])
	end
	frame:SetScale(original.scale)
	captureComponent(kind, frame)
	componentState[kind][3] = 1
	RealmDeckTouchLayout[kind] = nil
	if selectedKind == kind then selectForEdit(kind) end
end
local function componentBounds(kind)
	local ext = externalComponent(kind)
	if ext then return ext.bounds() end
	if kind == "wheel" then
		local leftExtent, rightExtent, topExtent, bottomExtent = 162, 75, 162, 73
		return wheelX + (rightExtent - leftExtent) * wheelScale / 2, wheelY + (bottomExtent - topExtent) * wheelScale / 2,
			(leftExtent + rightExtent) * wheelScale, (topExtent + bottomExtent) * wheelScale
	elseif controlState[kind] then
		local state = controlState[kind]
		return state[1], state[2], state[3], state[3]
	elseif componentState[kind] then
		local frame = componentFrame(kind)
		if kind == "quests" and not frame:IsShown() then return end
		return componentBoundsForFrame(frame)
	end
end
local zoneKinds = { "wheel", "stick", "jump", "settings", "chat", "minimap", "castbar", "quests", "aux" }
local zoneNames = { wheel = "WHEEL", stick = "JOYSTICK", jump = "JUMP", settings = "SETTINGS", chat = "CHAT", minimap = "MINIMAP", castbar = "CAST BAR", aux = "AUX" }
local function setZoneColor(zone, kind)
	if kind == selectedKind then colorTexture(zone.fill, 0.08, 1, 0.18, 0.30); zone.label:SetTextColor(0.75, 1, 0.75)
	else colorTexture(zone.fill, 0.1, 0.55, 1, 0.20); zone.label:SetTextColor(0.8, 0.9, 1) end
end
zoneNames.quests = "MISIONES"
refreshZones = function()
	if not editing then return end
	local kind, zone
	for kind, zone in pairs(editZones) do
		local x, y, width, height = componentBounds(kind)
		if x and width and width > 0 and height > 0 then
			local sx, sy = UIParent:GetWidth() / screenWidth, UIParent:GetHeight() / screenHeight
			zone:SetWidth(math.max(width * sx, 42 * sx)); zone:SetHeight(math.max(height * sy, 34 * sy))
			zone:ClearAllPoints(); zone:SetPoint("CENTER", UIParent, "BOTTOMLEFT", x * sx, UIParent:GetHeight() - y * sy)
			zone:Show()
		else zone:Hide() end
		setZoneColor(zone, kind)
	end
end
local zoneIndex
for zoneIndex = 1, arraySize(zoneKinds) do
	local kind = zoneKinds[zoneIndex]
	local zone = CreateFrame("Button", nil, UIParent)
	zone:SetFrameStrata("DIALOG"); zone:EnableMouse(true); zone:RegisterForClicks("LeftButtonUp"); zone:RegisterForDrag("LeftButton")
	if kind == "castbar" then zone:SetFrameLevel(editZones.chat:GetFrameLevel() + 1) end
	if kind == "aux" then zone:SetFrameLevel(editZones.castbar:GetFrameLevel() + 1) end
	zone.fill = zone:CreateTexture(nil, "BACKGROUND"); zone.fill:SetAllPoints(zone)
	zone.label = zone:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall"); zone.label:SetPoint("CENTER", zone, "CENTER", 0, 0); zone.label:SetText(zoneNames[kind])
	zone:SetScript("OnMouseDown", function() selectForEdit(kind) end)
	zone:SetScript("OnClick", function() selectForEdit(kind) end)
	zone:SetScript("OnDragStart", function()
		if not editing then return end
		selectForEdit(kind)
		local cx, cy = GetCursorPosition(); local scale = UIParent:GetEffectiveScale()
		if kind == "wheel" then
			wheelDragStartX, wheelDragStartY = cx / scale * screenWidth / UIParent:GetWidth(), (UIParent:GetHeight() - cy / scale) * screenHeight / UIParent:GetHeight()
			wheelDragX, wheelDragY = wheelX, wheelY
		else
			dragStartControlX = cx / scale * screenWidth / UIParent:GetWidth()
			dragStartControlY = (UIParent:GetHeight() - cy / scale) * screenHeight / UIParent:GetHeight()
		end
		activeDragButton = zone; dragKind = kind
	end)
	zone:SetScript("OnDragStop", finishSelectedDrag)
	editZones[kind] = zone; zone:Hide()
end
local deviceKind
for deviceKind in pairs(deviceFrames) do
	local kind = deviceKind
	local button = deviceFrames[kind]
	button:SetScript("OnMouseDown", function() if editing then selectForEdit(kind) end end)
	button:SetScript("OnClick", function() if editing then selectForEdit(kind) end end)
	button:SetScript("OnDragStart", function() beginSelectedDrag(kind) end)
	button:SetScript("OnDragStop", finishSelectedDrag)
end
settings:SetScript("OnMouseDown", function() if editing then selectForEdit("settings") end end)
settings:SetScript("OnDragStart", function() beginSelectedDrag("settings") end)
settings:SetScript("OnDragStop", finishSelectedDrag)
editControl("Listo", 66, -10, function()
	editing = false
	RealmDeckTouchEditing = false
	activeDragButton = nil
	dragKind = nil
	editButton:Hide()
	selectionFrame:Hide()
	local zoneKind, zone
	for zoneKind, zone in pairs(editZones) do zone:Hide() end
	local deviceKind
	for deviceKind in pairs(deviceFrames) do deviceFrames[deviceKind]:Hide() end
	updateOuterVisibility()
end)
editControl("+", 36, -85, function()
	if not editing then return end
	if selectedKind == "wheel" or not selectedKind then applyWheel(wheelX, wheelY, math.floor(wheelScale / baseWheelScale * 100 + 0.5) + 10)
	elseif controlState[selectedKind] then local state = controlState[selectedKind]; saveControl(selectedKind, state[1], state[2], state[3] * 1.1)
	else local state = componentState[selectedKind]; if state then applyComponent(selectedKind, state[1], state[2], state[3] * 1.1) end end
	updateEditPercent()
end)
editControl("-", 36, -185, function()
	if not editing then return end
	if selectedKind == "wheel" or not selectedKind then applyWheel(wheelX, wheelY, math.floor(wheelScale / baseWheelScale * 100 + 0.5) - 10)
	elseif controlState[selectedKind] then local state = controlState[selectedKind]; saveControl(selectedKind, state[1], state[2], state[3] / 1.1)
	else local state = componentState[selectedKind]; if state then applyComponent(selectedKind, state[1], state[2], state[3] / 1.1) end end
	updateEditPercent()
end)
editControl("Reiniciar", 88, -235, function()
	if editing then
		if selectedKind == "wheel" or not selectedKind then
			RealmDeckTouchLayout.wheel = nil
			applyWheel(baseWheelX, baseWheelY, 100)
		elseif controlState[selectedKind] then
			local defaults = baseControls[selectedKind]
			saveControl(selectedKind, defaults[1], defaults[2], defaults[3])
		else
			restoreComponent(selectedKind)
		end
		updateEditPercent()
	end
end)
updateEditPercent()
editButton:Hide()
enterEditing = function()
	if componentState.quests then
		local x, y = componentBoundsForFrame(componentFrame("quests"))
		if x then componentState.quests[1], componentState.quests[2] = x, y end
	end
	if RealmDeckTouchComponents then
		local externalKind, external
		for externalKind, external in pairs(RealmDeckTouchComponents) do
			local x, y = external.bounds()
			if x then
				local saved = RealmDeckTouchLayout[externalKind]
				componentState[externalKind] = { x, y, saved and saved[3] or external.defaultScale or 1 }
			else componentState[externalKind] = nil end
		end
	end
	editing = true
	RealmDeckTouchEditing = true
	shortcutMenu:Hide()
	editButton:Show()
	local kind
	for kind in pairs(deviceFrames) do deviceFrames[kind]:Show() end
	refreshZones()
	selectForEdit("wheel")
	updateOuterVisibility()
end
if editing then
	editButton:Show()
	local kind
	for kind in pairs(deviceFrames) do deviceFrames[kind]:Show() end
	refreshZones()
	selectForEdit("wheel")
end

if MainMenuBar then MainMenuBar:Hide() end

-- Keep XP visible independently of the hidden action bar.
do
	local xp = CreateFrame("StatusBar", nil, UIParent)
	xp:SetHeight(4)
	xp:SetPoint("TOPLEFT", UIParent, "TOPLEFT", 0, 0)
	xp:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", 0, 0)
	xp:SetStatusBarTexture("Interface\\TargetingFrame\\UI-StatusBar")
	local background = xp:CreateTexture(nil, "BACKGROUND")
	background:SetAllPoints(xp)
	colorTexture(background, 0.06, 0.04, 0.10, 0.9)
	xp:RegisterEvent("UPDATE_EXHAUSTION")
	xp:RegisterEvent("PLAYER_ENTERING_WORLD")
	xp:RegisterEvent("PLAYER_XP_UPDATE")
	xp:RegisterEvent("PLAYER_LEVEL_UP")
	xp:SetScript("OnEvent", function()
		local current, maximum = UnitXP("player"), UnitXPMax("player")
		if maximum <= 0 then xp:Hide() return end
		xp:SetMinMaxValues(0, maximum)
		xp:SetValue(current)
		if (GetXPExhaustion() or 0) > 0 then
			xp:SetStatusBarColor(0, 0.55, 1)
		else
			xp:SetStatusBarColor(0.55, 0.24, 0.85)
		end
		xp:Show()
	end)
end

local function enlargePanel(frame, scale)
	if not frame then return end
	frame:SetScale(math.min(scale, (UIParent:GetHeight() - 60) / frame:GetHeight()))
	frame:SetClampedToScreen(true)
end

local updates = CreateFrame("Frame")
local pendingChatLayout
local editSync = 0
updates:RegisterEvent("PLAYER_ENTERING_WORLD")
updates:RegisterEvent("MERCHANT_SHOW")
updates:RegisterEvent("ACTIONBAR_PAGE_CHANGED")
updates:RegisterEvent("ACTIONBAR_SLOT_CHANGED")
updates:RegisterEvent("ACTIONBAR_UPDATE_COOLDOWN")
updates:RegisterEvent("ACTIONBAR_UPDATE_USABLE")
updates:RegisterEvent("ACTIONBAR_UPDATE_STATE")
updates:RegisterEvent("UPDATE_BONUS_ACTIONBAR")
updates:RegisterEvent("UPDATE_SHAPESHIFT_FORM")
updates:RegisterEvent("PLAYER_TARGET_CHANGED")
updates:RegisterEvent("UNIT_INVENTORY_CHANGED")
if forever then
	updates:RegisterEvent("PLAYER_REGEN_DISABLED")
	updates:RegisterEvent("PLAYER_REGEN_ENABLED")
else
	updates:RegisterEvent("UPDATE_SHAPESHIFT_FORMS")
	updates:RegisterEvent("START_AUTOREPEAT_SPELL")
	updates:RegisterEvent("STOP_AUTOREPEAT_SPELL")
	updates:RegisterEvent("PLAYER_ENTER_COMBAT")
	updates:RegisterEvent("PLAYER_LEAVE_COMBAT")
end
updates:SetScript("OnEvent", function(self, eventName, eventArg1)
	eventName = eventName or event
	eventArg1 = eventArg1 or arg1
	if eventName == "MERCHANT_SHOW" then
		if RealmDeckTouchLayout.autoSell then sellGreyItems() end
		if RealmDeckTouchLayout.autoRepair and CanMerchantRepair() then
			local cost, canRepair = GetRepairAllCost()
			if canRepair and cost > 0 then RepairAllItems() end
		end
		return
	end
	if eventName == "START_AUTOREPEAT_SPELL" then shooting = true; paintAttack(); return end
	if eventName == "STOP_AUTOREPEAT_SPELL" then shooting = false; paintAttack(); return end
	if eventName == "PLAYER_ENTER_COMBAT" or eventName == "PLAYER_REGEN_DISABLED" then attacking = true; paintAttack(); return end
	if eventName == "PLAYER_LEAVE_COMBAT" or eventName == "PLAYER_REGEN_ENABLED" then
		attacking = false
		if pendingWheelPage then wheelPage, pendingWheelPage = pendingWheelPage, nil end
		paintAttack()
		updateWheel()
		return
	end
	if eventName == "UNIT_INVENTORY_CHANGED" then
		if eventArg1 == "player" then updateAttack() end
		return
	end
	if eventName == "PLAYER_TARGET_CHANGED" and not UnitExists("target") and (attacking or shooting) then
		attacking, shooting = false, false
		paintAttack()
	end
	local index
	if eventName == "PLAYER_ENTERING_WORLD" then
		enlargePanel(LootFrame, 1.65)
		enlargePanel(SpellBookFrame, 1.4)
		updateAutoLabels()
		updateAttack()
		upgradeLayout(RealmDeckTouchLayout)
		local savedWheel = RealmDeckTouchLayout.wheel
		if savedWheel then applyWheel(savedWheel[1], savedWheel[2], savedWheel[3]) else saveWheelLayout() end
		local kind, defaults, saved
		for kind, defaults in pairs(baseControls) do
			saved = RealmDeckTouchLayout[kind]
			if saved and saved[1] and saved[2] and saved[3] then
				saveControl(kind, saved[1], saved[2], saved[3])
			else
				saveControl(kind, defaults[1], defaults[2], defaults[3])
			end
		end
		pendingChatLayout = true
		captureComponent("minimap", MinimapCluster)
		captureComponent("castbar", CastingBarFrame)
		local componentKind, savedComponent
		for componentKind in pairs(originalComponentState) do
			savedComponent = RealmDeckTouchLayout[componentKind]
			if savedComponent and savedComponent[1] and savedComponent[2] and savedComponent[3] then
				applyComponent(componentKind, savedComponent[1], savedComponent[2], savedComponent[3])
			else
				local defaults = baseComponents[componentKind]
				if defaults then applyComponent(componentKind, defaults[1], defaults[2], defaults[3]) end
			end
		end
		if RealmDeckTouchComponents then
			local externalKind, external
			for externalKind, external in pairs(RealmDeckTouchComponents) do
				savedComponent = RealmDeckTouchLayout[externalKind]
				if savedComponent and savedComponent[1] and savedComponent[2] and savedComponent[3] then
					applyComponent(externalKind, savedComponent[1], savedComponent[2], savedComponent[3])
				else
					local x, y = external.bounds()
					if x then componentState[externalKind] = { x, y, external.defaultScale or 1 } end
				end
			end
		end
		updateEditPercent()
		refreshZones()
	end
	updateWheel()
	updateOuterVisibility()
end)
updates:SetScript("OnUpdate", function(self, elapsed)
	-- Vanilla can reposition the dock during PLAYER_ENTERING_WORLD.
	if pendingChatLayout and ChatFrame1 then
		pendingChatLayout = nil
		captureComponent("chat", ChatFrame1)
		local chat = RealmDeckTouchLayout.chat or baseComponents.chat
		applyComponent("chat", chat[1], chat[2], chat[3])
	end
	if editing then
		editSync = editSync + (elapsed or arg1 or 0)
		if editSync >= 0.2 then editSync = 0; refreshZones() end
	end
	if not editing or not activeDragButton then return end
	local cx, cy = GetCursorPosition()
	local scale = UIParent:GetEffectiveScale()
	local x = cx / scale * screenWidth / UIParent:GetWidth()
	local y = (UIParent:GetHeight() - cy / scale) * screenHeight / UIParent:GetHeight()
	if dragKind == "wheel" then
		local percent = math.floor(wheelScale / baseWheelScale * 100 + 0.5)
		applyWheel(wheelDragX + x - wheelDragStartX, wheelDragY + y - wheelDragStartY, percent)
		selectForEdit("wheel")
	elseif controlState[dragKind] then
		local state = controlState[dragKind]
		local diameter = state[3]
		local newX = math.max(diameter / 2, math.min(screenWidth - diameter / 2, state[1] + x - dragStartControlX))
		local newY = math.max(diameter / 2, math.min(screenHeight - diameter / 2, state[2] + y - dragStartControlY))
		dragStartControlX, dragStartControlY = x, y
		saveControl(dragKind, newX, newY, diameter)
	else
		local state = componentState[dragKind]
		if not state then
			local ext = externalComponent(dragKind)
			if not ext then return end
			local bx, by = ext.bounds()
			if not bx then return end
			local saved = RealmDeckTouchLayout[dragKind]
			state = { bx, by, saved and saved[3] or ext.defaultScale or 1 }
			componentState[dragKind] = state
		end
		local newX = state[1] + x - dragStartControlX
		local newY = state[2] + y - dragStartControlY
		dragStartControlX, dragStartControlY = x, y
		applyComponent(dragKind, newX, newY, state[3])
	end
	refreshZones()
	updateEditPercent()
end)
updateWheel()
updateOuterVisibility()
