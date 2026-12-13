-- ForeverGo bags: the combined bag, or a column of bag frames, opens top-right (16 dp from the right, 10 dp from the top)
-- unless the player dragged it: drag the empty title strip, double-tap it to go back. The dropped spot is saved per character
-- (ns.char.bagPos = distances of the window's top-right corner from the screen's top-right, UIParent units).
-- Never call UpdateContainerFrameAnchors or SetCVar from here: both taint Blizzard's bag layout. Blizzard frames are only read and
-- anchored; the drag handles are our own frames.
local ns = ForeverGoUI
if not (ns and ns.app) then return end

local COLUMN_GAP = 11
local DRAG_SLOP, DOUBLE_TAP, POLL = 6, 0.35, 0.1
-- Title strip when the frame has no TitleContainer: clear of the portrait (left) and the close button (right), in frame units.
local STRIP = { left = 64, right = 34, top = 2, height = 24 }
local hooked
local refresh

local function clamp(right, top, w, h)
	local W, H = ns.Screen()

	return math.min(math.max(right, 0), math.max(0, W - ns.Cutout() - w)), math.min(math.max(top, 0), math.max(0, H - h))
end

local function layout()
	if not ns.On("bags") or not ContainerFrameSettingsManager then return end

	-- SetPoint/SetScale on a bag frame waits out of combat. A later layout replaces the waiting one.
	ns.AfterCombat("bags", function()
		if not ns.On("bags") or not ContainerFrameSettingsManager then return end

		local frames = ContainerFrameSettingsManager:GetBagsShown()
		local first = frames[1]
		if not first then return end

		for i = 1, #frames do
			if not ns.CanTouch(frames[i]) then return end
		end

		local W, H = ns.Screen()
		local saved = ns.char and ns.char.bagPos
		local top, bottom, gutter = ns.Dp(10), ns.Dp(10), ns.Dp(16)
		local w, h = first:GetWidth(), first:GetHeight()
		-- 37-unit slot, at most 40 dp, times bagScale inside that cap. The sheet takes at most 46% of the width
		-- (10 columns at 44 dp covered the player frame), the full height, and clears a left sheet.
		local cap = ns.Dp(40) / 37
		local s = math.min(cap, cap * ns.Get("bagScale"))
		if w > 0 and h > 0 then
			local room = W * 0.46
			local panelRight = ns.PanelRight()
			if panelRight and not saved then room = math.min(room, W - panelRight - gutter - gutter) end
			s = math.min(s, (H - top - bottom) / h)
			if room > 0 then s = math.min(s, room / w) end
		end

		local right, down = gutter, top
		if saved then right, down = clamp(saved.right, saved.top, w * s, h * s) end
		local avail = H - top - bottom
		local previous, columnStart
		for i = 1, #frames do
			local frame = frames[i]
			local height = frame:GetHeight()
			frame:SetScale(s)
			frame:ClearAllPoints()
			if i == 1 then
				frame:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -right / s, -down / s)
				columnStart = frame
			elseif previous:IsCombinedBagContainer() or avail / s < height then
				frame:SetPoint("TOPRIGHT", columnStart, "TOPLEFT", -COLUMN_GAP, 0)
				columnStart, avail = frame, H - top - bottom
			else
				frame:SetPoint("TOPRIGHT", previous, "BOTTOMRIGHT", 0, -4)
			end
			previous, avail = frame, avail - (height + 4) * s
		end
	end)
end

-- Off: Blizzard re-anchors the bags itself the next time they open (calling its anchor function from here would taint it).
function refresh()
	if ns.On("bags") then return layout() end
end

-- Drag handles: one invisible frame per open bag frame over its title strip, anchored to the window so it follows it. A drag moves
-- the whole column through the first frame; nothing happens in combat.
local handles, press, lastTap = {}, nil, 0

local function cursor()
	local x, y = GetCursorPosition()
	local scale = UIParent:GetEffectiveScale() or 1

	return x / scale, y / scale
