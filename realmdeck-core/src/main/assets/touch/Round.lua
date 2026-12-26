-- Circular button decoration and cooldown rendering for Vanilla's legacy UI API.
local roundSlices = 32
local borderScale = 0.96
local wellScale = 0.90
local maskScale = 0.90
local iconScale = 0.88
local cooldownScale = 0.84
local glowScale = 1.10
local iconCrop = 0.08
local addonPath = RealmDeckForeverTouch and "ForeverGo_Touch" or "RealmDeckVanilla"
local circleTexture = "Interface\\AddOns\\" .. addonPath .. "\\RoundCircle"
local ringTexture = "Interface\\AddOns\\" .. addonPath .. "\\RoundRing"

local function sliceBounds(index, count)
	local top = 1 - (index - 1) / count * 2
	local bottom = 1 - index / count * 2
	local middle = (top + bottom) * 0.5
	local half = math.sqrt(math.max(0, 1 - middle * middle))
	return middle, half, top, bottom
end

local function setSliceGeometry(slice, button, index, count, scale)
	local middle = sliceBounds(index, count)
	local diameter = math.min(button:GetWidth(), button:GetHeight())
	local scaled = diameter * scale
	local rowHeight = scaled / count
	local innerHalf = math.sqrt(math.max(0, 1 - middle * middle))
	slice:ClearAllPoints()
	slice:SetWidth(math.max(1, scaled * innerHalf))
	slice:SetHeight(math.max(1, rowHeight + 0.5))
	slice:SetPoint("CENTER", button, "CENTER", 0, middle * scaled * 0.5)
end

local function coordForSlice(slice, index, count, left, right, top, bottom)
	local middle, half, rowTop, rowBottom = sliceBounds(index, count)
	local sourceLeft = (1 - half) * 0.5
	local sourceRight = (1 + half) * 0.5
	local sourceTop = (1 - rowTop) * 0.5
	local sourceBottom = (1 - rowBottom) * 0.5
	slice:SetTexCoord(left + (right - left) * sourceLeft,
		left + (right - left) * sourceRight,
		top + (bottom - top) * sourceTop,
		top + (bottom - top) * sourceBottom)
end

local function makeCircleSlices(button, layer, count, scale, texture)
	local slices, i = {}, 1
	for i = 1, count do
		local slice = button:CreateTexture(nil, layer)
		slice:SetTexture(texture)
		setSliceGeometry(slice, button, i, count, scale)
		coordForSlice(slice, i, count, 0, 1, 0, 1)
		slices[i] = slice
	end
	return slices
end

local function placeCircle(texture, button, scale)
	local size = math.max(1, math.min(button:GetWidth(), button:GetHeight()) * scale)
	texture:ClearAllPoints()
	texture:SetWidth(size)
	texture:SetHeight(size)
	texture:SetPoint("CENTER", button, "CENTER", 0, 0)
end

function RealmDeckResize(button)
	if not button._realmDeckIconSlices then return end
	placeCircle(button._realmDeckGlow, button, glowScale)
	placeCircle(button._realmDeckBorder, button, borderScale)
	placeCircle(button._realmDeckWell, button, wellScale)
	placeCircle(button._realmDeckMask, button, maskScale)
	local i
	for i = 1, roundSlices do
		setSliceGeometry(button._realmDeckIconSlices[i], button, i, roundSlices, iconScale)
	end
	local cooldown = button._realmDeckCooldown
	if cooldown then
		for i = 1, roundSlices do
			setSliceGeometry(cooldown.slices[i], button, i, roundSlices, cooldownScale)
		end
		cooldown.text:ClearAllPoints()
		cooldown.text:SetPoint("CENTER", button, "CENTER", 0, 0)
		cooldown.text:SetFont("Fonts\\FRIZQT__.TTF", math.max(12, math.min(28, button:GetWidth() * 0.28)), "OUTLINE")
	end
end

