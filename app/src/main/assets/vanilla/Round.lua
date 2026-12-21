-- Circular button decoration and cooldown rendering for Vanilla's legacy UI API.
local roundSlices = 32

local function sliceBounds(index, count)
	local top = 1 - (index - 1) / count * 2
	local bottom = 1 - index / count * 2
	local middle = (top + bottom) * 0.5
	local half = math.sqrt(math.max(0, 1 - middle * middle))
	return middle, half, top, bottom
end

local function setSliceGeometry(slice, button, index, count, inset)
	local middle, half = sliceBounds(index, count)
	local width = button:GetWidth()
	local height = button:GetHeight()
	local diameter = math.min(width, height)
	local scale = inset and (1 - inset) or 1
	local rowHeight = diameter / count * scale
	local innerHalf = math.sqrt(math.max(0, 1 - middle * middle))
	if inset then
		innerHalf = innerHalf * math.max(0, scale)
	end
	slice:ClearAllPoints()
	slice:SetWidth(math.max(1, diameter * innerHalf))
	slice:SetHeight(math.max(1, rowHeight + 0.5))
	slice:SetPoint("CENTER", button, "CENTER", 0, middle * diameter * 0.5 * scale)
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

local function makeCircleSlices(button, layer, count, inset, texture)
	local slices, i = {}, 1
	for i = 1, count do
		local slice = button:CreateTexture(nil, layer)
		slice:SetTexture(texture)
		setSliceGeometry(slice, button, i, count, inset)
		coordForSlice(slice, i, count, 0, 1, 0, 1)
		slices[i] = slice
	end
	return slices
end

function RealmDeckResize(button)
	if not button._realmDeckIconSlices then return end
	local i
	for i = 1, roundSlices do
		setSliceGeometry(button._realmDeckBorder[i], button, i, roundSlices, 0.04)
		setSliceGeometry(button._realmDeckWell[i], button, i, roundSlices, 0.10)
		setSliceGeometry(button._realmDeckIconSlices[i], button, i, roundSlices, 0.14)
	end
	local cooldown = button._realmDeckCooldown
	if cooldown then
		for i = 1, roundSlices do
			setSliceGeometry(cooldown.slices[i], button, i, roundSlices, 0.14)
		end
		cooldown.text:ClearAllPoints()
		cooldown.text:SetPoint("CENTER", button, "CENTER", 0, 0)
		cooldown.text:SetFont("Fonts\\FRIZQT__.TTF", math.max(12, math.min(28, button:GetWidth() * 0.28)), "OUTLINE")
	end
end

function RealmDeckDecorate(button)
	if button._realmDeckIconSlices then return end
	button._realmDeckBorder = makeCircleSlices(button, "BACKGROUND", roundSlices, 0.04, nil)
	local i
	for i = 1, roundSlices do button._realmDeckBorder[i]:SetTexture(0.94, 0.77, 0.46) end
	button._realmDeckWell = makeCircleSlices(button, "BORDER", roundSlices, 0.10, nil)
	for i = 1, roundSlices do button._realmDeckWell[i]:SetTexture(0.06, 0.04, 0.02, 0.82) end
	button._realmDeckIconSlices = makeCircleSlices(button, "ARTWORK", roundSlices, 0.14, nil)
	local icon = {}
	function icon:SetTexture(texture)
		local i
		for i = 1, roundSlices do self.slices[i]:SetTexture(texture) end
	end
	function icon:SetTexCoord(left, right, top, bottom)
		local i
		left, right, top, bottom = left or 0, right or 1, top or 0, bottom or 1
		left, right = math.max(0, math.min(1, left)), math.max(0, math.min(1, right))
		top, bottom = math.max(0, math.min(1, top)), math.max(0, math.min(1, bottom))
		for i = 1, roundSlices do coordForSlice(self.slices[i], i, roundSlices, left, right, top, bottom) end
	end
	function icon:SetVertexColor(r, g, b, a)
		local i
		for i = 1, roundSlices do self.slices[i]:SetVertexColor(r, g, b, a) end
	end
	function icon:Show()
		local i
		for i = 1, roundSlices do self.slices[i]:Show() end
	end
	function icon:Hide()
		local i
		for i = 1, roundSlices do self.slices[i]:Hide() end
	end
	icon.slices = button._realmDeckIconSlices
	button.icon = icon
	local ring = {}
	function ring:SetTexture(r, g, b)
		local i
		for i = 1, roundSlices do self.slices[i]:SetTexture(r, g, b) end
	end
	function ring:SetAlpha(alpha)
		local i
		for i = 1, roundSlices do self.slices[i]:SetAlpha(alpha) end
	end
	ring.slices = button._realmDeckBorder
	button.ring = ring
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
		cooldown = { button = button, slices = makeCircleSlices(button, "OVERLAY", roundSlices, 0.14, nil), elapsed = 0 }
		local i
		for i = 1, roundSlices do cooldown.slices[i]:SetTexture(0, 0, 0, 0.68) end
		cooldown.text = button:CreateFontString(nil, "OVERLAY", "NumberFontNormalSmall")
		cooldown.text:SetPoint("CENTER", button, "CENTER", 0, 0)
		cooldown.text:SetTextColor(1, 1, 1, 1)
		button._realmDeckCooldown = cooldown
		local oldUpdate = button:GetScript("OnUpdate")
		button:SetScript("OnUpdate", function()
			local elapsed = arg1 or 0
			if oldUpdate then oldUpdate() end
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