end

local function dragStep()
	if not press or InCombatLockdown() then return end

	local x, y = cursor()
	local dx, dy = x - press.x, y - press.y
	if not press.moved and math.abs(dx) < DRAG_SLOP and math.abs(dy) < DRAG_SLOP then return end

	press.moved = true
	local first = press.first
	local s = first:GetScale() or 1
	local right, top = clamp(press.right - dx, press.top - dy, first:GetWidth() * s, first:GetHeight() * s)
	ns.char.bagPos = { right = right, top = top }
	ns.Dirty(true)
	layout()
end

local function released(handle)
	local was = press
	press = nil
	handle:SetScript("OnUpdate", nil)
	if not was or was.moved then return end

	local now = GetTime()
	if now - lastTap <= DOUBLE_TAP then
		lastTap = 0
		if ns.char then
			ns.char.bagPos = nil
			ns.Dirty(true)
		end
		return layout()
	end

	lastTap = now
end

local function pressed(handle)
	if not ns.char or InCombatLockdown() then return end

	local frames = ContainerFrameSettingsManager and ContainerFrameSettingsManager:GetBagsShown()
	local first = frames and frames[1]
	if not first then return end

	local saved = ns.char.bagPos
	local right, top = ns.Dp(16), ns.Dp(10)
	if saved then right, top = saved.right, saved.top end

	local x, y = cursor()
	press = { x = x, y = y, right = right, top = top, first = first }
	handle:SetScript("OnUpdate", dragStep)
end

local function handleAt(i)
	if handles[i] then return handles[i] end

	local handle = CreateFrame("Frame", nil, UIParent)
	handle:EnableMouse(true)
	handle:SetScript("OnMouseDown", pressed)
	handle:SetScript("OnMouseUp", released)
	handles[i] = handle

	return handle
end

local function cover(handle, frame)
	local s = frame:GetScale() or 1
	if handle.window == frame and handle.scale == s then return end

	handle.window, handle.scale = frame, s
	handle:SetScale(s)
	handle:SetFrameStrata(frame:GetFrameStrata())
	handle:SetFrameLevel(frame:GetFrameLevel() + 20)
	handle:ClearAllPoints()
	local title = frame.TitleContainer
	if title then
		handle:SetPoint("TOPLEFT", title, "TOPLEFT", 0, 0)
		handle:SetPoint("BOTTOMRIGHT", title, "BOTTOMRIGHT", 0, 0)
		return
	end

	handle:SetPoint("TOPLEFT", frame, "TOPLEFT", STRIP.left, -STRIP.top)
	handle:SetPoint("TOPRIGHT", frame, "TOPRIGHT", -STRIP.right, -STRIP.top)
	handle:SetHeight(STRIP.height)
end

local function follow()
	local ok, frames = pcall(function() return ns.On("bags") and ContainerFrameSettingsManager and ContainerFrameSettingsManager:GetBagsShown() end)
	frames = ok and frames or {}
	for i = 1, math.max(#frames, #handles) do
		local frame = frames[i]
		if frame then cover(handleAt(i), frame) elseif handles[i].window then handles[i].window = nil end
		if handles[i] then handles[i]:SetShown(not not frame) end
	end
end

local elapsed = 0
CreateFrame("Frame"):SetScript("OnUpdate", function(_, dt)
	elapsed = elapsed + dt
	if elapsed < POLL then return end

	elapsed = 0
	follow()
end)

ns.Listen("FWT_READY", function()
	if not hooked and UpdateContainerFrameAnchors then
		hooked = true
		hooksecurefunc("UpdateContainerFrameAnchors", layout)
	end
	refresh()
end)

for _, msg in ipairs({ "FWT_DOCK_CHANGED", "FWT_SETTING", "FWT_SCREEN", "FWT_ENABLED" }) do ns.Listen(msg, refresh) end