function RealmDeckDecorate(button)
	if button._realmDeckIconSlices then return end
	local glow = button:CreateTexture(nil, "BACKGROUND")
	glow:SetTexture(circleTexture)
	glow:SetVertexColor(1, 0.25, 0.12)
	glow:SetAlpha(0)
	button._realmDeckGlow = glow
	button.glow = glow

	local border = button:CreateTexture(nil, "BACKGROUND")
	border:SetTexture(circleTexture)
	border:SetVertexColor(0.94, 0.77, 0.46)
	button._realmDeckBorder = border

	local wellTexture = button:CreateTexture(nil, "BORDER")
	wellTexture:SetTexture(circleTexture)
	wellTexture:SetVertexColor(0.06, 0.04, 0.02)
	wellTexture:SetAlpha(0.90)
	button._realmDeckWell = wellTexture

	local slices = makeCircleSlices(button, "ARTWORK", roundSlices, iconScale, nil)
	button._realmDeckIconSlices = slices
	local i
	for i = 1, roundSlices do slices[i]:Hide() end

	local mask = button:CreateTexture(nil, "ARTWORK")
	mask:SetTexture(ringTexture)
	mask:SetVertexColor(0.06, 0.04, 0.02)
	mask:SetAlpha(1)
	mask:Hide()
	button._realmDeckMask = mask

	local iconHasTexture = false
	local icon = {}
	function icon:SetTexture(texture)
		iconHasTexture = texture ~= nil
		local index
		for index = 1, roundSlices do
			local slice = self.slices[index]
			slice:SetTexture(texture)
			if iconHasTexture then slice:Show() else slice:Hide() end
		end
		if iconHasTexture then
			self:SetTexCoord(iconCrop, 1 - iconCrop, iconCrop, 1 - iconCrop)
			mask:Show()
		else
			mask:Hide()
		end
	end
	function icon:SetTexCoord(left, right, top, bottom)
		local index
		left, right, top, bottom = left or 0, right or 1, top or 0, bottom or 1
		left, right = math.max(0, math.min(1, left)), math.max(0, math.min(1, right))
		top, bottom = math.max(0, math.min(1, top)), math.max(0, math.min(1, bottom))
		for index = 1, roundSlices do coordForSlice(self.slices[index], index, roundSlices, left, right, top, bottom) end
	end
	function icon:SetVertexColor(r, g, b, a)
		local index
		for index = 1, roundSlices do self.slices[index]:SetVertexColor(r, g, b, a) end
	end
	function icon:Show()
		if not iconHasTexture then return end
		local index
		for index = 1, roundSlices do self.slices[index]:Show() end
		mask:Show()
	end
	function icon:Hide()
		local index
		for index = 1, roundSlices do self.slices[index]:Hide() end
		mask:Hide()
	end
	icon.slices = slices
	button.icon = icon

	local ring = {}
	function ring:SetTexture(r, g, b)
		border:SetVertexColor(r, g, b)
	end
	function ring:SetAlpha(alpha)
		border:SetAlpha(alpha)
	end
	button.ring = ring

	local well = {}
	function well:SetTexture(r, g, b)
		wellTexture:SetVertexColor(r, g, b)
		mask:SetVertexColor(r, g, b)
	end
	function well:SetAlpha(alpha)
		wellTexture:SetAlpha(alpha)
	end
	button.well = well

	RealmDeckResize(button)
end

local function updateCooldown(cooldown, now)
	if not cooldown.start or cooldown.duration <= 0 then
		local i
		for i = 1, roundSlices do cooldown.slices[i]:Hide() end
		cooldown.text:SetText("")
		cooldown.button._realmDeckCooldownActive = false
		return
	end
	local remaining = cooldown.start + cooldown.duration - now
	if remaining <= 0 then
		cooldown.start = nil
		updateCooldown(cooldown, now)
		return
	end
	local i
	local fraction = remaining / cooldown.duration
	local boundary = 1 - 2 * (1 - fraction)
	for i = 1, roundSlices do
		local middle = sliceBounds(i, roundSlices)
		local slice = cooldown.slices[i]
		if middle <= boundary then
			slice:Show()
		else
			slice:Hide()
		end
	end
	cooldown.text:SetText(tostring(math.ceil(remaining)))
	cooldown.button._realmDeckCooldownActive = true
end

function RealmDeckCooldown(button, start, duration, enabled)
	local cooldown = button._realmDeckCooldown
	if not cooldown then
		cooldown = { button = button, slices = makeCircleSlices(button, "OVERLAY", roundSlices, cooldownScale, nil), elapsed = 0 }
		local i
		for i = 1, roundSlices do
			local slice = cooldown.slices[i]
			if slice.SetColorTexture then slice:SetColorTexture(0, 0, 0, 0.68) else slice:SetTexture(0, 0, 0, 0.68) end
		end
		cooldown.text = button:CreateFontString(nil, "OVERLAY", "NumberFontNormalSmall")
		cooldown.text:SetPoint("CENTER", button, "CENTER", 0, 0)
		cooldown.text:SetTextColor(1, 1, 1, 1)
		button._realmDeckCooldown = cooldown
		local oldUpdate = button:GetScript("OnUpdate")
		button:SetScript("OnUpdate", function(self, elapsed)
			elapsed = elapsed or arg1 or 0
			if oldUpdate then oldUpdate(self, elapsed) end
			local state = button._realmDeckCooldown
			if state and state.start then
				state.elapsed = state.elapsed + elapsed
				if state.elapsed >= 0.1 then
					state.elapsed = 0
					updateCooldown(state, GetTime())
				end
			end
		end)
		RealmDeckResize(button)
	end
	if button.cooldown and button.cooldown.Hide then button.cooldown:Hide() end
	if start and start > 0 and duration and duration > 0 and enabled ~= 0 and enabled ~= false then
		cooldown.start = start
		cooldown.duration = duration
		updateCooldown(cooldown, GetTime())
	else
		cooldown.start = nil
		cooldown.duration = 0
		updateCooldown(cooldown, GetTime())
	end
end
